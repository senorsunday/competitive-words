package com.competitivewords.core

import com.competitivewords.core.engine.AchievementCategory
import com.competitivewords.core.engine.AchievementDifficulty
import com.competitivewords.core.engine.AchievementEngine
import com.competitivewords.core.engine.AchievementId
import com.competitivewords.core.engine.AchievementStatsSnapshot
import com.competitivewords.core.engine.BadgeTier
import com.competitivewords.core.engine.MatchEngine
import com.competitivewords.core.model.*
import org.junit.Assert.*
import org.junit.Test

class AchievementEngineTest {

    @Test
    fun definitionsCoverAllIdsAndCategoriesWithPositiveTargets() {
        val definedIds = AchievementEngine.DEFINITIONS.map { it.id }.toSet()
        assertEquals(AchievementId.values().toSet(), definedIds)
        assertEquals(AchievementCategory.values().toSet(), AchievementEngine.DEFINITIONS.map { it.category }.toSet())
        assertEquals(BadgeTier.values().toSet(), AchievementEngine.DEFINITIONS.map { it.tier }.toSet())
        assertEquals(AchievementDifficulty.values().toSet(), AchievementEngine.DEFINITIONS.map { it.difficulty }.toSet())
        assertTrue(AchievementEngine.DEFINITIONS.all { it.targetValue > 0 })
    }

    @Test
    fun partialProgressComputesClampedValuesAndFractions() {
        val stats = AchievementStatsSnapshot(
            matchesPlayed = 5,
            matchesWon = 3,
            totalWordsPlayed = 25,
            totalPointsScored = 1250,
            maxSingleWordScore = 30,
            fullRackBingos = 0,
            maxAiTierBeaten = 5,
            dailyChallengesCompleted = 4,
            bestSolitaireScore = 100,
            wrappedBoardMatches = 1,
            customRulesetsCreated = 2,
            languagesPlayed = setOf("en", "uk")
        )

        val result = AchievementEngine.evaluate(stats, existingUnlocks = emptyMap(), nowEpochMs = 1_000L)

        // FIRST_VICTORY (target 1) unlocked because matchesWon = 3
        val firstVictory = result.items.first { it.id == AchievementId.FIRST_VICTORY }
        assertTrue(firstVictory.isUnlocked)
        assertEquals(1, firstVictory.clampedCurrent)
        assertEquals(1f, firstVictory.progressFraction, 0.0001f)
        assertEquals(100, firstVictory.progressPercent)
        assertFalse(firstVictory.isInProgress)
        assertEquals(
            setOf(
                AchievementId.FIRST_VICTORY,
                AchievementId.SOLID_WORD_18,
                AchievementId.HOT_WORD_30,
                AchievementId.FIRST_DAILY_CHALLENGE,
                AchievementId.FIRST_CUSTOM_RULESET
            ),
            result.newlyUnlocked.map { it.id }.toSet()
        )

        // RISING_CHAMPION (3 / 10 = 30%)
        val rising = result.items.first { it.id == AchievementId.RISING_CHAMPION }
        assertFalse(rising.isUnlocked)
        assertTrue(rising.isInProgress)
        assertEquals(3, rising.clampedCurrent)
        assertEquals(0.3f, rising.progressFraction, 0.0001f)
        assertEquals(30, rising.progressPercent)

        // POINT_HARVESTER (1250 / 2500 = 50%)
        val harvester = result.items.first { it.id == AchievementId.POINT_HARVESTER }
        assertEquals(0.5f, harvester.progressFraction, 0.0001f)
        assertEquals(50, harvester.progressPercent)

        // WORD_COLLECTOR (25 / 50 = 50%)
        val collector = result.items.first { it.id == AchievementId.WORD_COLLECTOR }
        assertEquals(25, collector.clampedCurrent)
        assertEquals(50, collector.progressPercent)

        // FIRST_BINGO (0 / 1 -> not in progress yet)
        val firstBingo = result.items.first { it.id == AchievementId.FIRST_BINGO }
        assertFalse(firstBingo.isUnlocked)
        assertFalse(firstBingo.isInProgress)
        assertEquals(0f, firstBingo.progressFraction, 0.0001f)

        // POLYGLOT (2 / 3)
        val polyglot = result.items.first { it.id == AchievementId.POLYGLOT }
        assertEquals(2, polyglot.clampedCurrent)
        assertEquals(66, polyglot.progressPercent)
    }

