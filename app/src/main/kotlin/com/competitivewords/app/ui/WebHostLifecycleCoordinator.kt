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
    // Static-only server for the downloaded WASM app while hosting a LAN match. It listens on its own
    // port, so the app runs on a different origin from the match API and can't read seat tokens.
    @Volatile private var wasmAppServer: LocalWebHostServer? = null
    @Volatile private var wasmAppUrls: List<String> = emptyList()
    @Volatile private var runningTls: javax.net.ssl.SSLContext? = null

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
        /**
         * When true, runs a static-only WASM app server instead of the LAN match server. When false
         * and [staticAssetProvider] is set, the WASM app is served by a second server on another port.
         */
        serveStaticAtRoot: Boolean = false,
        /** The WASM app server that runs alongside a LAN match is live at these URLs. */
        onWasmAppLive: (urls: List<String>) -> Unit = {}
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
            if (!serveStaticAtRoot && staticAssetProvider != null) {
                startWasmAppServer(existing, bridge, staticAssetProvider, onWasmAppLive)
            } else {
                stopWasmAppServer()
            }
            return
        }
        val htmlBytesProvider: () -> ByteArray = {
            application.assets.open("web/index.html").use { it.readBytes() }
        }
        // Detach the old match server and its WASM app server together (see stop()).
        val discardedWasmApp = synchronized(this) {
            if (server === existing) server = null
            wasmAppUrls = emptyList()
            wasmAppServer.also { wasmAppServer = null }
        }
        discardedWasmApp?.close()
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
            // The match server never serves the downloaded app (see startWasmAppServer).
            staticAssetProvider = if (serveStaticAtRoot) staticAssetProvider else null,
            serveStaticAtRoot = serveStaticAtRoot
        )
        synchronized(this) {
            runningTls = tls?.sslContext
            liveUrls = emptyList()
            liveReported = false
            unavailableBeforeLive = false
            runningServeStaticAtRoot = serveStaticAtRoot
            server = created
        }
        created.start(
            preferredPort = if (serveStaticAtRoot) LocalWebHostServer.DEFAULT_WASM_APP_PORT else LocalWebHostServer.DEFAULT_API_PORT,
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
                    if (!serveStaticAtRoot && staticAssetProvider != null) {
                        startWasmAppServer(created, bridge, staticAssetProvider, onWasmAppLive)
                    }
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

    /**
     * Starts (or re-reports) the static-only WASM app server that runs beside the LAN match server
     * [owner]. It binds [LocalWebHostServer.DEFAULT_WASM_APP_PORT], whose range never overlaps the
     * match server's, so the downloaded app and the seat-token API are always different origins.
     * A failure here leaves match hosting running; the app link just isn't offered.
     */
    private fun startWasmAppServer(
        owner: LocalWebHostServer,
        bridge: WebHostBridge,
        staticAssetProvider: (String) -> StaticHttpAsset?,
        onWasmAppLive: (urls: List<String>) -> Unit
    ) {
        val running = wasmAppServer
        if (running != null && running.isRunning) {
            // Re-report under the lock, and only while both servers are still current, so a stop()
            // racing this can't leave the UI pointing at a closed companion.
            synchronized(this) {
                if (wasmAppServer === running && server === owner && running.isRunning) {
                    val urls = wasmAppUrls.ifEmpty { LocalWebHostServer.buildReachableUrls(running.port, running.scheme) }
                    onWasmAppLive(urls)
                }
            }
            return
        }
        val created = LocalWebHostServer(
            indexHtmlProvider = { ByteArray(0) },
            bridge = bridge,
            tls = runningTls,
            staticAssetProvider = staticAssetProvider,
            serveStaticAtRoot = true
        )
        val bindAddress = LocalWebHostServer.resolvePreferredLanBindAddress()
        // Publish and start in one locked step: a concurrent start() then sees this companion already
        // running and re-reports it instead of replacing it, and a stop() either runs first (so this one
        // is never started) or detaches a companion whose startup is already submitted.
        var started = false
        val previous = synchronized(this) {
            if (server !== owner) return@synchronized null
            val replaced = wasmAppServer
            wasmAppUrls = emptyList()
            wasmAppServer = created
            started = runCatching {
                created.start(
                    preferredPort = LocalWebHostServer.DEFAULT_WASM_APP_PORT,
                    bindAddress = bindAddress,
                    onStarted = { _, urls ->
                        // Deliver under the lock: a stop() that runs after this sees the URLs and clears
                        // them, and one that ran before leaves this server detached, so it's closed instead.
                        val current = synchronized(this) {
                            (wasmAppServer === created && server === owner).also { live ->
                                if (live) {
                                    wasmAppUrls = urls
                                    onWasmAppLive(urls)
                                }
                            }
                        }
                        if (!current) stopWasmAppServer(created)
                    },
                    onError = { stopWasmAppServer(created) }
                )
            }.onFailure {
                android.util.Log.w("WebHostLifecycle", "Could not start the WASM app server", it)
            }.isSuccess
            replaced
        }
        previous?.close()
        // Not started (owner gone or startup refused): drop it without touching match hosting.
        if (!started) stopWasmAppServer(created)
    }

    /** Stops the WASM app server; with [only], only if that instance is still the current one. */
    private fun stopWasmAppServer(only: LocalWebHostServer? = null) {
        val discarded = synchronized(this) {
            val current = wasmAppServer
            if (only != null && current !== only) {
                only
            } else {
                wasmAppServer = null
                wasmAppUrls = emptyList()
                current
            }
        }
        discarded?.close()
    }

    fun stop() {
        // Detach the match server and its WASM app server together, so a companion start that is
        // still in flight sees its owner is gone and can't stay listening after Stop.
        val (discarded, discardedWasmApp) = synchronized(this) {
            LocalWebHostService.onStopRequested = null
            LocalWebHostService.onForegroundUnavailable = null
            LocalWebHostService.stop(application)
            liveUrls = emptyList()
            runningTls = null
            certificateFingerprint = null
            wasmAppUrls = emptyList()
            (server to wasmAppServer).also {
                server = null
                wasmAppServer = null
            }
        }
        discardedWasmApp?.close()
        discarded?.close()
    }
}
