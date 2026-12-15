package com.competitivewords.core

import com.competitivewords.core.model.*
import com.competitivewords.core.util.JoinInviteCodec
import com.competitivewords.core.util.MessageTurnCodec
import com.competitivewords.core.util.ReplayCodec
import com.competitivewords.core.util.RulesetCodec
import com.competitivewords.core.util.ShareLinkFormat
import org.junit.Assert.*
import org.junit.Test

/**
 * Verifies toggling between compact `competitivewords://` direct URIs and clickable
 * `https://senorsunday.github.io/competitive-words/<route>/#data=...` GitHub Pages redirect URLs
 * across all 4 shareable codecs, plus round-trip code extraction & decoding from both formats.
 */
class ShareLinkFormatTest {

    @Test
    fun shareLinkFormatBuildsBothDirectAndGitHubPagesUrls() {
        val code = "CWT3:AbCdEf123456"
        val direct = ShareLinkFormat.buildLink("turn", code, ShareLinkFormat.DIRECT_URI)
        val web = ShareLinkFormat.buildLink("turn", code, ShareLinkFormat.GITHUB_PAGES_HTTPS)

        assertEquals("competitivewords://turn?data=$code", direct)
        assertEquals("https://senorsunday.github.io/competitive-words/turn/#data=$code", web)
        assertTrue("Direct URI should be shorter than HTTPS redirect URL", direct.length < web.length)
        assertEquals(ShareLinkFormat.DIRECT_URI, ShareLinkFormat.fromUseWebRedirect(false))
        assertEquals(ShareLinkFormat.GITHUB_PAGES_HTTPS, ShareLinkFormat.fromUseWebRedirect(true))
    }

    @Test
    fun joinInviteCodecEmitsAndRoundTripsBothFormats() {
        val invite = JoinInviteCodec.JoinInvite(
            channel = JoinInviteCodec.JoinChannel.FIREBASE_CLOUD,
            hostName = "Alice",
            roomCode = "WXYZ12",
            rulesetName = "Classic 15×15"
        )
        val code = JoinInviteCodec.encode(invite)

        val directLink = JoinInviteCodec.buildDeepLink(code, ShareLinkFormat.DIRECT_URI)
        val webLink = JoinInviteCodec.buildDeepLink(code, ShareLinkFormat.GITHUB_PAGES_HTTPS)

        assertTrue(directLink.startsWith(JoinInviteCodec.DEEP_LINK_PREFIX))
        assertTrue(webLink.startsWith(JoinInviteCodec.WEB_REDIRECT_PREFIX))

        assertEquals(code, JoinInviteCodec.extractCode(directLink))
        assertEquals(code, JoinInviteCodec.extractCode(webLink))
        assertEquals("WXYZ12", JoinInviteCodec.decode(directLink).roomCode)
        assertEquals("WXYZ12", JoinInviteCodec.decode(webLink).roomCode)
    }

    @Test
    fun replayCodecEmitsAndRoundTripsBothFormats() {
        val replay = ReplayCodec.PortableReplay(
            rulesetName = "Item Mode",
            boardWidth = 11,
            boardHeight = 11,
            topology = BoardTopology(wrapHorizontal = false, wrapVertical = false),
            bonusSquares = emptyMap(),
            placedTiles = emptyList(),
            playerNamesBySeat = mapOf(0 to "You", 1 to "Bot 1"),
            finalScores = mapOf(0 to 120, 1 to 98),
            highestWord = "QUARTZ",
            highestWordScore = 52,
            totalTurns = 12,
            endReason = "Finished",
            playTurnRecords = emptyList()
        )
        val code = ReplayCodec.encode(replay)

        val directLink = ReplayCodec.buildDeepLink(code, ShareLinkFormat.DIRECT_URI)
        val webLink = ReplayCodec.buildDeepLink(code, ShareLinkFormat.GITHUB_PAGES_HTTPS)

        assertTrue(directLink.startsWith(ReplayCodec.DEEP_LINK_PREFIX))
        assertTrue(webLink.startsWith(ReplayCodec.WEB_REDIRECT_PREFIX))

        assertEquals(code, ReplayCodec.extractCode(directLink))
        assertEquals(code, ReplayCodec.extractCode(webLink))
        assertEquals("QUARTZ", ReplayCodec.decode(directLink).highestWord)
        assertEquals("QUARTZ", ReplayCodec.decode(webLink).highestWord)
    }

    @Test
    fun rulesetCodecEmitsBothFormatsAndExtractsCode() {
        val ruleset = Ruleset.classic(emptyList())
        val code = RulesetCodec.encode(ruleset)

        val directLink = RulesetCodec.buildDeepLink(code, ShareLinkFormat.DIRECT_URI)
        val webLink = RulesetCodec.buildDeepLink(code, ShareLinkFormat.GITHUB_PAGES_HTTPS)

        assertTrue(directLink.startsWith(RulesetCodec.DEEP_LINK_PREFIX))
        assertTrue(webLink.startsWith(RulesetCodec.WEB_REDIRECT_PREFIX))
        assertEquals(code, directLink.removePrefix(RulesetCodec.DEEP_LINK_PREFIX))
        assertEquals(code, webLink.removePrefix(RulesetCodec.WEB_REDIRECT_PREFIX))
        assertEquals(ruleset.boardWidth, RulesetCodec.decode(code).boardWidth)
    }

    @Test
    fun messageTurnCodecEmitsBothFormatsInLinkAndSmsBody() {
        val fakeCode = "CWT3:AbCdEfGhIjKlMnOpQrStUvWxYz012345"
        val directLink = MessageTurnCodec.buildDeepLink(fakeCode, ShareLinkFormat.DIRECT_URI)
        val webLink = MessageTurnCodec.buildDeepLink(fakeCode, ShareLinkFormat.GITHUB_PAGES_HTTPS)

        assertEquals("competitivewords://turn?data=$fakeCode", directLink)
        assertEquals("https://senorsunday.github.io/competitive-words/turn/#data=$fakeCode", webLink)

        val ruleset = Ruleset.classic(emptyList())
        val state = MatchState(
            matchId = "m-link-test",
            ruleset = ruleset,
            board = com.competitivewords.core.engine.MatchEngine.createBoard(ruleset),
            seats = listOf(
                PlayerSeat(0, "p0", "Alice", PlayerKind.HUMAN),
                PlayerSeat(1, "p1", "Bob", PlayerKind.HUMAN)
            ),
            racks = mapOf(0 to emptyList(), 1 to emptyList()),
            rackCounts = mapOf(0 to 7, 1 to 7),
            scores = mapOf(0 to 12, 1 to 0),
            remainingBagCount = 86,
            activeSeatIndex = 1,
            turnNumber = 2,
            turnHistory = emptyList(),
            consecutiveScorelessTurns = 0,
            status = MatchStatus.IN_PROGRESS
        )
        val directSms = MessageTurnCodec.formatShareMessage(state, fakeCode, ShareLinkFormat.DIRECT_URI)
        val webSms = MessageTurnCodec.formatShareMessage(state, fakeCode, ShareLinkFormat.GITHUB_PAGES_HTTPS)

        assertTrue(directSms.contains(directLink))
        assertTrue(webSms.contains(webLink))
        assertEquals(fakeCode, MessageTurnCodec.extractCode(directSms))
        assertEquals(fakeCode, MessageTurnCodec.extractCode(webSms))
    }
}
