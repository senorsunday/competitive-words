package com.competitivewords.core.engine

import com.competitivewords.core.model.AiStyle

/**
 * Single source of truth for Competitive Words UI metadata shared across Android and Kotlin/Wasm:
 * mode categories, playable mode descriptors & capability flags, preset display labels,
 * all 29 Item Mode item names/descriptions, AI styles, rack sort modes, theme categories,
 * practice drills, Gridlock sizes, quick reactions, and bundled lexicon filenames.
 *
 * Canonical terminology matches Android's `strings.xml` — referring to Standard play
 * as **"Standard"** (never "Classic").
 */
object GameCatalog {

    const val MODE_ID_STANDARD = "STANDARD"
    const val MODE_ID_SHIFTY = "SHIFTY"

    data class ModeCategory(
        val id: String,
        val title: String
    )

    data class GameModeDescriptor(
        val id: String,
        val categoryId: String,
        val title: String,
        val shortTitle: String,
        val description: String,
        val welcomeMessage: String,
        val supportsMultiplayer: Boolean = false,
        val isSoloOnly: Boolean = false,
        val usesPresets: Boolean = false,
        val usesBoardSize: Boolean = false,
        val usesCoopTarget: Boolean = false,
        val usesGrowingDecay: Boolean = false,
        val usesThemeOptions: Boolean = false,
        val usesGridlockSize: Boolean = false,
        val usesPracticeOptions: Boolean = false,
        val usesLanguage: Boolean = true,
        val alwaysNeedsAi: Boolean = false,
        val supportsAiStyle: Boolean = true,
        val isInDevelopment: Boolean = false
    )

    data class ItemDisplayMetadata(
        val type: ItemType,
        val name: String,
        val description: String
    )

    data class LabelOption(
        val id: String,
        val label: String,
        val summary: String = ""
    )

    data class QuickReactionDescriptor(
        val id: String,
        val emoji: String,
        val label: String
    )

    /** Trims and uppercases a mode identifier, defaulting blank values to `"STANDARD"`. */
    fun normalizeModeId(raw: String?): String =
        raw?.trim()?.uppercase()?.ifEmpty { MODE_ID_STANDARD } ?: MODE_ID_STANDARD

    val modeCategories: List<ModeCategory> = listOf(
        ModeCategory("standard", "Standard & Boards"),
        ModeCategory("live", "Live & Competitive"),
        ModeCategory("strategic", "In-Development Modes"),
        ModeCategory("daily", "Daily & Solo")
    )

