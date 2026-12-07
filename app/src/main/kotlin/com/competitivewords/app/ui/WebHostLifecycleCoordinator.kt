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
    private var server: LocalWebHostServer? = null

    val currentVersion: Long get() = stateVersion.get()

    fun bumpStateVersion() {
        stateVersion.incrementAndGet()
        server?.notifyStateChanged()
    }

    fun start(
        bridge: WebHostBridge,
        onStopRequested: () -> Unit,
        onLive: (urls: List<String>, alreadyRunning: Boolean) -> Unit,
        onError: (String) -> Unit
    ) {
        LocalWebHostService.onStopRequested = onStopRequested
        val existing = server
        if (existing != null && existing.isRunning) {
            val urls = LocalWebHostServer.buildReachableUrls(existing.port)
            LocalWebHostService.start(application, urls.firstOrNull().orEmpty())
            onLive(urls, true)
            return
        }
        val htmlBytesProvider: () -> ByteArray = {
            application.assets.open("web/index.html").use { it.readBytes() }
        }
        val created = LocalWebHostServer(htmlBytesProvider, bridge)
        server = created
        created.start(
            preferredPort = 8080,
            bindAddress = LocalWebHostServer.resolvePreferredLanBindAddress(),
            onStarted = { _, urls ->
                LocalWebHostService.start(application, urls.firstOrNull().orEmpty())
                onLive(urls, false)
                bumpStateVersion()
            },
            onError = { err ->
                LocalWebHostService.stop(application)
                onError(err)
            }
        )
    }

    fun stop() {
        LocalWebHostService.onStopRequested = null
        LocalWebHostService.stop(application)
        server?.stop()
        server = null
    }
}
