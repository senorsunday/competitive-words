package com.competitivewords.app

import com.competitivewords.core.board.BonusLayoutGenerator
import com.competitivewords.core.model.BonusLayoutKind
import com.competitivewords.core.model.BonusLayoutSpec
import com.competitivewords.core.model.Ruleset
import com.competitivewords.core.tiles.LanguageRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AppSanityTest {

    @Test
    fun defaultClassicRulesetResolvesCleanly() {
        val classic = Ruleset.classic()
        assertEquals(15, classic.boardWidth)
        assertEquals(15, classic.boardHeight)
        assertEquals(102, LanguageRegistry.resolveTileDistribution(classic).totalTiles)
        val bonuses = BonusLayoutGenerator.generate(15, 15, BonusLayoutSpec(BonusLayoutKind.SCALED_CLASSIC))
        assertEquals(61, bonuses.size)
        assertTrue(LanguageRegistry.ALL_LANGUAGES.size >= 11)
    }
}