    val modes: List<GameModeDescriptor> = listOf(
        // Standard & Boards
        GameModeDescriptor(
            id = MODE_ID_STANDARD,
            categoryId = "standard",
            title = "Standard & Board Variants",
            shortTitle = "Standard",
            description = "15×15 Standard, Quick Blitz 9×9, Full Wrap, Side Wrap, 4-Way Words, Mirror & Palindromes, Mega 25×25.",
            welcomeMessage = "Play your opening word through the center Start Zone.",
            supportsMultiplayer = true,
            usesPresets = true
        ),
        GameModeDescriptor(
            id = MODE_ID_SHIFTY,
            categoryId = "standard",
            title = "Shifty Mode",
            shortTitle = "Shifty",
            description = "Rows, columns, or 90° rings slide every few turns — telegraphed in advance.",
            welcomeMessage = "Watch the upcoming shift telegraph — rows, columns, or rings slide on schedule!",
            supportsMultiplayer = true,
            usesBoardSize = true
        ),

        // Live & Competitive
        GameModeDescriptor(
            id = "ITEM_MODE",
            categoryId = "live",
            title = "Item Mode",
            shortTitle = "Item Mode",
            description = "29 tactical items, ★ Item Drop squares, Tile Stacker, Word Zapper & Hyper Blitz.",
            welcomeMessage = "Claim ✦ item drop squares on the board and unleash 29 tactical items!",
            supportsMultiplayer = true,
            usesBoardSize = true
        ),
        GameModeDescriptor(
            id = "FREE_FOR_ALL",
            categoryId = "live",
            title = "Free-for-All (Real-Time)",
            shortTitle = "Free-for-All",
            description = "No turns — race AI bots or play real-time online against humans on one live board.",
            welcomeMessage = "Real-time Free-for-All! Draft and play words anytime — no waiting for turns.",
            supportsMultiplayer = true,
            usesBoardSize = true,
            alwaysNeedsAi = true
        ),
        GameModeDescriptor(
            id = "FFA_GROWING",
            categoryId = "live",
            title = "Free-for-All Growing Board",
            shortTitle = "FFA Growing",
            description = "Real-time simultaneous play on a board that expands as scores climb.",
            welcomeMessage = "Real-time Free-for-All on an expanding board — score points to widen the grid!",
            supportsMultiplayer = false,
            alwaysNeedsAi = true
        ),
        GameModeDescriptor(
            id = "GROWING_SOLO",
            categoryId = "live",
            title = "Growing Board · Solo",
            shortTitle = "Growing (Solo)",
            description = "Start on a tight 5×5 board and climb through expanding milestones on your own score thresholds.",
            welcomeMessage = "Score points to expand the board from 5×5 all the way to 51×51.",
            isSoloOnly = true,
            usesGrowingDecay = true
        ),
        GameModeDescriptor(
            id = "GROWING_COOPERATIVE",
            categoryId = "live",
            title = "Growing Board · Cooperative",
            shortTitle = "Growing (Co-op)",
            description = "2–4 players share 1 growing board and combined team score.",
            welcomeMessage = "Work together to cross point thresholds and expand the shared board!",
            supportsMultiplayer = true,
            usesGrowingDecay = true
        ),
        GameModeDescriptor(
            id = "GROWING_COMPETITIVE",
            categoryId = "live",
            title = "Growing Board · Competitive",
            shortTitle = "Growing (Competitive)",
            description = "2–4 players share 1 board while each player unlocks wider boundaries on their own score.",
            welcomeMessage = "Outscore rivals to unlock wider board boundaries and high-value squares!",
            supportsMultiplayer = true,
            usesGrowingDecay = true
        ),
        GameModeDescriptor(
            id = "DUPLICATE",
            categoryId = "live",
            title = "Duplicate Mode",
            shortTitle = "Duplicate",
            description = "Identical rack every round vs AI — chase 100% efficiency.",
            welcomeMessage = "You and the AI share the exact same rack every round. Match or beat the AI!",
            isSoloOnly = true,
            alwaysNeedsAi = true,
            supportsAiStyle = false
        ),

        // In-Development Modes (exact Android HomeScreen order & strings.xml copy)
        GameModeDescriptor(
            id = "THEME_MODE",
            categoryId = "strategic",
            title = "Theme Mode",
            shortTitle = "Theme Mode",
            description = "Play exclusively with curated thematic words (Foods, Countries, Emotions, Animals, Science, Sports) using bigger 9–11 tile racks and empirically balanced bags.",
            welcomeMessage = "Play words matching today's theme dictionary — 6+ and 8+ letter plays earn Theme Mastery bonuses!",
            supportsMultiplayer = true,
            usesThemeOptions = true,
            usesLanguage = false,
            isInDevelopment = true
        ),
        GameModeDescriptor(
            id = "TERRITORY",
            categoryId = "strategic",
            title = "Territory",
            shortTitle = "Territory",
            description = "Claim squares with your tiles and steal adjacent rival territory. Biggest connected cluster wins end-game bonuses.",
            welcomeMessage = "Claim squares with your words and build the largest connected territory!",
            supportsMultiplayer = true,
            isInDevelopment = true
        ),
        GameModeDescriptor(
            id = "DRAFT",
            categoryId = "strategic",
            title = "Draft Mode",
            shortTitle = "Draft Mode",
            description = "Refill your rack by drafting tiles from a shared face-up 6-tile market instead of blind drawing.",
            welcomeMessage = "After each play, draft replacement tiles from the shared 6-tile face-up market.",
            supportsMultiplayer = true,
            isInDevelopment = true
        ),
        GameModeDescriptor(
            id = "BOMB_SQUARES",
            categoryId = "strategic",
            title = "Bomb Squares",
            shortTitle = "Bomb Squares",
            description = "Ticking bombs appear on the board. Play on them to defuse for +15 pts before they detonate a 3×3 crater!",
            welcomeMessage = "Play across ticking bomb squares to defuse them for +15 pts before detonation!",
            supportsMultiplayer = true,
            isInDevelopment = true
        ),
        GameModeDescriptor(
            id = "COOP_CROSSWORD",
            categoryId = "strategic",
            title = "Co-op Crossword",
            shortTitle = "Co-op Crossword",
            description = "Team up to hit a shared score goal together. Gift key tiles to your partner to unlock huge combos.",
            welcomeMessage = "Combine your team score to hit the goal — use Gift Tile to help your partner!",
            supportsMultiplayer = true,
            usesCoopTarget = true,
            isInDevelopment = true
        ),
        GameModeDescriptor(
            id = "KING_OF_THE_HILL",
            categoryId = "strategic",
            title = "King of the Hill",
            shortTitle = "King of the Hill",
            description = "A golden 3×3 Crown Zone moves every 3 turns with boosted multipliers and +5 bonus per tile inside.",
            welcomeMessage = "Control the roaming 3×3 golden Crown Zone for +5 bonus points per tile!",
            supportsMultiplayer = true,
            isInDevelopment = true
        ),

        // Daily & Solo
        GameModeDescriptor(
            id = "DAILY_MATCH",
            categoryId = "daily",
            title = "Daily Challenge",
            shortTitle = "Daily Challenge",
            description = "Same seeded board, bonuses & tile bag for everyone today.",
            welcomeMessage = "Today's Daily Challenge: everyone gets the exact same board and tile draw!",
            isSoloOnly = true
        ),
        GameModeDescriptor(
            id = "DAILY_PUZZLE",
            categoryId = "daily",
            title = "Daily One-Move Puzzle",
            shortTitle = "Daily Puzzle",
            description = "Find the highest-scoring legal move from today's rack.",
            welcomeMessage = "Find the highest-scoring single move on today's frozen board.",
            isSoloOnly = true
        ),
        GameModeDescriptor(
            id = "DAILY_BOARD_CLEAR",
            categoryId = "daily",
            title = "Daily Board Clear",
            shortTitle = "Daily Board Clear",
            description = "Tap tiles in a line to peel them off while keeping every remaining word valid.",
            welcomeMessage = "Tap tiles in a line to peel them off while keeping every remaining word valid.",
            isSoloOnly = true
        ),
        GameModeDescriptor(
            id = "DAILY_BRIDGE",
            categoryId = "daily",
            title = "Daily Bridge",
            shortTitle = "Daily Bridge",
            description = "Build valid words from the North anchor down to the South anchor to link them.",
            welcomeMessage = "Build valid words from the blue North anchor down to the gold South anchor!",
            isSoloOnly = true
        ),
        GameModeDescriptor(
            id = "GRIDLOCK_MEDIUM",
            categoryId = "daily",
            title = "Daily Gridlock",
            shortTitle = "Daily Gridlock",
            description = "Every grid starts shuffled with zero words. Slide rows and columns to build intersecting 3+ letter words.",
            welcomeMessage = "Slide rows and columns cyclically to form intersecting 3+ letter words.",
            isSoloOnly = true,
            usesGridlockSize = true
        ),
        GameModeDescriptor(
            id = "CLEAR_BAG",
            categoryId = "daily",
            title = "Clear the Bag",
            shortTitle = "Clear the Bag",
            description = "Empty the 50-tile bag in as few turns as possible for an efficiency bonus!",
            welcomeMessage = "Empty the 50-tile bag in as few turns as possible for an efficiency bonus!",
            isSoloOnly = true
        ),
        GameModeDescriptor(
            id = "SPEED_BLITZ",
            categoryId = "daily",
            title = "Speed Blitz",
            shortTitle = "Speed Blitz",
            description = "Fast-paced 2-minute time attack with streak multipliers and bonus seconds.",
            welcomeMessage = "2-minute clock is ticking! Build streaks for score multipliers & bonus seconds.",
            isSoloOnly = true
        ),
        GameModeDescriptor(
            id = "RACK_PRACTICE",
            categoryId = "daily",
            title = "Practice Tools",
            shortTitle = "Practice Tools",
            description = "Rack Trainer, Hook Master, Coach Lab & Curated Study Decks.",
            welcomeMessage = "Practice anagrams, hooks, rack-leave equity, and curated study decks.",
            isSoloOnly = true,
            usesPracticeOptions = true
        )
    )

