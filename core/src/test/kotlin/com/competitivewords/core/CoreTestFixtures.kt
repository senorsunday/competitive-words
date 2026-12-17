package com.competitivewords.core

import com.competitivewords.core.lexicon.CompositeLexicon
import com.competitivewords.core.lexicon.LexiconLoader
import com.competitivewords.core.lexicon.SingleLexicon
import com.competitivewords.core.model.*
import com.competitivewords.core.tiles.LanguageRegistry
import java.io.File
import java.util.zip.GZIPInputStream

/**
 * Shared, lazily cached test fixtures and compact builders for `:core` unit tests.
 *
 * Caching the 172K-word bundled English lexicon once per JVM run eliminates dozens of redundant
 * gzip decompressions, parses, and trie builds across test classes.
 */
object CoreTestFixtures {
    /**
     * Runs [block] with the AI's search deadlines frozen, so every search completes and the moves
     * chosen depend only on the inputs and seeds, not on how busy the test machine is.
     */
    fun <T> withUnboundedAiSearch(block: () -> T): T {
        val previous = com.competitivewords.core.ai.AiPlayerEngine.searchClockNs
        com.competitivewords.core.ai.AiPlayerEngine.searchClockNs = { 0L }
        try {
            return block()
        } finally {
            com.competitivewords.core.ai.AiPlayerEngine.searchClockNs = previous
        }
    }


    val DEFAULT_LEXICON_REF = LexiconRef("test-en", "en", "Test EN", "sha")

    private val ENGLISH_POINTS: Map<String, Int> by lazy {
        LanguageRegistry.ENGLISH.distribution.specs
            .filterNot { it.isBlank }
            .associate { it.symbol to it.points }
    }

    private val FALLBACK_ENGLISH_WORDS = listOf(
        "AT", "TO", "IN", "ON", "AN", "AS", "IT", "IS", "BE", "DO", "GO", "NO", "SO", "UP", "WE",
        "CAT", "DOG", "BAT", "RAT", "HAT", "MAT", "SAT", "PAT", "TAP", "TOP", "POT", "COT", "DOT",
        "CAR", "BAR", "TAR", "FAR", "JAR", "ARE", "EAR", "ERA", "ATE", "EAT", "TEA", "SEA", "SET",
        "NET", "TEN", "PEN", "PAN", "PIN", "TIN", "SIN", "WIN", "RUN", "SUN", "FUN", "GUN", "TON",
        "OAT", "OATS", "CATS", "BATS", "RATS", "HATS", "MATS", "PATS", "TAPS", "TOPS", "POTS", "COTS", "DOTS",
        "STAR", "RATE", "TARE", "TEAR", "CART", "PART", "TRAP", "ART", "ARTS", "RATS", "TARS",
        "TONE", "NOTE", "BONE", "CONE", "DONE", "GONE", "LONE", "ZONE", "STONE", "STONES", "TONES",
        "WATER", "LATER", "RATED", "TRADE", "TREAD", "GREAT", "GRATE", "BOARD", "GROWN", "GROWS",
        "WORDS", "WORLD", "SCORE", "TILES", "GAMES", "PLAYS", "POINT", "STACK", "TRAIN", "BRAIN",
        "PLANE", "PLANT", "PLATE", "SLATE", "STALE", "LEAST", "STEAL", "TALES", "RAISE", "ARISE"
    )

    /** Full bundled English ENABLE1 lexicon parsed once per JVM (falls back to compact word list if absent). */
    val bundledEnglishSingleLexicon: SingleLexicon by lazy {
        val file = listOf(
            File("app/src/main/assets/lexicons/en-open.lex"),
            File("../app/src/main/assets/lexicons/en-open.lex")
        ).firstOrNull { it.exists() }
        if (file != null) {
            val rawBytes = file.readBytes()
            val isGzip = rawBytes.size >= 2 && rawBytes[0] == 0x1f.toByte() && rawBytes[1] == 0x8b.toByte()
            val stream = if (isGzip) GZIPInputStream(rawBytes.inputStream()) else rawBytes.inputStream()
            stream.use { s ->
                LexiconLoader.loadFromStream("en-test", "en", "English Open", s)
            }
        } else {
            LexiconLoader.loadFromStream(
                "en-test",
                "en",
                "English Test",
                FALLBACK_ENGLISH_WORDS.joinToString("\n").byteInputStream()
            )
        }
    }

    /** Shared cached [CompositeLexicon] backed by [bundledEnglishSingleLexicon]. */
    val bundledEnglishLexicon: CompositeLexicon by lazy {
        CompositeLexicon(lexicons = listOf(bundledEnglishSingleLexicon), splitDigraphs = false)
    }

    /** Shared empty [CompositeLexicon] for honor-rules and empty-dictionary fallback tests. */
    val EMPTY_LEXICON: CompositeLexicon = CompositeLexicon(emptyList(), splitDigraphs = false)

    /** Builds a lightweight in-memory English [CompositeLexicon] from an explicit collection of words. */
    fun lexicon(
        words: Collection<String>,
        splitDigraphs: Boolean = true,
        id: String = "test-en"
    ): CompositeLexicon {
        val single = LexiconLoader.loadFromText(id, "en", "Test EN", words.joinToString("\n"))
        return CompositeLexicon(listOf(single), splitDigraphs = splitDigraphs)
    }

    /** Convenience vararg overload for building a small English [CompositeLexicon]. */
    fun lexicon(vararg words: String, splitDigraphs: Boolean = false): CompositeLexicon =
        lexicon(words.asList(), splitDigraphs = splitDigraphs)

    /** Standard 2-player human seats (Alice & Bob). */
    fun twoHumanSeats(first: String = "Alice", second: String = "Bob"): List<PlayerSeat> = listOf(
        PlayerSeat(0, "p0", first, PlayerKind.HUMAN),
        PlayerSeat(1, "p1", second, PlayerKind.HUMAN)
    )

    /** Standard human vs AI bot seats. */
    fun humanVsBotSeats(humanName: String = "Alice", aiTier: Int = 5): List<PlayerSeat> = listOf(
        PlayerSeat(0, "p0", humanName, PlayerKind.HUMAN),
        PlayerSeat(1, "ai1", "Bot", PlayerKind.AI, aiTier = aiTier)
    )

    /** Standard solo human seat. */
    fun soloHumanSeats(name: String = "Tester"): List<PlayerSeat> = listOf(
        PlayerSeat(0, "p0", name, PlayerKind.HUMAN)
    )

    /**
     * Converts a compact letter string (e.g. `"CATS?ER"`) into English point-valued [Tile]s.
     * Use `'?'` for blank tiles.
     */
    fun tilesOf(letters: String, startId: Int = 1): List<Tile> =
        letters.mapIndexed { idx, ch ->
            if (ch == '?') {
                Tile(id = startId + idx, symbol = "", points = 0, isBlank = true)
            } else {
                val sym = ch.uppercaseChar().toString()
                Tile(id = startId + idx, symbol = sym, points = ENGLISH_POINTS[sym] ?: 1)
            }
        }

    /** Creates a clean square [Board] with center start zone and optional placed tiles / bonus squares. */
    fun makeBoard(
        size: Int = 15,
        tiles: Map<Coord, PlacedTile> = emptyMap(),
        bonusSquares: Map<Coord, BonusSquareType> = emptyMap(),
        topology: BoardTopology = BoardTopology()
    ): Board = Board(
        width = size,
        height = size,
        topology = topology,
        bonusSquares = bonusSquares,
        startZone = StartZone((size / 2)..(size / 2), (size / 2)..(size / 2)),
        placedTiles = tiles
    )
}
