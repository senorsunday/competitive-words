package com.competitivewords.app.network

import android.content.Context
import android.hardware.usb.UsbAccessory
import android.hardware.usb.UsbManager
import android.os.ParcelFileDescriptor
import com.competitivewords.core.protocol.PeerMessage
import com.competitivewords.core.protocol.PeerTransport
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.zip.CRC32

/**
 * Direct USB cable multiplayer transport supporting BOTH:
 * 1. Android USB Accessory (`UsbManager.openAccessory`) framed streams with CRC-32 checksums, AND
 * 2. Direct USB-Tethered TCP sockets (`usb0` / `rndis0` / `ncm0` local link on port [DEFAULT_USB_TCP_PORT])
 *    for two Android devices joined over a USB-C cable with zero Wi-Fi/internet needed.
 */
class UsbDirectTransport(
    private val context: Context,
    override val localPeerId: String,
    private val displayName: String,
    private val onStatusUpdate: (String) -> Unit = {}
) : PeerTransport {

    companion object {
        const val DEFAULT_USB_TCP_PORT = 41928
        private const val MAX_FRAME_BYTES = 2 * 1024 * 1024
    }

    private val usbManager: UsbManager? = context.getSystemService(Context.USB_SERVICE) as? UsbManager
    private val ioExecutor = Executors.newCachedThreadPool()
    private val peerOutputs = ConcurrentHashMap<String, DataOutputStream>()
    private val peerSockets = ConcurrentHashMap<String, Socket>()

    @Volatile private var serverSocket: ServerSocket? = null
    @Volatile private var accessoryFd: ParcelFileDescriptor? = null
    @Volatile private var running = false
    @Volatile private var messageListener: ((String, PeerMessage) -> Unit)? = null
    @Volatile private var connectionListener: ((String, Boolean) -> Unit)? = null

    /**
     * Detects the local USB tethering interface IPv4 address (`usb0`, `rndis0`, `ncm0`, `eth0`) if active.
     */
    fun detectUsbInterfaceIp(): String? = runCatching {
        val ifaces = NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
        val usbFirst = ifaces.filter { iface ->
            val n = iface.name.lowercase()
            iface.isUp && !iface.isLoopback && (n.startsWith("usb") || n.startsWith("rndis") || n.startsWith("ncm"))
        }
        val candidates = usbFirst.ifEmpty {
            ifaces.filter { it.isUp && !it.isLoopback }
        }
        for (iface in candidates) {
            for (addr in iface.inetAddresses.toList()) {
                if (addr is Inet4Address && !addr.isLoopbackAddress) {
                    return@runCatching addr.hostAddress
                }
            }
        }
        null
    }.getOrNull()

    fun connectedUsbAccessory(): UsbAccessory? = runCatching {
        usbManager?.accessoryList?.firstOrNull()
    }.getOrNull()

    fun startHost(port: Int = DEFAULT_USB_TCP_PORT): Int {
        stop()
        running = true

        // 1. Attach any open USB Accessory stream immediately if permitted
        connectedUsbAccessory()?.let { acc ->
            if (usbManager?.hasPermission(acc) == true) {
                openAccessoryStream(acc)
            }
        }

        // 2. Start USB-tethered direct TCP listener
        val srv = ServerSocket(port)
        serverSocket = srv
        val boundPort = srv.localPort
        val usbIp = detectUsbInterfaceIp() ?: "127.0.0.1"
        onStatusUpdate("USB Direct hosting on $usbIp:$boundPort")

        ioExecutor.execute {
            while (running) {
                try {
                    val sock = srv.accept()
                    handleTcpPeerSocket(sock)
                } catch (_: Exception) {
                    if (!running) break
                }
            }
        }
        return boundPort
    }

    fun connectToHost(hostIp: String, port: Int = DEFAULT_USB_TCP_PORT) {
        stop()
        running = true
        onStatusUpdate("Connecting via USB to $hostIp:$port…")

        connectedUsbAccessory()?.let { acc ->
            if (usbManager?.hasPermission(acc) == true) {
                openAccessoryStream(acc)
                return
            }
        }

        ioExecutor.execute {
            var attempt = 0
            while (running && attempt < 3) {
                attempt++
                try {
                    val sock = Socket()
                    sock.connect(InetSocketAddress(hostIp.trim(), port), 4000)
                    onStatusUpdate("Connected over USB ($hostIp:$port)")
                    handleTcpPeerSocket(sock)
                    return@execute
                } catch (e: Exception) {
                    if (attempt >= 3 || !running) {
                        onStatusUpdate("USB connect failed: ${e.message}")
                    } else {
                        runCatching { Thread.sleep(600L * attempt) }
                    }
                }
            }
        }
    }

    private fun openAccessoryStream(accessory: UsbAccessory) {
        val fd = runCatching { usbManager?.openAccessory(accessory) }.getOrNull() ?: return
        accessoryFd = fd
        val input = DataInputStream(FileInputStream(fd.fileDescriptor))
        val output = DataOutputStream(FileOutputStream(fd.fileDescriptor))
        val remoteKey = "usb-accessory"
        peerOutputs[remoteKey] = output
        onStatusUpdate("USB Accessory connected")

        // Send initial LobbyHello
        runCatching {
            writeCrcFrame(output, WireCodec.encode(PeerMessage.LobbyHello(localPeerId, displayName, emptyMap())))
        }

        ioExecutor.execute {
            var knownPeerId = remoteKey
            try {
                while (running) {
                    val raw = readCrcFrame(input) ?: continue
                    val msg = runCatching { WireCodec.decode(raw) }.getOrNull() ?: continue
                    if (msg is PeerMessage.LobbyHello) {
                        knownPeerId = msg.peerId
                        peerOutputs[knownPeerId] = output
                        connectionListener?.invoke(knownPeerId, true)
                    }
                    messageListener?.invoke(knownPeerId, msg)
                }
            } catch (_: Exception) {
            } finally {
                peerOutputs.remove(knownPeerId)
                connectionListener?.invoke(knownPeerId, false)
            }
        }
    }

    private fun handleTcpPeerSocket(socket: Socket) {
        ioExecutor.execute {
            var remotePeerId: String? = null
            try {
                socket.tcpNoDelay = true
                val input = DataInputStream(socket.getInputStream())
                val output = DataOutputStream(socket.getOutputStream())
                writeCrcFrame(output, WireCodec.encode(PeerMessage.LobbyHello(localPeerId, displayName, emptyMap())))

                while (running && !socket.isClosed) {
                    val raw = readCrcFrame(input) ?: continue
                    val msg = runCatching { WireCodec.decode(raw) }.getOrNull() ?: continue
                    if (msg is PeerMessage.LobbyHello && remotePeerId == null) {
                        remotePeerId = msg.peerId
                        peerOutputs[msg.peerId] = output
                        peerSockets[msg.peerId] = socket
                        connectionListener?.invoke(msg.peerId, true)
                    }
                    val sender = remotePeerId ?: "usb-peer"
                    messageListener?.invoke(sender, msg)
                }
            } catch (_: Exception) {
            } finally {
                remotePeerId?.let { id ->
                    peerOutputs.remove(id)
                    peerSockets.remove(id)
                    connectionListener?.invoke(id, false)
                }
                runCatching { socket.close() }
            }
        }
    }

    private fun writeCrcFrame(out: DataOutputStream, bytes: ByteArray) {
        val crc = CRC32().apply { update(bytes) }.value.toInt()
        synchronized(out) {
            out.writeInt(bytes.size)
            out.writeInt(crc)
            out.write(bytes)
            out.flush()
        }
    }

    private fun readCrcFrame(inp: DataInputStream): ByteArray? {
        val len = inp.readInt()
        val expectedCrc = inp.readInt()
        if (len <= 0 || len > MAX_FRAME_BYTES) return null
        val buf = ByteArray(len)
        inp.readFully(buf)
        val actualCrc = CRC32().apply { update(buf) }.value.toInt()
        if (actualCrc != expectedCrc) return null
        return buf
    }

    override fun sendToPeer(targetPeerId: String, message: PeerMessage) {
        val out = peerOutputs[targetPeerId] ?: peerOutputs.values.firstOrNull() ?: return
        val bytes = WireCodec.encode(message)
        ioExecutor.execute {
            runCatching { writeCrcFrame(out, bytes) }
        }
    }

    override fun broadcast(message: PeerMessage) {
        val bytes = WireCodec.encode(message)
        val outs = peerOutputs.values.distinct()
        ioExecutor.execute {
            for (out in outs) {
                runCatching { writeCrcFrame(out, bytes) }
            }
        }
    }

    override fun setMessageListener(listener: (fromPeerId: String, message: PeerMessage) -> Unit) {
        messageListener = listener
    }

    override fun setConnectionListener(listener: (peerId: String, connected: Boolean) -> Unit) {
        connectionListener = listener
    }

    override fun connectedPeerIds(): Set<String> = peerOutputs.keys.toSet()

    fun stop() {
        running = false
        runCatching { serverSocket?.close() }
        serverSocket = null
        runCatching { accessoryFd?.close() }
        accessoryFd = null
        peerSockets.values.forEach { runCatching { it.close() } }
        peerSockets.clear()
        peerOutputs.clear()
    }
}