    val multiplayerModes: List<GameModeDescriptor> = modes.filter { it.supportsMultiplayer }

    fun modeById(rawId: String?): GameModeDescriptor? {
        val norm = normalizeModeId(rawId)
        if (norm.startsWith("GRIDLOCK")) {
            return modes.firstOrNull { it.id == "GRIDLOCK_MEDIUM" }
        }
        return modes.firstOrNull { it.id == norm }
    }

    /** Canonical English preset titles matching Android's `strings.xml`. */
    fun presetTitle(id: RulesetPresets.PresetId): String = when (id) {
        RulesetPresets.PresetId.STANDARD -> "Standard 15×15"
        RulesetPresets.PresetId.QUICK_BLITZ -> "Quick Blitz 9×9 (60s/turn)"
        RulesetPresets.PresetId.TORUS_WRAP -> "Full Wrap 15×15 (All Edges)"
        RulesetPresets.PresetId.CYLINDER_WRAP -> "Side Wrap 15×15 (Left & Right)"
        RulesetPresets.PresetId.MEGA_25 -> "Mega Board 25×25 (8-Tile Rack)"
        RulesetPresets.PresetId.TOURNAMENT -> "Tournament (Double Challenge + 15m Clock)"
        RulesetPresets.PresetId.BILINGUAL_EN_ES -> "Bilingual EN + ES 15×15"
        RulesetPresets.PresetId.FOUR_WAY_WORDS -> "4-Way Words 15×15 (→↓←↑)"
        RulesetPresets.PresetId.MIRROR_PALINDROMES -> "Mirror & Palindromes"
        RulesetPresets.PresetId.CROSSWORD_ISLANDS -> "Crossword Islands"
        RulesetPresets.PresetId.MYSTERY_BONUSES -> "Mystery Bonuses"
        RulesetPresets.PresetId.SHIFTY_BOARD -> "Shifty Mode 11×11"
    }