    @Test
    fun permanentUnlocksNeverRevertAndNewlyUnlockedDetectsOnlyDelta() {
        val initial = AchievementEngine.evaluate(
            stats = AchievementStatsSnapshot(dailyChallengesCompleted = 7, customRulesetsCreated = 3),
            existingUnlocks = emptyMap(),
            nowEpochMs = 5_000L
        )
        assertEquals(
            setOf(
                AchievementId.DAILY_CHALLENGES_7,
                AchievementId.ARCHITECT,
                AchievementId.FIRST_DAILY_CHALLENGE,
                AchievementId.FIRST_CUSTOM_RULESET
            ),
            initial.newlyUnlocked.map { it.id }.toSet()
        )

        // Even if current metrics drop later, unlocked badges stay permanently earned and are not re-reported as newlyUnlocked
        val subsequent = AchievementEngine.evaluate(
            stats = AchievementStatsSnapshot(dailyChallengesCompleted = 1, customRulesetsCreated = 0, matchesWon = 1),
            existingUnlocks = initial.updatedUnlockMap,
            nowEpochMs = 9_000L
        )
        assertEquals(listOf(AchievementId.FIRST_VICTORY), subsequent.newlyUnlocked.map { it.id })
        val daily = subsequent.items.first { it.id == AchievementId.DAILY_CHALLENGES_7 }
        assertTrue(daily.isUnlocked)
        assertEquals(5_000L, daily.unlockedAtEpochMs)
        assertEquals(7, daily.clampedCurrent)
        assertEquals(1f, daily.progressFraction, 0.0001f)
    }

