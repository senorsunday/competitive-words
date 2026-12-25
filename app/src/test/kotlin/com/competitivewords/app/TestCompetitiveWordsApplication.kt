package com.competitivewords.app

import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.snapshots.ObserverHandle
import androidx.compose.runtime.snapshots.Snapshot
import java.util.concurrent.atomic.AtomicBoolean

/**
 * The application every Robolectric test runs in: Robolectric picks it up by its name, `Test` + the real one.
 *
 * Compose tells its recomposers about state writes through one coroutine that lives as long as the test
 * process. Robolectric clears the main looper after each test, and if that drops the coroutine's pending
 * wake-up, it never runs again: later tests don't see their own state writes, and `waitForIdle` times out
 * after 60 seconds. Which test ends at that moment depends on background work, so it failed at random.
 * This sends the same notifications from a handler that is new for each test.
 */
class TestCompetitiveWordsApplication : CompetitiveWordsApplication() {
    private var writeObserver: ObserverHandle? = null

    override fun onCreate() {
        super.onCreate()
        val handler = Handler(Looper.getMainLooper())
        val scheduled = AtomicBoolean(false)
        writeObserver = Snapshot.registerGlobalWriteObserver {
            if (scheduled.compareAndSet(false, true)) {
                handler.post {
                    scheduled.set(false)
                    Snapshot.sendApplyNotifications()
                }
            }
        }
    }

    override fun onTerminate() {
        writeObserver?.dispose()
        super.onTerminate()
    }
}
