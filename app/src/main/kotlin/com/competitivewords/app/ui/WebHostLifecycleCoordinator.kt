package com.competitivewords.app.ui

import android.app.Application
import com.competitivewords.app.network.LocalWebHostServer
import com.competitivewords.app.network.LocalWebHostTls
import com.competitivewords.app.network.LocalWebHostService
import com.competitivewords.app.network.StaticHttpAsset
import com.competitivewords.app.network.WebHostBridge
import java.util.concurrent.atomic.AtomicLong

/**
 * Coordinates the lifecycle of the embedded Local Wi-Fi HTTPS server ([LocalWebHostServer]),
 * its foreground keep-alive service ([LocalWebHostService]), and atomic state-version notifications.
 */
internal class WebHostLifecycleCoordinator(
    private val application: Application
) {
    private val stateVersion = AtomicLong(1L)
    @Volatile private var server: LocalWebHostServer? = null
    @Volatile private var runningServeStaticAtRoot: Boolean = false
    // The URLs the running server reported from its actual bind; reused while it stays up.
    @Volatile private var liveUrls: List<String> = emptyList()

    val currentVersion: Long get() = stateVersion.get()

    /**
     * The HTTPS certificate fingerprint of the running server, for guests to compare with their
     * browser's certificate details. Null while stopped, or if HTTPS couldn't be set up.
     */
    @Volatile var certificateFingerprint: String? = null
        private set

    fun bumpStateVersion() {
        stateVersion.incrementAndGet()
        server?.notifyStateChanged()
    }

    fun start(
        bridge: WebHostBridge,
        onStopRequested: () -> Unit,
        onLive: (urls: List<String>, alreadyRunning: Boolean) -> Unit,
        onError: (String) -> Unit,
        /**
         * The server runs, but Android would not keep it alive in the background: hosting only
         * lasts while the app stays open. Reported after [onLive], from any thread.
         */
        onBackgroundHostingUnavailable: () -> Unit = {},
        /** HTTPS couldn't be set up, so this server runs over plain HTTP. */
        onHttpsUnavailable: () -> Unit = {},
        /** Optional provider for serving the downloaded WebAssembly web bundle. */
        staticAssetProvider: ((String) -> StaticHttpAsset?)? = null,
        /** When true, serves [staticAssetProvider] directly at `/` instead of the LAN match client. */
        serveStaticAtRoot: Boolean = false
    ) {
        LocalWebHostService.onStopRequested = onStopRequested
        // The service can report a failed promotion before onLive has run. Such a report is held and
        // delivered right after onLive, so the "app must stay open" status isn't overwritten by it.
        LocalWebHostService.onForegroundUnavailable = {
            val deliverNow = synchronized(this) {
                when {
                    server == null -> false
                    !liveReported -> {
                        unavailableBeforeLive = true
                        false
                    }
                    else -> true
                }
            }
            if (deliverNow) onBackgroundHostingUnavailable()
        }
        val existing = server
        if (existing != null && existing.isRunning && runningServeStaticAtRoot == serveStaticAtRoot) {
            val urls = liveUrls.ifEmpty { LocalWebHostServer.buildReachableUrls(existing.port, existing.scheme) }
            synchronized(this) {
                liveReported = false
                unavailableBeforeLive = false
            }
            val launched = LocalWebHostService.start(application, urls.firstOrNull().orEmpty())
            onLive(urls, true)
            val heldUnavailable = markLiveReported()
            if (!launched || heldUnavailable) onBackgroundHostingUnavailable()
            return
        }
        val htmlBytesProvider: () -> ByteArray = {
            application.assets.open("web/index.html").use { it.readBytes() }
        }
        existing?.close()
        // Browsers send the join PIN, seat tokens and racks, so serve HTTPS. If the certificate can't
        // be loaded or made, host over plain HTTP rather than not at all, and say so.
        val tls = runCatching { LocalWebHostTls.loadOrCreate(application.filesDir) }.getOrNull()
        certificateFingerprint = tls?.fingerprint
        if (tls == null) onHttpsUnavailable()
        val created = LocalWebHostServer(
            indexHtmlProvider = htmlBytesProvider,
            bridge = bridge,
            tls = tls?.sslContext,
            staticAssetProvider = staticAssetProvider,
            serveStaticAtRoot = serveStaticAtRoot
        )
        synchronized(this) {
            liveUrls = emptyList()
            liveReported = false
            unavailableBeforeLive = false
            runningServeStaticAtRoot = serveStaticAtRoot
            server = created
        }
        created.start(
            preferredPort = 8080,
            bindAddress = LocalWebHostServer.resolvePreferredLanBindAddress(),
            onStarted = { _, urls ->
                // Ignore a start that finished after Stop, or after a newer start replaced this server.
                var launched = true
                val current = synchronized(this) {
                    (server === created).also { live ->
                        if (live) {
                            liveUrls = urls
                            launched = LocalWebHostService.start(application, urls.firstOrNull().orEmpty())
                        }
                    }
                }
                if (current) {
                    onLive(urls, false)
                    val heldUnavailable = markLiveReported()
                    if (!launched || heldUnavailable) onBackgroundHostingUnavailable()
                    bumpStateVersion()
                } else {
                    created.close()
                }
            },
            onError = { err ->
                val current = synchronized(this) {
                    (server === created).also { live ->
                        if (live) {
                            server = null
                            liveUrls = emptyList()
                            LocalWebHostService.stop(application)
                        }
                    }
                }
                created.close()
                if (current) onError(err)
            }
        )
    }

    // Whether onLive has run for the current server, and a promotion failure that arrived before it.
    private var liveReported = false
    private var unavailableBeforeLive = false

    /** Records that onLive ran; true when a promotion failure was held for delivery after it. */
    private fun markLiveReported(): Boolean = synchronized(this) {
        liveReported = true
        unavailableBeforeLive.also { unavailableBeforeLive = false }
    }

    fun stop() {
        val discarded = synchronized(this) {
            LocalWebHostService.onStopRequested = null
            LocalWebHostService.onForegroundUnavailable = null
            LocalWebHostService.stop(application)
            liveUrls = emptyList()
            certificateFingerprint = null
            server.also { server = null }
        }
        discarded?.close()
    }
}
