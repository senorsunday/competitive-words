package com.competitivewords.app

import com.competitivewords.app.playgames.PlayGamesConfig
import com.competitivewords.app.playgames.PlayGamesLeaderboard
import com.competitivewords.core.engine.AchievementId
import org.junit.Assert.*
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

class PlayGamesConfigTest {

    private fun resolveGamesIdsXml(): File {
        val candidates = listOf(
            File("src/main/res/values/games-ids.xml"),
            File("app/src/main/res/values/games-ids.xml")
        )
        return candidates.firstOrNull { it.exists() }
            ?: error("Could not locate games-ids.xml from ${File(".").absolutePath}")
    }

    @Test
    fun projectIdValidationRejectsPlaceholdersAndAcceptsNumericIds() {
        assertFalse(PlayGamesConfig.isProjectIdConfigured(null))
        assertFalse(PlayGamesConfig.isProjectIdConfigured(""))
        assertFalse(PlayGamesConfig.isProjectIdConfigured("000000000000"))
        assertFalse(PlayGamesConfig.isProjectIdConfigured("TODO_PROJECT_ID"))
        assertTrue(PlayGamesConfig.isProjectIdConfigured("123456789012"))
    }

    @Test
    fun playResourceIdValidationRejectsPlaceholdersAndAcceptsPlayConsoleIds() {
        assertFalse(PlayGamesConfig.isValidPlayResourceId(null))
        assertFalse(PlayGamesConfig.isValidPlayResourceId(""))
        assertFalse(PlayGamesConfig.isValidPlayResourceId("TODO_REPLACE_FIRST_VICTORY"))
        assertFalse(PlayGamesConfig.isValidPlayResourceId("abc"))
        assertTrue(PlayGamesConfig.isValidPlayResourceId("CgkI1234567890EAIQAA"))
    }

    @Test
    fun gamesIdsXmlDeclaresProjectIdAll18AchievementsAndAll5Leaderboards() {
        val file = resolveGamesIdsXml()
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)
        val nodes = doc.getElementsByTagName("string")
        val entries = LinkedHashMap<String, Pair<String, String>>()
        for (i in 0 until nodes.length) {
            val el = nodes.item(i) as Element
            val name = el.getAttribute("name")
            val translatable = el.getAttribute("translatable")
            entries[name] = (el.textContent?.trim().orEmpty()) to translatable
        }

        assertTrue("Missing game_services_project_id", "game_services_project_id" in entries)
        assertEquals("false", entries["game_services_project_id"]?.second)

        // Inspect the same @StringRes bindings the SDK calls use, so a swapped ID fails here.
        val stringResNames = R.string::class.java.fields.associate { it.getInt(null) to it.name }
        assertEquals(AchievementId.entries.size, PlayGamesConfig.ACHIEVEMENT_STRING_RES.size)
        for (achId in AchievementId.entries) {
            val resId = PlayGamesConfig.ACHIEVEMENT_STRING_RES[achId]
            assertNotNull("Missing binding for $achId", resId)
            assertEquals(resId, PlayGamesConfig.achievementStringRes(achId))
            val key = stringResNames[resId]
            assertEquals("Binding for $achId", "achievement_" + achId.name.lowercase(), key)
            assertTrue("games-ids.xml missing $key", key in entries)
            assertEquals("games-ids.xml entry $key must be translatable=\"false\"", "false", entries[key]?.second)
        }
        assertEquals(
            "Each achievement needs its own resource",
            AchievementId.entries.size,
            PlayGamesConfig.ACHIEVEMENT_STRING_RES.values.toSet().size
        )

        assertEquals(5, PlayGamesLeaderboard.entries.size)
        for (lb in PlayGamesLeaderboard.entries) {
            val key = stringResNames[lb.stringRes]
            assertEquals("Binding for $lb", "leaderboard_" + lb.name.lowercase(), key)
            assertTrue("games-ids.xml missing $key", key in entries)
            assertEquals("games-ids.xml entry $key must be translatable=\"false\"", "false", entries[key]?.second)
        }
    }
}