    /** Exact Android English item names and descriptions for all 29 [ItemType] entries. */
    fun itemMetadata(type: ItemType): ItemDisplayMetadata = when (type) {
        ItemType.OVERWRITE_TILE -> ItemDisplayMetadata(
            type,
            "Tile Stacker",
            "Place 1 tile on top of an unstacked board tile on your next word (locked once stacked)."
        )
        ItemType.PEEK_RACK -> ItemDisplayMetadata(
            type,
            "Spyglass",
            "Reveal an opponent's tile rack for your next 2 turns."
        )
        ItemType.REVEAL_BAG -> ItemDisplayMetadata(
            type,
            "Bag X-Ray",
            "Reveal the exact remaining tile bag contents to every player for 4 turns."
        )
        ItemType.FREE_MULLIGAN -> ItemDisplayMetadata(
            type,
            "Free Mulligan",
            "Swap up to 3 chosen tiles from your rack with the bag without spending your turn."
        )
        ItemType.ROTATE_90 -> ItemDisplayMetadata(
            type,
            "Board Twist 90°",
            "Rotate the entire board 90° clockwise, including placed tiles and bonus squares."
        )
        ItemType.BALANCED_DRAFT -> ItemDisplayMetadata(
            type,
            "Balanced Draft",
            "Free-swap up to 2 non-blank tiles to draw guaranteed vowels or consonants from the bag."
        )
        ItemType.DROP_BEACON -> ItemDisplayMetadata(
            type,
            "Drop Beacon",
            "Spawn up to 2 fresh ★ Item Drop squares onto open board tiles."
        )
        ItemType.HOTSPOT_DOUBLE_LETTER -> ItemDisplayMetadata(
            type,
            "2× Letter Seed",
            "Plant a 2L bonus square on an empty square within 2 spaces of existing tiles."
        )
        ItemType.BAN_LETTER -> ItemDisplayMetadata(
            type,
            "Letter Embargo",
            "Ban a letter for 6 turns (max 2 active); anyone holding it may swap banned tiles for FREE."
        )
        ItemType.UNBAN_LETTER -> ItemDisplayMetadata(
            type,
            "Letter Amnesty",
            "Lift a letter embargo early and earn a +5 pt Amnesty Bonus."
        )
        ItemType.CAGE_BREAKER -> ItemDisplayMetadata(
            type,
            "Cage Breaker",
            "Shatter all caged tiles in a 3×3 area around a chosen caged tile and earn +4 bonus pts."
        )
        ItemType.CAGED_WORDS -> ItemDisplayMetadata(
            type,
            "Caged Words",
            "Cage the next tiles you play so no player can build off them, overwrite them, or steal blanks from them."
        )
        ItemType.EXPAND_BOARD -> ItemDisplayMetadata(
            type,
            "Expand Board",
            "Add a new outer ring of bonus squares around the board (+2 width & height)."
        )
        ItemType.HOTSPOT_TRIPLE_LETTER -> ItemDisplayMetadata(
            type,
            "3× Letter Seed",
            "Plant a 3L bonus square on an empty square within 2 spaces of existing tiles."
        )
        ItemType.GILD_TILE -> ItemDisplayMetadata(
            type,
            "Gild Tile",
            "Permanently add +4 points (up to 14 pts) to one non-blank tile on your rack."
        )
        ItemType.OVERFLOW_RACK -> ItemDisplayMetadata(
            type,
            "Overflow Rack",
            "Draw +3 tiles immediately and raise your rack limit by +3 for 2 turns (non-stacking)."
        )
        ItemType.ISLAND_ANCHOR -> ItemDisplayMetadata(
            type,
            "Island Anchor",
            "Play your next 2+ letter word anywhere on the board without connecting to existing tiles."
        )
        ItemType.SHRINK_BOARD -> ItemDisplayMetadata(
            type,
            "Shrink Board",
            "Trim the outer ring (-2 size, down to 7×7; max 6 edge tiles, recycled back into bag)."
        )
        ItemType.WORD_ZAPPER -> ItemDisplayMetadata(
            type,
            "Word Zapper",
            "Remove any word from the board (recycling its tiles to the bag) while keeping all scores."
        )
        ItemType.SCRAMBLE_RACK -> ItemDisplayMetadata(
            type,
            "Rack Scramble",
            "Replace a rack with fresh bag tiles (same count) and grant that seat a 2-turn shield."
        )
        ItemType.HOTSPOT_DOUBLE_WORD -> ItemDisplayMetadata(
            type,
            "2× Word Seed",
            "Plant a 2W bonus square on an empty square within 2 spaces of existing tiles."
        )
        ItemType.DOUBLE_WORD_BLESSING -> ItemDisplayMetadata(
            type,
            "2× Golden Word",
            "Double your next valid word score (up to +40 bonus pts)."
        )
        ItemType.TILE_CLONE -> ItemDisplayMetadata(
            type,
            "Tile Clone",
            "Duplicate one non-blank tile on your rack, adding a temporary copy for this turn."
        )
        ItemType.EXTRA_TURN -> ItemDisplayMetadata(
            type,
            "Extra Turn",
            "Gain +1 extra consecutive turn after this turn (cannot chain on a bonus turn)."
        )
        ItemType.MIRROR_CHARM -> ItemDisplayMetadata(
            type,
            "Mirror Charm",
            "Copy the effect of the last item activated by any opponent."
        )
        ItemType.WORD_STEALER -> ItemDisplayMetadata(
            type,
            "Word Stealer",
            "Curse an opponent so all points from their next word go to you instead of them."
        )
        ItemType.WILDCARD_FORGE -> ItemDisplayMetadata(
            type,
            "Wildcard Forge",
            "Transform one non-blank tile on your rack into a wildcard Blank tile."
        )
        ItemType.HOTSPOT_TRIPLE_WORD -> ItemDisplayMetadata(
            type,
            "3× Word Seed",
            "Plant a high-stakes 3W bonus square within 2 spaces of existing tiles — anyone can claim it!"
        )
        ItemType.BLITZ_FRENZY -> ItemDisplayMetadata(
            type,
            "Hyper Blitz",
            "Trigger a 25-second real-time frenzy with UNLIMITED TURNS for everyone (4-turn cooldown)."
        )
    }