    @Test
    fun extractMatchContributionTracksWordsBingosAiLevelWrapAndLanguages() {
        val localId = "player-local"
        val ruleset = Ruleset.classic().copy(
            topology = BoardTopology(wrapHorizontal = true, wrapVertical = true),
            languageCodes = listOf("zh-pinyin", "yue-jyutping", "en"),
            rackSize = 7,
            fullRackBonus = 50
        )
        val board = MatchEngine.createBoard(ruleset)
        val sevenPlacements = (0 until 7).map { i ->
            TilePlacementInput(coord = Coord(4 + i, 7), tileId = i + 1)
        }
        val state = MatchState(
            matchId = "match-1",
            ruleset = ruleset,
            board = board,
            seats = listOf(
                PlayerSeat(0, localId, "You", PlayerKind.HUMAN),
                PlayerSeat(1, "ai-tier-12", "Grandmaster", PlayerKind.AI, aiTier = 12)
            ),
            scores = mapOf(0 to 412, 1 to 350),
            racks = emptyMap(),
            rackCounts = mapOf(0 to 0, 1 to 3),
            remainingBagCount = 0,
            activeSeatIndex = 0,
            turnNumber = 10,
            consecutiveScorelessTurns = 0,
            turnHistory = listOf(
                TurnRecord(
                    turnNumber = 1,
                    seatIndex = 0,
                    playerId = localId,
                    action = TurnAction.PlayWords(sevenPlacements),
                    formedWords = listOf(
                        FormedWord("QUARTZY", Axis.HORIZONTAL, sevenPlacements.map { it.coord }, score = 92)
                    ),
                    scoreDelta = 142,
                    timestampEpochMs = 100L
                ),
                TurnRecord(
                    turnNumber = 2,
                    seatIndex = 1,
                    playerId = "ai-tier-12",
                    action = TurnAction.PlayWords(listOf(TilePlacementInput(Coord(7, 8), 99))),
                    formedWords = listOf(
                        FormedWord("ZAP", Axis.VERTICAL, listOf(Coord(7, 8)), score = 120)
                    ),
                    scoreDelta = 120,
                    timestampEpochMs = 200L
                )
            ),
            status = MatchStatus.FINISHED
        )

        val contrib = AchievementEngine.extractMatchContribution(state, localId)
        assertTrue(contrib.participated)
        assertTrue(contrib.wonCompetitiveMatch)
        assertEquals(1, contrib.wordsPlayed)
        assertEquals(412, contrib.pointsScored)
        assertEquals(92, contrib.bestSingleWordScore) // ignores opponent's 120-pt word
        assertEquals(1, contrib.fullRackBingos)
        assertEquals(12, contrib.highestAiTierBeaten)
        assertTrue(contrib.isWrappedBoard)
        assertEquals(0, contrib.solitaireScore)
        assertEquals(setOf("zh", "yue", "en"), contrib.languages)

        // The same match with a hint taken counts for nothing at all.
        val hinted = AchievementEngine.extractMatchContribution(state, localId, tookHint = true)
        val before = AchievementStatsSnapshot(matchesPlayed = 3, totalPointsScored = 900)
        assertEquals(before, AchievementEngine.applyMatchContribution(before, hinted))

        val updated = AchievementEngine.applyMatchContribution(AchievementStatsSnapshot(), contrib)
        val eval = AchievementEngine.evaluate(updated, nowEpochMs = 42L)
        val unlockedIds = eval.newlyUnlocked.map { it.id }.toSet()
        assertTrue(AchievementId.FIRST_VICTORY in unlockedIds)
        assertTrue(AchievementId.BIG_WORD_40 in unlockedIds)
        assertTrue(AchievementId.MONSTER_WORD_80 in unlockedIds)
        assertTrue(AchievementId.FIRST_BINGO in unlockedIds)
        assertTrue(AchievementId.BEAT_HARD_AI in unlockedIds)
        assertTrue(AchievementId.GRANDMASTER_SLAYER in unlockedIds)
        assertTrue(AchievementId.POLYGLOT in unlockedIds)
    }

    @Test
    fun rareTileStrikeUsesTilesAsPlayedNotTheShiftedFinalBoard() {
        val localId = "player-local"
        val ruleset = Ruleset.classic()
        fun snap(c: Coord, id: Int, sym: String, pts: Int) = FormedWordTile(c, id, sym, pts)
        val qi = listOf(TilePlacementInput(Coord(4, 7), 5), TilePlacementInput(Coord(5, 7), 6))
        val at = listOf(TilePlacementInput(Coord(4, 8), 7), TilePlacementInput(Coord(5, 8), 8))
        // After a shift, the Q sits elsewhere and an opponent's Z sits where the A was played.
        val finalBoard = MatchEngine.createBoard(ruleset).withPlacements(
            listOf(
                PlacedTile(Coord(4, 9), Tile(5, "Q", 10), 1),
                PlacedTile(Coord(5, 9), Tile(6, "I", 1), 1),
                PlacedTile(Coord(4, 8), Tile(88, "Z", 10), 4),
                PlacedTile(Coord(5, 8), Tile(8, "T", 1), 3)
            )
        )
        val state = MatchState(
            matchId = "rare-shift",
            ruleset = ruleset,
            board = finalBoard,
            seats = listOf(
                PlayerSeat(0, localId, "You", PlayerKind.HUMAN),
                PlayerSeat(1, "opp", "Opp", PlayerKind.HUMAN)
            ),
            scores = mapOf(0 to 30, 1 to 20),
            racks = emptyMap(),
            rackCounts = mapOf(0 to 0, 1 to 0),
            remainingBagCount = 0,
            activeSeatIndex = 0,
            turnNumber = 5,
            consecutiveScorelessTurns = 0,
            turnHistory = listOf(
                TurnRecord(
                    turnNumber = 1, seatIndex = 0, playerId = localId,
                    action = TurnAction.PlayWords(qi),
                    formedWords = listOf(
                        FormedWord("QI", Axis.HORIZONTAL, qi.map { it.coord }, score = 22,
                            tileSnapshots = listOf(snap(Coord(4, 7), 5, "Q", 10), snap(Coord(5, 7), 6, "I", 1)))
                    ),
                    scoreDelta = 22, timestampEpochMs = 1L
                ),
                TurnRecord(
                    turnNumber = 3, seatIndex = 0, playerId = localId,
                    action = TurnAction.PlayWords(at),
                    formedWords = listOf(
                        FormedWord("AT", Axis.HORIZONTAL, at.map { it.coord }, score = 2,
                            tileSnapshots = listOf(snap(Coord(4, 8), 7, "A", 1), snap(Coord(5, 8), 8, "T", 1)))
                    ),
                    scoreDelta = 2, timestampEpochMs = 3L
                )
            ),
            status = MatchStatus.FINISHED
        )
        val qiOnly = state.copy(turnHistory = state.turnHistory.filter { it.turnNumber == 1 })
        val atOnly = state.copy(turnHistory = state.turnHistory.filter { it.turnNumber == 3 })
        assertEquals("The shifted Q still counts", 1, AchievementEngine.extractMatchContribution(qiOnly, localId).highValueTileWordsPlayed)
        assertEquals("A Z shifted onto the A's square doesn't", 0, AchievementEngine.extractMatchContribution(atOnly, localId).highValueTileWordsPlayed)
        assertEquals(1, AchievementEngine.extractMatchContribution(state, localId).highValueTileWordsPlayed)
    }

