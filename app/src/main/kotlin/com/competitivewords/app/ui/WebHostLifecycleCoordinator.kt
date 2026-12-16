package com.competitivewords.app.ui

import android.app.Application
import com.competitivewords.app.network.LocalWebHostServer
import com.competitivewords.app.network.LocalWebHostService
import com.competitivewords.app.network.WebHostBridge
import java.util.concurrent.atomic.AtomicLong

/**
 * Coordinates the lifecycle of the embedded Local Wi-Fi HTTP server ([LocalWebHostServer]),
 * its foreground keep-alive service ([LocalWebHostService]), and atomic state-version notifications.
 */
internal class WebHostLifecycleCoordinator(
    private val application: Application
) {
    private val stateVersion = AtomicLong(1L)
    @Volatile private var server: LocalWebHostServer? = null
    // The URLs the running server reported from its actual bind; reused while it stays up.
    @Volatile private var liveUrls: List<String> = emptyList()

    val currentVersion: Long get() = stateVersion.get()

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
        onBackgroundHostingUnavailable: () -> Unit = {}
    ) {
        LocalWebHostService.onStopRequested = onStopRequested
        LocalWebHostService.onForegroundUnavailable = {
            if (synchronized(this) { server != null }) onBackgroundHostingUnavailable()
        }
        val existing = server
        if (existing != null && existing.isRunning) {
            val urls = liveUrls.ifEmpty { LocalWebHostServer.buildReachableUrls(existing.port) }
            val launched = LocalWebHostService.start(application, urls.firstOrNull().orEmpty())
            onLive(urls, true)
            if (!launched) onBackgroundHostingUnavailable()
            return
        }
        val htmlBytesProvider: () -> ByteArray = {
            application.assets.open("web/index.html").use { it.readBytes() }
        }
        existing?.close()
        liveUrls = emptyList()
        val created = LocalWebHostServer(htmlBytesProvider, bridge)
        server = created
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
                    if (!launched) onBackgroundHostingUnavailable()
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

    fun stop() {
        val discarded = synchronized(this) {
            LocalWebHostService.onStopRequested = null
            LocalWebHostService.onForegroundUnavailable = null
            LocalWebHostService.stop(application)
            liveUrls = emptyList()
            server.also { server = null }
        }
        discarded?.close()
    }
}
