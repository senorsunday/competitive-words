package com.competitivewords.app

import android.Manifest
import android.app.Activity
import android.app.Application
import android.app.NotificationManager
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.WorkManager
import com.competitivewords.app.data.LocalStorageRepository
import com.competitivewords.app.firebase.CloudTurnCheckScheduler
import com.competitivewords.app.firebase.CloudTurnNotificationManager
import com.competitivewords.app.firebase.CloudTurnPush
import com.competitivewords.app.firebase.MatchOnScreen
import com.competitivewords.app.firebase.MultiplayerRoomDoc
import com.competitivewords.app.firebase.RoomMemberEntry
import com.competitivewords.app.firebase.RoomStatus
import com.competitivewords.app.firebase.TurnAlertSender
import com.competitivewords.app.ui.theme.AccessibilitySettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class CloudTurnPushRobolectricTest {
    private lateinit var app: Application
    private val shownAlerts: Int
        get() = Shadows.shadowOf(app.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager)
            .allNotifications.size

    private val myTurn = MultiplayerRoomDoc(
        id = "room-push-1",
        roomCode = "PSH001",
        hostUid = "uid-host",
        rulesetName = "Classic",
        status = RoomStatus.IN_PROGRESS,
        matchId = "match-push-1",
        memberUids = listOf("uid-host", "uid-me"),
        activeTurnUid = "uid-me",
        turnNumber = 5,
        members = listOf(
            RoomMemberEntry(uid = "uid-host", peerId = "p0", displayName = "Host"),
            RoomMemberEntry(uid = "uid-me", peerId = "p1", displayName = "Me")
        )
    )

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        if (!WorkManager.isInitialized()) WorkManager.initialize(app, Configuration.Builder().build())
        CloudTurnNotificationManager(app).reset()
        Shadows.shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        LocalStorageRepository(app).saveAccessibilitySettings(AccessibilitySettings(enableTurnNotifications = true))
    }

    @After
    fun tearDown() {
        MatchOnScreen.track { emptySet() }
    }

    private fun push(room: MultiplayerRoomDoc, uid: String? = "uid-me") = runBlocking {
        CloudTurnPush.onTurnPush(app, room.id, uid = uid) { Result.success(room) }
    }

    @Test
    fun aTurnIsAnnouncedOnceByWhicheverSeesItFirst() {
        push(myTurn)
        assertEquals(1, shownAlerts)
        val notifications = app.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        notifications.cancelAll()

        // The same push again, the 15-minute check and the open app all find a turn that was announced.
        push(myTurn)
        CloudTurnNotificationManager(app).onBackgroundRoomsFetched(listOf(myTurn), "uid-me", true)
        val openApp = CloudTurnNotificationManager(app)
        openApp.onMyRoomsUpdated(emptyList(), "uid-me", emptySet(), true)
        openApp.onMyRoomsUpdated(listOf(myTurn), "uid-me", emptySet(), true)
        assertEquals(0, shownAlerts)

        // The other way round: the 15-minute check announces turn 7, and its late push stays quiet.
        CloudTurnNotificationManager(app).onBackgroundRoomsFetched(listOf(myTurn.copy(turnNumber = 7)), "uid-me", true)
        assertEquals(1, shownAlerts)
        notifications.cancelAll()
        push(myTurn.copy(turnNumber = 7))
        assertEquals(0, shownAlerts)
    }

    @Test
    fun noAlertWhenItIsNotThisPlayersTurnOrTheyDontWantOne() {
        push(myTurn.copy(activeTurnUid = "uid-host"))
        push(myTurn.copy(status = RoomStatus.FINISHED))
        push(myTurn, uid = null)
        push(myTurn, uid = "uid-someone-else")
        assertEquals(0, shownAlerts)

        LocalStorageRepository(app).saveAccessibilitySettings(AccessibilitySettings(enableTurnNotifications = false))
        push(myTurn.copy(turnNumber = 9))
        LocalStorageRepository(app).saveAccessibilitySettings(AccessibilitySettings(enableTurnNotifications = true))
        Shadows.shadowOf(app).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        push(myTurn.copy(turnNumber = 9))
        Shadows.shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        assertEquals(0, shownAlerts)
    }

    @Test
    fun noAlertForAGameOnScreenUntilThePlayerLeavesTheApp() {
        MatchOnScreen.track { setOf("match-push-1") }
        val activity = Robolectric.buildActivity(Activity::class.java).create().start()
        assertEquals(setOf("match-push-1"), MatchOnScreen.viewedMatchIds())
        push(myTurn)
        assertEquals("the game is on screen", 0, shownAlerts)
        push(myTurn.copy(id = "room-push-2", matchId = "match-push-2"))
        assertEquals("another game is not", 1, shownAlerts)

        // The match stays loaded after the player leaves, but nobody is looking at it.
        activity.stop()
        assertTrue(MatchOnScreen.viewedMatchIds().isEmpty())
        push(myTurn.copy(turnNumber = 7))
        assertEquals(2, shownAlerts)
        activity.destroy()
    }

    @Test
    fun aScreenThatClosedLateDoesNotStopTheNewOneFromTracking() {
        val old = { setOf("old") }
        val new = { setOf("new") }
        val activity = Robolectric.buildActivity(Activity::class.java).create().start()
        MatchOnScreen.track(old)
        MatchOnScreen.track(new)
        MatchOnScreen.stopTracking(old)
        assertEquals(setOf("new"), MatchOnScreen.viewedMatchIds())
        MatchOnScreen.stopTracking(new)
        assertTrue(MatchOnScreen.viewedMatchIds().isEmpty())
        activity.stop().destroy()
    }

    @Test
    fun aRoomThatCannotBeReadIsCheckedAgainWhenThereIsANetwork() = runBlocking {
        fun waiting() = WorkManager.getInstance(app)
            .getWorkInfosForUniqueWork(CloudTurnCheckScheduler.UNIQUE_CHECK_SOON_NAME)
            .get(5, TimeUnit.SECONDS)
        CloudTurnPush.onTurnPush(app, "room-push-1", uid = "uid-me") { Result.success(null) }
        assertTrue("a deleted room needs no second look", waiting().isEmpty())
        CloudTurnPush.onTurnPush(app, "room-push-1", uid = "uid-me", timeoutMs = 50L) { awaitCancellation() }
        assertEquals(1, waiting().size)
        CloudTurnPush.onTurnPush(app, "room-push-1", uid = "uid-me") { Result.failure(IllegalStateException("offline")) }
        assertEquals("one check covers both", 1, waiting().size)
        assertEquals(0, shownAlerts)
    }

    @Test
    fun onlyAWellFormedTurnPushNamesARoom() {
        assertEquals("abc_-1", CloudTurnPush.roomIdFrom(mapOf("type" to "cloud_turn", "roomId" to "abc_-1")))
        assertNull(CloudTurnPush.roomIdFrom(mapOf("roomId" to "abc")))
        assertNull(CloudTurnPush.roomIdFrom(mapOf("type" to "promo", "roomId" to "abc")))
        assertNull(CloudTurnPush.roomIdFrom(mapOf("type" to "cloud_turn")))
        assertNull(CloudTurnPush.roomIdFrom(mapOf("type" to "cloud_turn", "roomId" to "../users/x")))
        assertNull(CloudTurnPush.roomIdFrom(mapOf("type" to "cloud_turn", "roomId" to "a".repeat(129))))
    }

    @Test
    fun aPhoneIsSavedAgainWeeklyOrWhenThePlayerOrIdChanges() = runBlocking {
        val now = 1_800_000_000_000L
        val day = TimeUnit.DAYS.toMillis(1)
        assertTrue(CloudTurnPush.needsSaving(app, "uid-me", "phone-1", now))
        CloudTurnPush.recordSaved(app, "uid-me", "phone-1", now)
        assertFalse(CloudTurnPush.needsSaving(app, "uid-me", "phone-1", now + 6 * day))
        assertTrue(CloudTurnPush.needsSaving(app, "uid-me", "phone-1", now + 7 * day))
        assertTrue("the clock was set back", CloudTurnPush.needsSaving(app, "uid-me", "phone-1", now - day))
        assertTrue(CloudTurnPush.needsSaving(app, "uid-other", "phone-1", now))
        assertTrue(CloudTurnPush.needsSaving(app, "uid-me", "phone-2", now))
        CloudTurnPush.forgetThisPhone(app)
        assertTrue(CloudTurnPush.needsSaving(app, "uid-me", "phone-1", now))
    }

    /** Answers each request with the next status in [statuses], then 204, and records what it was sent. */
    private fun withAlertServer(vararg statuses: Int, block: (url: String, requests: List<String>) -> Unit) {
        val requests = CopyOnWriteArrayList<String>()
        val server = ServerSocket(0, 50, InetAddress.getLoopbackAddress())
        thread(isDaemon = true) {
            while (true) {
                val socket = runCatching { server.accept() }.getOrNull() ?: break
                socket.use {
                    val input = it.getInputStream().bufferedReader()
                    val requestLine = input.readLine() ?: return@use
                    val headers = generateSequence { input.readLine()?.takeIf(String::isNotEmpty) }
                        .associate { line -> line.substringBefore(":").lowercase() to line.substringAfter(":").trim() }
                    val body = CharArray(headers["content-length"]?.toInt() ?: 0).also { chars ->
                        var read = 0
                        while (read < chars.size) {
                            val n = input.read(chars, read, chars.size - read)
                            if (n < 0) break
                            read += n
                        }
                    }.concatToString()
                    requests += "${requestLine.substringBefore(" ")} ${headers["authorization"]} $body"
                    val status = statuses.getOrElse(requests.size - 1) { 204 }
                    it.getOutputStream().write(
                        "HTTP/1.1 $status Test\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray()
                    )
                }
            }
        }
        server.use { block("http://127.0.0.1:${it.localPort}/turn-alert", requests) }
    }

    private fun sender(url: String, token: String? = "id-token") = TurnAlertSender(
        url = url,
        scope = CoroutineScope(Dispatchers.IO),
        currentUid = { "uid-me" },
        idToken = { token },
        retryDelayMs = 1L
    )

    @Test
    fun theServerIsAskedOncePerTurnAndNeverAboutThePlayersOwn() = withAlertServer { url, requests ->
        runBlocking {
            val sender = sender(url)
            assertNull("own turn", sender.turnSaved("room1", "m1", 1, "uid-me"))
            assertNull("nobody is up in Free-for-All", sender.turnSaved("room1", "m1", 1, ""))
            assertNotNull(sender.turnSaved("room1", "m1", 1, "uid-host")?.join())
            assertNull("the same turn saved again", sender.turnSaved("room1", "m1", 1, "uid-host"))
            assertNotNull(sender.turnSaved("room1", "m1", 3, "uid-host")?.join())
            assertNotNull(sender.turnSaved("room1", "m2", 3, "uid-host")?.join())
        }
        assertEquals(List(3) { "POST Bearer id-token {\"roomId\":\"room1\"}" }, requests)
    }

    @Test
    fun aBusyServerIsAskedOnceMoreAndOneWithoutAlertsNeverAgain() {
        withAlertServer(503, 503, 204) { url, requests ->
            runBlocking { sender(url).turnSaved("room1", "m1", 1, "uid-host")?.join() }
            assertEquals(2, requests.size)
        }
        withAlertServer(429, 403) { url, requests ->
            runBlocking {
                val sender = sender(url)
                sender.turnSaved("room1", "m1", 1, "uid-host")?.join()
                sender.turnSaved("room1", "m1", 3, "uid-host")?.join()
            }
            assertEquals("a refusal is not retried", 2, requests.size)
        }
        withAlertServer(501) { url, requests ->
            runBlocking {
                val sender = sender(url)
                sender.turnSaved("room1", "m1", 1, "uid-host")?.join()
                assertNull(sender.turnSaved("room1", "m1", 3, "uid-host"))
            }
            assertEquals(1, requests.size)
        }
        withAlertServer { url, requests ->
            runBlocking { sender(url, token = null).turnSaved("room1", "m1", 1, "uid-host")?.join() }
            assertEquals("nothing is sent without a sign-in", 0, requests.size)
        }
    }
}