    @Test
    fun wordGridUsesTheLexiconForLinesInsideLongerWords() {
        val localId = "player-local"
        val ruleset = Ruleset.classic()
        fun t(x: Int, y: Int, id: Int, s: String) = PlacedTile(Coord(x, y), Tile(id, s, 1), 1)
        // CAT across, then NO under A and T: the block reads AT/NO across and AN/TO down.
        val board = MatchEngine.createBoard(ruleset).withPlacements(
            listOf(t(7, 7, 1, "C"), t(8, 7, 2, "A"), t(9, 7, 3, "T"), t(8, 8, 4, "N"), t(9, 8, 5, "O"))
        )
        val cat = listOf(TilePlacementInput(Coord(7, 7), 1), TilePlacementInput(Coord(8, 7), 2), TilePlacementInput(Coord(9, 7), 3))
        val no = listOf(TilePlacementInput(Coord(8, 8), 4), TilePlacementInput(Coord(9, 8), 5))
        val state = MatchState(
            matchId = "grid-lex", ruleset = ruleset, board = board,
            seats = listOf(PlayerSeat(0, localId, "You", PlayerKind.HUMAN), PlayerSeat(1, "opp", "Opp", PlayerKind.HUMAN)),
            scores = mapOf(0 to 10, 1 to 0), racks = emptyMap(), rackCounts = mapOf(0 to 0, 1 to 0),
            remainingBagCount = 0, activeSeatIndex = 0, turnNumber = 3, consecutiveScorelessTurns = 0,
            turnHistory = listOf(
                TurnRecord(1, 0, localId, TurnAction.PlayWords(cat),
                    listOf(FormedWord("CAT", Axis.HORIZONTAL, cat.map { it.coord }, 5)), 5, 1L),
                TurnRecord(2, 0, localId, TurnAction.PlayWords(no), listOf(
                    FormedWord("NO", Axis.HORIZONTAL, no.map { it.coord }, 2),
                    FormedWord("AN", Axis.VERTICAL, listOf(Coord(8, 7), Coord(8, 8)), 2),
                    FormedWord("TO", Axis.VERTICAL, listOf(Coord(9, 7), Coord(9, 8)), 2)
                ), 6, 2L)
            ),
            status = MatchStatus.FINISHED
        )
        val lexicon = setOf("CAT", "AT", "NO", "AN", "TO")
        assertEquals("AT is only recorded inside CAT", 0, AchievementEngine.extractMatchContribution(state, localId).grid2x2Count)
        assertEquals(1, AchievementEngine.extractMatchContribution(state, localId) { it in lexicon }.grid2x2Count)
        // A block line that isn't a word still fails.
        assertEquals(0, AchievementEngine.extractMatchContribution(state, localId) { it in lexicon - "AT" }.grid2x2Count)
    }

