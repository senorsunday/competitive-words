package com.competitivewords.app.firebase

import android.app.Activity
import android.app.Application
import android.os.Bundle
import java.util.concurrent.atomic.AtomicInteger

/**
 * Which matches the player can see right now, so a turn in one of them needs no alert. A match that stays
 * loaded after the player leaves the app is not on screen, and its next turn does need one.
 */
object MatchOnScreen {
    private val startedActivities = AtomicInteger(0)

    @Volatile
    private var openMatches: (() -> Set<String>)? = null

    /** [openMatches] answers from any thread with the IDs of the matches the app has open. */
    fun track(openMatches: () -> Set<String>) {
        this.openMatches = openMatches
    }

    /** Does nothing when a newer screen has started tracking since. */
    fun stopTracking(openMatches: () -> Set<String>) {
        if (this.openMatches === openMatches) this.openMatches = null
    }

    fun viewedMatchIds(): Set<String> =
        if (startedActivities.get() > 0) openMatches?.invoke().orEmpty() else emptySet()

    internal val activityCallbacks = object : Application.ActivityLifecycleCallbacks {
        override fun onActivityStarted(activity: Activity) {
            startedActivities.incrementAndGet()
        }

        override fun onActivityStopped(activity: Activity) {
            startedActivities.updateAndGet { (it - 1).coerceAtLeast(0) }
        }

        override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
        override fun onActivityResumed(activity: Activity) = Unit
        override fun onActivityPaused(activity: Activity) = Unit
        override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
        override fun onActivityDestroyed(activity: Activity) = Unit
    }
}