    val allItemsMetadata: List<ItemDisplayMetadata> = ItemType.entries.map { itemMetadata(it) }

    fun aiStyleLabel(style: AiStyle): LabelOption = when (style) {
        AiStyle.BALANCED -> LabelOption(style.name, "Balanced", "Plays the best all-round move.")
        AiStyle.AGGRESSIVE -> LabelOption(style.name, "Bold", "Opens up the board and chases big seven-letter plays.")
        AiStyle.DEFENSIVE -> LabelOption(style.name, "Careful", "Blocks bonus squares and gives you few easy chances.")
        AiStyle.WORDSMITH -> LabelOption(style.name, "Wordsmith", "Loves long and unusual words, even for a few less points.")
    }

    val aiStyles: List<LabelOption> = AiStyle.entries.map { aiStyleLabel(it) }

    fun rackSortLabel(mode: RackSortMode): LabelOption = when (mode) {
        RackSortMode.SHUFFLE -> LabelOption(mode.name, "Shuffle")
        RackSortMode.ALPHABETICAL -> LabelOption(mode.name, "A–Z")
        RackSortMode.HIGH_POINTS -> LabelOption(mode.name, "Points")
        RackSortMode.VOWELS_FIRST -> LabelOption(mode.name, "Vowels")
    }

    val rackSortModes: List<LabelOption> = RackSortMode.entries.map { rackSortLabel(it) }