    @Test
    fun solitaireMatchDoesNotCountAsCompetitiveWin() {
        val localId = "player-local"
        val ruleset = Ruleset.classic()
        val state = MatchState(
            matchId = "solo-1",
            ruleset = ruleset,
            board = MatchEngine.createBoard(ruleset),
            seats = listOf(PlayerSeat(0, localId, "You", PlayerKind.HUMAN)),
            scores = mapOf(0 to 275),
            racks = emptyMap(),
            rackCounts = mapOf(0 to 0),
            remainingBagCount = 0,
            activeSeatIndex = 0,
            turnNumber = 15,
            consecutiveScorelessTurns = 0,
            status = MatchStatus.FINISHED
        )

        val contrib = AchievementEngine.extractMatchContribution(state, localId)
        assertTrue(contrib.participated)
        assertFalse(contrib.wonCompetitiveMatch)
        assertEquals(275, contrib.solitaireScore)

        val updated = AchievementEngine.applyMatchContribution(AchievementStatsSnapshot(), contrib)
        val eval = AchievementEngine.evaluate(updated, nowEpochMs = 99L)
        val unlockedIds = eval.newlyUnlocked.map { it.id }.toSet()
        assertFalse(AchievementId.FIRST_VICTORY in unlockedIds)
        assertTrue(AchievementId.SOLITAIRE_250 in unlockedIds)
    }

    @Test
    fun reverseMirrorAndPalindromeAchievementsUnlockFromTurnHistory() {
        val localId = "player-local"
        val ruleset = Ruleset.classic().copy(
            allowReverseHorizontal = true,
            allowReverseVertical = true,
            doubleBidirectionalWords = true,
            triplePalindromeWords = true
        )
        val state = MatchState(
            matchId = "mirror-1",
            ruleset = ruleset,
            board = MatchEngine.createBoard(ruleset),
            seats = listOf(
                PlayerSeat(0, localId, "You", PlayerKind.HUMAN),
                PlayerSeat(1, "ai-tier-5", "Computer", PlayerKind.AI, aiTier = 5)
            ),
            scores = mapOf(0 to 150, 1 to 100),
            racks = emptyMap(),
            rackCounts = mapOf(0 to 0, 1 to 0),
            remainingBagCount = 0,
            activeSeatIndex = 0,
            turnNumber = 4,
            consecutiveScorelessTurns = 0,
            turnHistory = listOf(
                TurnRecord(
                    turnNumber = 1,
                    seatIndex = 0,
                    playerId = localId,
                    action = TurnAction.PlayWords(listOf(TilePlacementInput(Coord(7, 7), 1))),
                    formedWords = listOf(
                        FormedWord(
                            word = "STAR",
                            axis = Axis.HORIZONTAL,
                            coords = listOf(Coord(7, 7)),
                            score = 16,
                            isReversed = true,
                            bidirectionalBonus = BidirectionalWordBonus.BIDIRECTIONAL_DOUBLE,
                            reverseWord = "RATS"
                        ),
                        FormedWord(
                            word = "RADAR",
                            axis = Axis.VERTICAL,
                            coords = listOf(Coord(7, 7)),
                            score = 36,
                            isReversed = false,
                            bidirectionalBonus = BidirectionalWordBonus.PALINDROME_TRIPLE,
                            reverseWord = "RADAR"
                        )
                    ),
                    scoreDelta = 52,
                    timestampEpochMs = 100L
                )
            ),
            status = MatchStatus.FINISHED
        )

        val contrib = AchievementEngine.extractMatchContribution(state, localId)
        assertEquals(1, contrib.reverseWordsPlayed)
        assertEquals(1, contrib.bidirectionalDoubleWordsPlayed)
        assertEquals(1, contrib.palindromeTripleWordsPlayed)

        val updated = AchievementEngine.applyMatchContribution(AchievementStatsSnapshot(), contrib)
        val eval = AchievementEngine.evaluate(updated, nowEpochMs = 777L)
        val unlocked = eval.newlyUnlocked.map { it.id }.toSet()
        assertTrue(AchievementId.FOUR_WAY_THINKER in unlocked)
        assertTrue(AchievementId.MIRROR_MASTER in unlocked)
        assertTrue(AchievementId.PALINDROME_WIZARD in unlocked)
        assertTrue(AchievementId.TARGET_CELESTIAL in unlocked)
        assertTrue(AchievementId.PALINDROME_PLAY in unlocked)
        assertTrue(AchievementId.FIVE_LETTER_WORD in unlocked)
        assertTrue(AchievementId.DOUBLE_CROSS_PLAY in unlocked)
    }

