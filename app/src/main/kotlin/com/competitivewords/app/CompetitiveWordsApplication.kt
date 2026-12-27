package com.competitivewords.app

import android.app.Application
import com.competitivewords.app.firebase.MatchOnScreen
import com.competitivewords.app.playgames.PlayGamesConfig
import com.google.android.gms.games.PlayGamesSdk

/**
 * Application entry point initializing Google Play Games Services v2 when a real
 * Play Console project ID is configured in `res/values/games-ids.xml`.
 */
open class CompetitiveWordsApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        registerActivityLifecycleCallbacks(MatchOnScreen.activityCallbacks)
        val projectId = getString(R.string.game_services_project_id)
        if (PlayGamesConfig.isProjectIdConfigured(projectId)) {
            try { PlayGamesSdk.initialize(this) } catch (_: Throwable) {}
        }
    }
}
