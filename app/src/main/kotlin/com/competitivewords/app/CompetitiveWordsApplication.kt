package com.competitivewords.app

import android.app.Application
import com.competitivewords.app.crash.CrashReporter
import com.competitivewords.app.crash.createCrashReporter
import com.competitivewords.app.firebase.MatchOnScreen
import com.competitivewords.app.playgames.PlayGamesConfig
import com.google.android.gms.games.PlayGamesSdk

/**
 * Application entry point starting crash reports when the player has turned them on, and
 * initializing Google Play Games Services v2 when a real Play Console project ID is configured
 * in `res/values/games-ids.xml`.
 */
open class CompetitiveWordsApplication : Application() {
    val crashReporter: CrashReporter by lazy { createCrashReporter(this) }

    override fun onCreate() {
        super.onCreate()
        crashReporter.start()
        registerActivityLifecycleCallbacks(MatchOnScreen.activityCallbacks)
        val projectId = getString(R.string.game_services_project_id)
        if (PlayGamesConfig.isProjectIdConfigured(projectId)) {
            try { PlayGamesSdk.initialize(this) } catch (_: Throwable) {}
        }
    }
}