    @Test
    fun itemUnlockAchievementsAreOneToOneAndApplyPlayObservationTracksAllFeats() {
        val unlockableItems = com.competitivewords.core.engine.ItemType.entries
            .filter { it != com.competitivewords.core.engine.ItemType.OVERWRITE_TILE }
        assertNull(com.competitivewords.core.engine.ItemType.OVERWRITE_TILE.requiredAchievement)
        val boundAchievements = unlockableItems.mapNotNull { it.requiredAchievement }
        assertEquals(unlockableItems.size, boundAchievements.size)
        assertEquals(boundAchievements.size, boundAchievements.toSet().size)
        for (item in unlockableItems) {
            assertEquals(item, com.competitivewords.core.engine.ItemType.forAchievement(item.requiredAchievement!!))
        }

        val obs = com.competitivewords.core.engine.PlayUnlockObservation(
            bestWordScore = 44,
            longestWordLength = 8,
            wordsFormedInTurn = 2,
            palindromesPlayed = 1,
            grid2x2Formed = true,
            grid3x3Formed = true,
            doubleLetterWordPlayed = true,
            highValueTilePlayed = true,
            edgeTilePlayed = true,
            cornerTilePlayed = true,
            playedWordsUpper = setOf("STAR", "GOLD", "ZAP", "ECHO", "LEVEL", "ELEPHANT")
        )
        val stats = AchievementEngine.applyPlayObservation(
            current = AchievementStatsSnapshot(),
            observation = obs,
            wordsPlayedDelta = 2,
            pointsDelta = 44,
            itemDropsClaimedDelta = 2,
            stackedTilesPlayedDelta = 1,
            fullRackBingosDelta = 1,
            matchesPlayedDelta = 1,
            matchesWonDelta = 1,
            highestAiTierBeaten = 9
        )
        val eval = AchievementEngine.evaluate(stats, nowEpochMs = 1234L)
        val unlocked = eval.newlyUnlocked.map { it.id }.toSet()
        for (expected in listOf(
            AchievementId.FIRST_VICTORY,
            AchievementId.ITEM_DROP_HUNTER,
            AchievementId.DOUBLE_LETTER_PLAY,
            AchievementId.TILE_STACK_PLAY,
            AchievementId.DOUBLE_CROSS_PLAY,
            AchievementId.SOLID_WORD_18,
            AchievementId.RARE_TILE_STRIKE,
            AchievementId.FIVE_LETTER_WORD,
            AchievementId.EDGE_EXPLORER,
            AchievementId.GRID_2X2_BUILDER,
            AchievementId.CORNER_CONQUEROR,
            AchievementId.TARGET_CELESTIAL,
            AchievementId.TARGET_TREASURE,
            AchievementId.SIX_LETTER_WORD,
            AchievementId.TARGET_ZAP,
            AchievementId.HOT_WORD_30,
            AchievementId.PALINDROME_PLAY,
            AchievementId.TARGET_ECHO,
            AchievementId.FIRST_BINGO,
            AchievementId.BEAT_HARD_AI,
            AchievementId.OCTO_WORDSMITH,
            AchievementId.GRID_3X3_MASTER,
            AchievementId.BIG_WORD_40
        )) {
            assertTrue("Expected $expected to unlock from observation", expected in unlocked)
        }
    }