    fun themeCategoryLabel(cat: ThemeModeEngine.ThemeCategory): String = when (cat) {
        ThemeModeEngine.ThemeCategory.FOODS -> "Foods"
        ThemeModeEngine.ThemeCategory.COUNTRIES -> "Countries"
        ThemeModeEngine.ThemeCategory.EMOTIONS -> "Emotions"
        ThemeModeEngine.ThemeCategory.ANIMALS -> "Animals"
        ThemeModeEngine.ThemeCategory.SCIENCE_SPACE -> "Science & Space"
        ThemeModeEngine.ThemeCategory.SPORTS_GAMES -> "Sports & Games"
    }

    fun practiceModeLabel(pm: RackPracticeEngine.PracticeMode): String = when (pm) {
        RackPracticeEngine.PracticeMode.STANDARD -> "Standard"
        RackPracticeEngine.PracticeMode.MIRROR_PALINDROME -> "Mirror & Palindrome"
        RackPracticeEngine.PracticeMode.BINGO_HUNTER -> "Bingo Hunter"
        RackPracticeEngine.PracticeMode.HIGH_VALUE_DUMP -> "High-Value Dump"
    }

    fun curatedDeckLabel(dk: RackPracticeEngine.CuratedDeckKind): String = when (dk) {
        RackPracticeEngine.CuratedDeckKind.TWO_LETTER -> "2-Letter Words"
        RackPracticeEngine.CuratedDeckKind.Q_WITHOUT_U -> "Q without U"
        RackPracticeEngine.CuratedDeckKind.THREE_LETTER_POWER -> "3-Letter Power"
        RackPracticeEngine.CuratedDeckKind.VOWEL_DUMPS -> "Vowel Dumps"
        RackPracticeEngine.CuratedDeckKind.CONSONANT_DUMPS -> "Consonant Dumps"
        RackPracticeEngine.CuratedDeckKind.BINGO_STEMS -> "Bingo Stems"
    }

    val practiceSubModes: List<LabelOption> = listOf(
        LabelOption("RACK", "Rack Trainer"),
        LabelOption("HOOK", "Hook Master"),
        LabelOption("LEAVE", "Coach Lab"),
        LabelOption("DECK", "Curated Study Decks")
    )

    val gridlockSizes: List<LabelOption> = listOf(
        LabelOption("GRIDLOCK_SMALL", "Small (5×5)", "25 letters • Quick, bite-sized shift puzzle"),
        LabelOption("GRIDLOCK_MEDIUM", "Medium (10×10)", "100 letters • Balanced crossword challenge"),
        LabelOption("GRIDLOCK_LARGE", "Large (15×15)", "225 letters • Full-board marathon")
    )

    val boardSizeOptions: List<LabelOption> = listOf(
        LabelOption("9", "9×9 Quick"),
        LabelOption("11", "11×11 Medium"),
        LabelOption("15", "15×15 Standard")
    )

    val quickReactions: List<QuickReactionDescriptor> = listOf(
        QuickReactionDescriptor("NICE_PLAY", "👏", "Nice play!"),
        QuickReactionDescriptor("GOOD_GAME", "🤝", "Good game!"),
        QuickReactionDescriptor("THINKING", "🤔", "Thinking…"),
        QuickReactionDescriptor("WHOA", "😮", "Whoa!"),
        QuickReactionDescriptor("WELL_PLAYED", "🌟", "Well played!")
    )

    val bundledLexiconFiles: Map<String, String> = linkedMapOf(
        "en" to "en-open.lex",
        "es" to "es-starter.lex",
        "fr" to "fr-starter.lex",
        "de" to "de-starter.lex",
        "it" to "it-starter.lex",
        "pt" to "pt-starter.lex",
        "nl" to "nl-starter.lex",
        "pl" to "pl-starter.lex",
        "sv" to "sv-starter.lex",
        "ru" to "ru-starter.lex",
        "el" to "el-starter.lex",
        "uk" to "uk-starter.lex",
        "zh-pinyin" to "zh-pinyin-starter.lex",
        "zh-hanzi" to "zh-hanzi-starter.lex",
        "yue-jyutping" to "yue-jyutping-starter.lex",
        "yue-hanzi" to "yue-hanzi-starter.lex"
    )
}