    @Test
    fun newFirstStepsModesAndChallengesAchievementsUnlockAndHaveExpectedDifficulties() {
        val stats = AchievementStatsSnapshot(
            specialModesPlayed = setOf("TERRITORY", "DRAFT", "BOMB_SQUARES", "COOP_CROSSWORD", "KING_OF_THE_HILL"),
            territoryWins = 1,
            bestTerritoryCluster = 14,
            draftWins = 1,
            bombsDefusedTotal = 3,
            bombWins = 1,
            coopVictories = 1,
            coopTilesGifted = 3,
            kothWins = 1,
            shiftyMatchesPlayed = 1,
            growingMatchesPlayed = 1,
            ffaMatchesPlayed = 1,
            wordLookupsUsed = 1,
            puzzlesExported = 1,
            customRulesetsCreated = 1,
            themeCustomizedCount = 1,
            dailyAnyCompleted = 1,
            gridlockCompleted = 1,
            gridlockThreeStars = 1,
            bridgeConnectedCount = 1,
            boardClearPerfectCount = 1,
            clearBagClearedCount = 1,
            bestSpeedBlitzScore = 265,
            dailyPuzzleThreeStars = 1
        )

        val eval = AchievementEngine.evaluate(stats, nowEpochMs = 42_000L)
        val unlocked = eval.newlyUnlocked.map { it.id }.toSet()

        val expectedNew = listOf(
            AchievementId.FIRST_SPECIAL_MODE,
            AchievementId.FIRST_DAILY_CHALLENGE,
            AchievementId.FIRST_WORD_LOOKUP,
            AchievementId.FIRST_PUZZLE_EXPORT,
            AchievementId.FIRST_CUSTOM_RULESET,
            AchievementId.FIRST_THEME_CUSTOMIZED,
            AchievementId.FIRST_SHIFTY_PLAY,
            AchievementId.FIRST_GROWING_PLAY,
            AchievementId.FIRST_FFA_PLAY,
            AchievementId.TERRITORY_VICTOR,
            AchievementId.TERRITORY_CLUSTER_12,
            AchievementId.DRAFT_VICTOR,
            AchievementId.BOMB_DEFUSER_3,
            AchievementId.BOMB_VICTOR,
            AchievementId.COOP_TEAM_VICTORY,
            AchievementId.COOP_GENEROUS_GIFTER,
            AchievementId.KOTH_VICTOR,
            AchievementId.STRATEGIC_ALL_ROUNDER,
            AchievementId.GRIDLOCK_SOLVER,
            AchievementId.GRIDLOCK_THREE_STARS,
            AchievementId.BRIDGE_CONNECTOR,
            AchievementId.BOARD_CLEAR_PERFECT,
            AchievementId.CLEAR_BAG_VICTORY,
            AchievementId.SPEED_BLITZ_150,
            AchievementId.SPEED_BLITZ_250,
            AchievementId.DAILY_PUZZLE_THREE_STARS
        )
        for (id in expectedNew) {
            assertTrue("Expected $id to unlock", id in unlocked)
        }

        // Verify all First Steps badges are EASY and in FIRST_STEPS category
        val firstSteps = eval.items.filter { it.category == AchievementCategory.FIRST_STEPS }
        assertEquals(9, firstSteps.size)
        assertTrue(firstSteps.all { it.difficulty == AchievementDifficulty.EASY })

        // Verify Speed Blitz 250 is EXPERT in CHALLENGES
        val blitz250 = eval.items.first { it.id == AchievementId.SPEED_BLITZ_250 }
        assertEquals(AchievementCategory.CHALLENGES, blitz250.category)
        assertEquals(AchievementDifficulty.EXPERT, blitz250.difficulty)
    }
}
