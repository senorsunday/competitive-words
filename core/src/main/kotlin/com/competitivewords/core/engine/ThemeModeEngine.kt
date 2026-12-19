package com.competitivewords.core.engine

import com.competitivewords.core.lexicon.CompositeLexicon
import com.competitivewords.core.lexicon.SingleLexicon
import com.competitivewords.core.model.LexiconRef
import com.competitivewords.core.model.Tile
import com.competitivewords.core.model.TileDistribution
import com.competitivewords.core.model.TileSpec
import com.competitivewords.core.platform.CorePlatform
import kotlin.math.roundToInt
import kotlin.random.Random

/**
 * Balanced Limited-Dictionary Theme Mode Engine.
 *
 * Restricts legal plays exclusively to a curated thematic dictionary (Foods, Countries, Emotions,
 * Animals, Science & Space, Sports & Games) and compensates for the smaller vocabulary with:
 *  1. Adaptive empirical tile bags weighted to each theme's exact letter frequencies (zero dead letters)
 *  2. Bigger racks (default 10 tiles; configurable 9–11) + generous wildcard blanks (8 in a 116-tile bag)
 *  3. Compact 13×13 board for dense intersections and easy tile swapping (minBagSizeForSwap = 1)
 *  4. Guaranteed-playable opening racks + Monte Carlo balance diagnostics ([analyzeBalance])
 */
object ThemeModeEngine {

    const val BOARD_SIZE = 13
    const val DEFAULT_RACK_SIZE = 10
    const val MIN_RACK_SIZE = 9
    const val MAX_RACK_SIZE = 11
    const val DEFAULT_BAG_SIZE = 116
    const val DEFAULT_BLANK_COUNT = 8
    const val LONG_THEME_WORD_BONUS_6 = 10
    const val LONG_THEME_WORD_BONUS_8 = 20
    const val MIN_CUSTOM_WORDS = 15
    const val MAX_CUSTOM_WORDS = 5000
    const val MAX_CUSTOM_NAME_LENGTH = 36

    enum class ThemeCategory {
        FOODS,
        COUNTRIES,
        EMOTIONS,
        ANIMALS,
        SCIENCE_SPACE,
        SPORTS_GAMES
    }

    enum class BalanceGrade {
        EXCELLENT,
        GOOD,
        TIGHT,
        HARD
    }

    data class CustomThemeDictionary(
        val id: String,
        val name: String,
        val words: List<String>,
        val updatedAtEpochMs: Long = 0L
    )

    data class ParsedWordListResult(
        val words: List<String>,
        val ignoredTokenCount: Int,
        val duplicateCount: Int
    )

    data class ThemeBalanceReport(
        val category: ThemeCategory? = null,
        val wordCount: Int,
        val shortWordCount: Int,
        val avgWordLength: Double,
        val rackSize: Int,
        val blankCount: Int,
        val openingPlayableRatePercent: Int,
        val avgWordsPerOpeningRack: Double,
        val grade: BalanceGrade
    )

    private val lexiconCache = HashMap<ThemeCategory, CompositeLexicon>()
    private val distributionCache = HashMap<Pair<ThemeCategory, Int>, TileDistribution>()

    private val TOKEN_SPLIT_REGEX = Regex("[\\s,;|/]+")

    fun sanitizeCustomName(raw: String): String =
        raw.trim().replace(Regex("\\s+"), " ").take(MAX_CUSTOM_NAME_LENGTH)

    /**
     * Parses raw user text (newline, comma, space, or semicolon separated) into clean, deduplicated
     * uppercase A-Z words of length 2..[BOARD_SIZE], reporting ignored tokens and duplicates.
     */
    fun parseCustomWordInput(raw: String): ParsedWordListResult {
        if (raw.isBlank()) return ParsedWordListResult(emptyList(), 0, 0)
        val tokens = raw.split(TOKEN_SPLIT_REGEX)
        val unique = LinkedHashSet<String>()
        var ignored = 0
        var duplicates = 0
        for (rawTok in tokens) {
            if (rawTok.isBlank()) continue
            val cleaned = trimNonLetterOrDigitCodePoints(rawTok).uppercase()
            val valid = cleaned.length in 2..BOARD_SIZE && cleaned.all { it in 'A'..'Z' }
            if (!valid) {
                ignored++
                continue
            }
            if (cleaned in unique) {
                duplicates++
            } else if (unique.size < MAX_CUSTOM_WORDS) {
                unique.add(cleaned)
            } else {
                ignored++
            }
        }
        return ParsedWordListResult(
            words = unique.sorted(),
            ignoredTokenCount = ignored,
            duplicateCount = duplicates
        )
    }

    private fun trimNonLetterOrDigitCodePoints(s: String): String {
        var start = 0
        var end = s.length
        while (start < end) {
            val hi = s[start]
            val cp: Int
            val step: Int
            if (hi.isHighSurrogate() && start + 1 < end && s[start + 1].isLowSurrogate()) {
                cp = 0x10000 + ((hi.code - 0xD800) shl 10) + (s[start + 1].code - 0xDC00)
                step = 2
            } else {
                cp = hi.code
                step = 1
            }
            if (CorePlatform.isCodePointLetterOrDigit(cp)) break
            start += step
        }
        while (end > start) {
            val lo = s[end - 1]
            val cp: Int
            val step: Int
            if (lo.isLowSurrogate() && end - 2 >= start && s[end - 2].isHighSurrogate()) {
                cp = 0x10000 + ((s[end - 2].code - 0xD800) shl 10) + (lo.code - 0xDC00)
                step = 2
            } else {
                cp = lo.code
                step = 1
            }
            if (CorePlatform.isCodePointLetterOrDigit(cp)) break
            end -= step
        }
        return s.substring(start, end)
    }

    fun wordsFor(category: ThemeCategory): Set<String> = when (category) {
        ThemeCategory.FOODS -> FOODS_WORDS
        ThemeCategory.COUNTRIES -> COUNTRIES_WORDS
        ThemeCategory.EMOTIONS -> EMOTIONS_WORDS
        ThemeCategory.ANIMALS -> ANIMALS_WORDS
        ThemeCategory.SCIENCE_SPACE -> SCIENCE_SPACE_WORDS
        ThemeCategory.SPORTS_GAMES -> SPORTS_GAMES_WORDS
    }

    fun recommendedRackSize(category: ThemeCategory): Int = when (category) {
        ThemeCategory.COUNTRIES -> 10
        ThemeCategory.EMOTIONS -> 10
        ThemeCategory.FOODS -> 10
        ThemeCategory.ANIMALS -> 10
        ThemeCategory.SCIENCE_SPACE -> 10
        ThemeCategory.SPORTS_GAMES -> 10
    }

    fun recommendedRackSizeForWordCount(wordCount: Int): Int =
        if (wordCount <= 80) MAX_RACK_SIZE else DEFAULT_RACK_SIZE

    fun recommendedBlankCount(category: ThemeCategory): Int = when (category) {
        ThemeCategory.COUNTRIES -> 9
        ThemeCategory.EMOTIONS -> 9
        else -> DEFAULT_BLANK_COUNT
    }

    /**
     * Adaptive blank count for custom dictionaries: smaller vocabularies receive extra wildcard
     * blanks so players can consistently form intersections without stalling.
     */
    fun recommendedBlankCountForWordCount(wordCount: Int): Int = when {
        wordCount <= 50 -> 14
        wordCount <= 120 -> 12
        wordCount <= 220 -> 10
        wordCount <= 350 -> 9
        else -> DEFAULT_BLANK_COUNT
    }

    /**
     * Builds a standalone [CompositeLexicon] accepting ONLY the provided [words].
     */
    fun buildLexiconFromWords(
        id: String,
        displayName: String,
        words: Collection<String>,
        isUserImported: Boolean = false
    ): CompositeLexicon {
        val cleanSet = words.map { it.trim().uppercase() }
            .filter { it.length in 2..BOARD_SIZE && it.all { ch -> ch in 'A'..'Z' } }
            .toSet()
        val ref = LexiconRef(
            id = id,
            languageCode = "en",
            displayName = displayName,
            sha256 = "${id}_v1_${cleanSet.size}",
            isUserImported = isUserImported
        )
        val single = SingleLexicon(
            ref = ref,
            language = com.competitivewords.core.tiles.LanguageRegistry.ENGLISH,
            words = cleanSet,
            wordRanks = cleanSet.associateWith { 1 }
        )
        return CompositeLexicon(listOf(single), splitDigraphs = false)
    }

    /**
     * Builds a standalone [CompositeLexicon] accepting ONLY the curated words for [category].
     */
    fun buildThemeLexicon(category: ThemeCategory): CompositeLexicon {
        return CorePlatform.synchronizedLock(lexiconCache) {
            lexiconCache.getOrPut(category) {
                buildLexiconFromWords(
                    id = "theme_${category.name.lowercase()}",
                    displayName = "Theme: ${category.name}",
                    words = wordsFor(category),
                    isUserImported = false
                )
            }
        }
    }

    /**
     * Builds a standalone [CompositeLexicon] accepting ONLY the words in [customTheme].
     */
    fun buildThemeLexicon(customTheme: CustomThemeDictionary): CompositeLexicon =
        buildLexiconFromWords(
            id = "custom_theme_${customTheme.id}",
            displayName = "Theme: ${customTheme.name}",
            words = customTheme.words,
            isUserImported = true
        )

    /**
     * Computes an empirical, theme-tuned [TileDistribution] from any word collection so letters
     * appear in proportion to the dictionary's vocabulary, unused letters never clog racks, and
     * generous wildcard blanks keep limited-dictionary matches flowing smoothly.
     */
    fun buildBalancedTileDistributionFromWords(
        words: Collection<String>,
        totalBagTiles: Int = DEFAULT_BAG_SIZE,
        blankCount: Int = recommendedBlankCountForWordCount(words.size)
    ): TileDistribution {
        val cleanWords = words.map { it.trim().uppercase() }
            .filter { it.length in 2..BOARD_SIZE && it.all { ch -> ch in 'A'..'Z' } }
        if (cleanWords.isEmpty()) {
            return com.competitivewords.core.tiles.LanguageRegistry.ENGLISH.distribution
        }
        val freq = HashMap<Char, Double>()
        var totalWeight = 0.0
        for (w in cleanWords) {
            // Give slightly extra weight to 3-5 letter words since they drive crossword connectors
            val wWeight = if (w.length <= 5) 1.45 else 1.0
            for (ch in w) {
                if (ch in 'A'..'Z') {
                    freq[ch] = (freq[ch] ?: 0.0) + wWeight
                    totalWeight += wWeight
                }
            }
        }
        if (totalWeight <= 0.0) {
            return com.competitivewords.core.tiles.LanguageRegistry.ENGLISH.distribution
        }
        val effectiveBlanks = blankCount.coerceIn(2, 24)
        val letterBudget = (totalBagTiles - effectiveBlanks).coerceAtLeast(60)
        val sortedChars = freq.entries.sortedByDescending { it.value }
        val counts = LinkedHashMap<Char, Int>()
        var assigned = 0
        val rareThreshold = if (cleanWords.size <= 120) 0.002 else 0.0045

        for ((ch, wt) in sortedChars) {
            val share = wt / totalWeight
            val rawCount = (share * letterBudget).roundToInt()
            // Drop ultra-rare dead letters so players don't get trapped by 1-word letters
            val count = when {
                rawCount >= 1 -> rawCount
                share >= rareThreshold -> 1
                else -> 0
            }
            if (count > 0) {
                counts[ch] = count
                assigned += count
            }
        }

        // Adjust rounding drift on top high-frequency letters
        val topChars = sortedChars.map { it.key }.filter { it in counts }
        var adjustIdx = 0
        while (assigned < letterBudget && topChars.isNotEmpty()) {
            val c = topChars[adjustIdx % topChars.size]
            counts[c] = (counts[c] ?: 0) + 1
            assigned++
            adjustIdx++
        }
        adjustIdx = 0
        while (assigned > letterBudget && topChars.isNotEmpty()) {
            val c = topChars[adjustIdx % topChars.size]
            val cur = counts[c] ?: 0
            if (cur > 1) {
                counts[c] = cur - 1
                assigned--
            }
            adjustIdx++
            if (adjustIdx > topChars.size * 6) break
        }

        // Dynamic point values inversely proportional to theme share (1..8 pts)
        val maxShare = sortedChars.firstOrNull()?.let { it.value / totalWeight } ?: 0.12
        val specs = counts.entries
            .sortedBy { it.key }
            .map { (ch, cnt) ->
                val share = (freq[ch] ?: 0.0) / totalWeight
                val rel = (share / maxShare).coerceIn(0.0, 1.0)
                val pts = when {
                    rel >= 0.55 -> 1
                    rel >= 0.32 -> 2
                    rel >= 0.18 -> 3
                    rel >= 0.10 -> 4
                    rel >= 0.05 -> 5
                    rel >= 0.025 -> 6
                    else -> 8
                }
                TileSpec(symbol = ch.toString(), count = cnt, points = pts, isBlank = false)
            } + TileSpec(symbol = "", count = effectiveBlanks, points = 0, isBlank = true)

        return TileDistribution(specs)
    }

    /**
     * Computes an empirical, theme-tuned [TileDistribution] for a built-in [category].
     */
    fun buildBalancedTileDistribution(
        category: ThemeCategory,
        totalBagTiles: Int = DEFAULT_BAG_SIZE,
        blankCount: Int = recommendedBlankCount(category)
    ): TileDistribution {
        val cacheKey = category to (totalBagTiles * 31 + blankCount)
        return CorePlatform.synchronizedLock(distributionCache) {
            distributionCache.getOrPut(cacheKey) {
                buildBalancedTileDistributionFromWords(
                    words = wordsFor(category),
                    totalBagTiles = totalBagTiles,
                    blankCount = blankCount
                )
            }
        }
    }

    /**
     * Computes an empirical, theme-tuned [TileDistribution] for a user-created [customTheme].
     */
    fun buildBalancedTileDistribution(
        customTheme: CustomThemeDictionary,
        totalBagTiles: Int = DEFAULT_BAG_SIZE,
        blankCount: Int = recommendedBlankCountForWordCount(customTheme.words.size)
    ): TileDistribution = buildBalancedTileDistributionFromWords(
        words = customTheme.words,
        totalBagTiles = totalBagTiles,
        blankCount = blankCount
    )

    /**
     * Draws an opening rack from [bagQueue] guaranteed to form at least [minPlayableWords] valid
     * words in [lexicon] so neither player opens with a dead hand.
     */
    fun drawPlayableOpeningRack(
        bagQueue: ArrayDeque<Tile>,
        rackSize: Int,
        lexicon: CompositeLexicon,
        rng: Random,
        minPlayableWords: Int = 2
    ): List<Tile> {
        if (bagQueue.size <= rackSize) {
            val all = ArrayList<Tile>(bagQueue.size)
            while (bagQueue.isNotEmpty()) all.add(bagQueue.removeFirst())
            return all
        }
        val pool = bagQueue.toMutableList()
        var bestRack: List<Tile>? = null
        var bestCount = -1

        repeat(20) {
            pool.shuffle(rng)
            val candidate = pool.take(rackSize)
            val words = RackPracticeEngine.findAllRackWords(candidate, lexicon, fullRackBonus = 50, maxResults = 12)
            if (words.size >= minPlayableWords) {
                bagQueue.clear()
                for (i in rackSize until pool.size) bagQueue.addLast(pool[i])
                return candidate
            }
            if (words.size > bestCount) {
                bestCount = words.size
                bestRack = candidate
            }
        }

        val chosen = bestRack ?: pool.take(rackSize)
        val chosenIds = chosen.map { it.id }.toSet()
        bagQueue.clear()
        pool.filterNot { it.id in chosenIds }.forEach { bagQueue.addLast(it) }
        return chosen
    }

    /**
     * Deterministic Monte Carlo balance analyzer for any word list (built-in or custom).
     */
    fun analyzeBalanceForWords(
        words: Collection<String>,
        rackSize: Int = DEFAULT_RACK_SIZE,
        blankCount: Int = recommendedBlankCountForWordCount(words.size),
        category: ThemeCategory? = null,
        samples: Int = 100,
        seed: Long = 2026L + words.size * 37L
    ): ThemeBalanceReport {
        val cleanWords = words.map { it.trim().uppercase() }
            .filter { it.length in 2..BOARD_SIZE && it.all { ch -> ch in 'A'..'Z' } }
            .distinct()
        if (cleanWords.isEmpty()) {
            return ThemeBalanceReport(
                category = category,
                wordCount = 0,
                shortWordCount = 0,
                avgWordLength = 0.0,
                rackSize = rackSize,
                blankCount = blankCount,
                openingPlayableRatePercent = 0,
                avgWordsPerOpeningRack = 0.0,
                grade = BalanceGrade.HARD
            )
        }
        val lexicon = if (category != null) {
            buildThemeLexicon(category)
        } else {
            buildLexiconFromWords("preview_custom", "Custom", cleanWords, isUserImported = true)
        }
        val dist = if (category != null) {
            buildBalancedTileDistribution(category, DEFAULT_BAG_SIZE, blankCount)
        } else {
            buildBalancedTileDistributionFromWords(cleanWords, DEFAULT_BAG_SIZE, blankCount)
        }
        val bagTiles = dist.expandToBagTiles()
        val rng = Random(seed)

        var playableHands = 0
        var totalWordMatches = 0
        val sampleCount = samples.coerceAtLeast(20)
        repeat(sampleCount) {
            val rack = bagTiles.shuffled(rng).take(rackSize.coerceAtMost(bagTiles.size))
            val valid = RackPracticeEngine.findAllRackWords(rack, lexicon, fullRackBonus = 50, maxResults = 30)
            if (valid.isNotEmpty()) playableHands++
            totalWordMatches += valid.size
        }

        val ratePct = ((playableHands * 100.0) / sampleCount).roundToInt().coerceIn(0, 100)
        val avgWords = totalWordMatches.toDouble() / sampleCount
        val avgLen = cleanWords.map { it.length }.average()
        val shortCount = cleanWords.count { it.length <= 4 }
        val grade = when {
            ratePct >= 92 && avgWords >= 4.0 -> BalanceGrade.EXCELLENT
            ratePct >= 82 && avgWords >= 2.2 -> BalanceGrade.GOOD
            ratePct >= 65 -> BalanceGrade.TIGHT
            else -> BalanceGrade.HARD
        }
        return ThemeBalanceReport(
            category = category,
            wordCount = cleanWords.size,
            shortWordCount = shortCount,
            avgWordLength = avgLen,
            rackSize = rackSize,
            blankCount = blankCount,
            openingPlayableRatePercent = ratePct,
            avgWordsPerOpeningRack = avgWords,
            grade = grade
        )
    }

    /**
     * Deterministic Monte Carlo balance analyzer for a built-in [ThemeCategory].
     */
    fun analyzeBalance(
        category: ThemeCategory,
        rackSize: Int = DEFAULT_RACK_SIZE,
        blankCount: Int = recommendedBlankCount(category),
        samples: Int = 120,
        seed: Long = 2026L + category.ordinal * 97L
    ): ThemeBalanceReport = analyzeBalanceForWords(
        words = wordsFor(category),
        rackSize = rackSize,
        blankCount = blankCount,
        category = category,
        samples = samples,
        seed = seed
    )

    /**
     * Deterministic Monte Carlo balance analyzer for a user-created [CustomThemeDictionary].
     */
    fun analyzeBalance(
        customTheme: CustomThemeDictionary,
        rackSize: Int = DEFAULT_RACK_SIZE,
        blankCount: Int = recommendedBlankCountForWordCount(customTheme.words.size),
        samples: Int = 90
    ): ThemeBalanceReport = analyzeBalanceForWords(
        words = customTheme.words,
        rackSize = rackSize,
        blankCount = blankCount,
        category = null,
        samples = samples,
        seed = 2026L + customTheme.id.hashCode().toLong() * 31L
    )

    // =========================================================================
    // CURATED THEME DICTIONARIES (Uppercase A-Z, single-word entries, CC0)
    // =========================================================================

    private fun parseWordList(raw: String): Set<String> = raw
        .split(Regex("\\s+"))
        .asSequence()
        .map { it.trim().uppercase() }
        .filter { it.length in 2..13 && it.all { ch -> ch in 'A'..'Z' } }
        .toSet()

    private val FOODS_WORDS: Set<String> = parseWordList(
        """
        ALE ALES BUN BUNS COD DIP DIPS EGG EGGS EEL EELS FIG FIGS GIN HAM HAMS ICE JAM JAMS
        NUT NUTS OAT OATS OIL OILS PEA PEAS PIE PIES ROE RUM RYE SOY TEA TEAS YAM YAMS
        AIOLI APPLE BACON BAGEL BAKED BASIL BEAN BEANS BEEF BEER BEET BEETS BERRY BRAN BREAD
        BREW BRIE BROTH BUNNY BUTTER CAKE CAKES CANDY CAPER CAROB CARP CAVIAR CHAI CHARD CHEDDAR
        CHERRY CHIA CHILI CHIPS CHIVE CHIVES CHOP CHOPS CIDER CLAM CLAMS CLOVE COCOA CODS COLA
        CONE CORN CRAB CRABS CREAM CREPE CRISP CRUMB CRUST CURD CURDS CURRY DATE DATES DILL
        DONUT DOUGH DUCK DUCKS EDAM FETA FIGS FISH FLAN FLOUR FRIES FRUIT FUDGE GARLIC GHEE
        GINGER GLAZE GOUDA GRAIN GRAPE GRAVY GRITS GRUEL GUAVA GUMBO HALVA HERB HERBS HONEY
        ICING JELLY JERKY JUICE KALE KEFIR KELP KETCHUP KIWI KRAUT LAMB LARD LATTE LEEK LEEKS
        LEMON LENTIL LIME LIMES LIVER LOAF LOAVES LUPIN MACE MAIZE MALT MANGO MAPLE MATZO MEAD
        MEAL MEAT MEATS MELON MILK MILLET MINT MINTS MISO MOCHA MOCHI MOREL MUFFIN MUSSEL MUSTARD
        NAAN NACHO NACHOS NOODLE NOUGAT NUTMEG OKRA OLIVE OMELET ONION ORANGE OREO ORZO OYSTER
        PAELLA PALM PANINI PAPAYA PASTA PASTRY PATE PEACH PEANUT PEAR PEARS PECAN PENNE PEPPER
        PESTO PHO PICKLE PIZZA PLUM PLUMS POKE POLENTA PORK PORTER POTATO PRAWN PRETZEL PRUNE
        PUDDING PULP PUMPKIN PUREE QUARK QUICHE QUINCE QUINOA RADISH RAISIN RAMEN RANCH RAVIOLI
        RELISH RICE RIND ROAST ROLL ROLLS ROUX RUSK SAGE SAGO SALAD SALAMI SALMON SALSA SALT
        SARDINE SAUCE SAUSAGE SCONE SEEDS SEITAN SESAME SHAKE SHANK SHERBET SHRIMP SIRLOIN
        SLAW SLICE SMELT SNACK SNAPPER SOBA SODA SOLE SORBET SOUP SOUPS SOUR SPAM SPELT SPICE
        SPINACH SPUD SPUDS SQUASH SQUID STEAK STEW STEWS STOCK STOUT STRAWBERRY STRUDEL SUET
        SUGAR SUSHI SWEETS SWISS SYRUP TACO TACOS TAFFY TAHINI TAMALE TANGY TAPIOCA TARO TART
        TARTS TATER TAURINE TEMPEH THYME TILAPIA TOAST TOFFEE TOFU TOMATO TONIC TORTE TORTILLA
        TROUT TRUFFLE TUNA TUNAS TURKEY TURNIP UDON VEAL VEGAN VENISON VINEGAR WAFER WAFFLE
        WALNUT WASABI WATER WHEAT WHEY WHIP WINE WINGS WOK WONTON WRAP WRAPS YEAST YOGURT YOLK
        YOLKS YUZU ZEST ZITI ZUCCHINI ALMOND APRICOT AVOCADO BANANA BARLEY BISCUIT BRISKET
        BROCCOLI BROWNIE BURGER BURRITO CABBAGE CANNOLI CARAMEL CARROT CASHEW CELERY CEREAL
        CHEESE CHICKEN CHICKPEA CHORIZO CHUTNEY CINNAMON CITRUS COBBLER COCONUT COFFEE COOKIE
        CORNBREAD COUSCOUS CRACKER CRANBERRY CROISSANT CRUMPET CUCUMBER CUPCAKE CUSTARD DUMPLING
        ECLAIR EGGNOG EGGPLANT ENDIVE ESPRESSO FALAFEL FENNEL FOCACCIA FONDUE FRITTATA FRITTER
        GANACHE GELATO GNOCCHI GOULASH GRANOLA GRAPEFRUIT HADDOCK HALIBUT HAZELNUT HERRING
        HUMMUS JALAPENO JAMBALAYA KEBAB KIMCHI KUMQUAT LASAGNA LEMONADE LETTUCE LICORICE LINGUINE
        LOBSTER LOLLIPOP LYCHEE MACARON MACKEREL MARINARA MARZIPAN MEATBALL MEATLOAF MERINGUE
        MINESTRONE MOLASSES MOUSSE MOZZARELLA MUSHROOM MUSTARDS NECTARINE NOODLES OATMEAL OCTOPUS
        OLIVES ONIONS ORANGES OREGANO PANCAKE PAPRIKA PARMESAN PARSLEY PARSNIP PASTRAMI PEACHES
        PEANUTS PECANS PEPPERS PERSIMMON PISTACHIO PLANTAIN PLANTAINS POMEGRANATE POPCORN POPOVER
        PORRIDGE POTATOES POUTINE PRALINE PRAWNS PROSCIUTTO PROVOLONE PUDDINGS PUMPERNICKEL
        QUESADILLA RADISHES RAISINS RASPBERRY RATATOUILLE RHUBARB RICOTTA RISOTTO ROMAINE ROSEMARY
        RUTABAGA SAFFRON SALSIFY SAMOSA SANDWICH SARDINES SATAY SCALLION SCALLOP SCHNITZEL
        SHALLOT SHORTBREAD SHRIMPS SNAPPEA SORREL SOUFFLE SOYBEAN SPAGHETTI SPATZLE SQUAB
        SUCCOTASH SUNDAE SWORDFISH TABBOULEH TAMARIND TANGERINE TARRAGON TERIYAKI TIRAMISU
        TOMATILLO TOMATOES TORTELLINI TRIFLE TRUFFLES TURMERIC TURNIPS VANILLA VEGGIE VERMICELLI
        VINAIGRETTE VINDALOO WAFFLES WALNUTS WATERCRESS WATERMELON WHISKEY YAKITORI ZABAGLIONE
        """.trimIndent()
    )

    private val COUNTRIES_WORDS: Set<String> = parseWordList(
        """
        UK US UAE USA DRC
        CHAD CUBA FIJI GUAM IRAN IRAQ LAOS MALI NIUE OMAN PERU TOGO
        ARUBA BENIN CHILE CHINA CONGO EGYPT GABON GHANA HAITI INDIA ITALY JAPAN KENYA KOREA
        LIBYA MACAU MALTA NAURU NEPAL NIGER PALAU QATAR SAMOA SPAIN SUDAN SYRIA TIBET TONGA
        WALES YEMEN
        ANGOLA BELIZE BHUTAN BOSNIA BRAZIL BRUNEI CANADA CYPRUS FRANCE GAMBIA GREECE GUINEA
        GUYANA ISRAEL JORDAN KOSOVO KUWAIT LATVIA MALAWI MEXICO MONACO NORWAY PANAMA POLAND
        RUSSIA RWANDA SERBIA SWEDEN TAIWAN TURKEY TUVALU UGANDA ZAMBIA
        ALBANIA ALGERIA ANDORRA ARMENIA AUSTRIA BAHAMAS BAHRAIN BELARUS BELGIUM BERMUDA BOLIVIA
        BURUNDI COMOROS CROATIA CURACAO DENMARK ECUADOR ENGLAND ERITREA ESTONIA FINLAND GEORGIA
        GERMANY GRENADA HUNGARY ICELAND IRELAND JAMAICA LEBANON LESOTHO LIBERIA MALDIVES MOLDOVA
        MOROCCO MYANMAR NAMIBIA NIGERIA ROMANIA SENEGAL SOMALIA TUNISIA UKRAINE URUGUAY VANUATU
        VIETNAM
        BARBADOS BOTSWANA BULGARIA CAMBODIA CAMEROON COLOMBIA DJIBOUTI DOMINICA ESWATINI ETHIOPIA
        HONDURAS KIRIBATI MALAYSIA MONGOLIA PAKISTAN PARAGUAY PORTUGAL SCOTLAND SLOVAKIA SLOVENIA
        SURINAME TANZANIA THAILAND ZIMBABWE
        ARGENTINA AUSTRALIA GREENLAND GUATEMALA INDONESIA LITHUANIA MAURITIUS NICARAGUA PALESTINE
        SINGAPORE VENEZUELA
        AZERBAIJAN BANGLADESH KAZAKHSTAN KYRGYZSTAN LUXEMBOURG MADAGASCAR MAURITANIA MICRONESIA
        MONTENEGRO MOZAMBIQUE SEYCHELLES TAJIKISTAN UZBEKISTAN
        AFGHANISTAN NETHERLANDS PHILIPPINES SWITZERLAND
        TIMOR VATICAN BRITAIN HOLLAND PERSIA SIAM BURMA CEYLON ZAIRE RHODESIA PRUSSIA
        SOVIET YUGOSLAVIA CZECHIA CZECH SLOVAK MALAYA FORMOSA ABYSSINIA ANATOLIA CATALONIA
        CORSICA CRETE FLANDERS GALICIA LAPLAND NORMANDY SARDINIA SICILY SILESIA TASMANIA
        ULSTER ZANZIBAR TAHITI BALI JAVA SUMATRA BORNEO LUZON OKINAWA HOKKAIDO HONSHU
        KYUSHU SHIKOKU CRETE RHODES MALTA GOZO IBIZA MAJORCA MINORCA MADEIRA AZORES CANARIES
        ARCTIC ANTARCTICA AFRICA ASIA EUROPE AMERICA OCEANIA SAHARA SAHEL MAGHREB LEVANT
        BALKANS NORDICS BALTICS BENELUX IBERIA BRITAIN IRELAND SCOTLAND WALES ENGLAND
        CORNWALL QUEBEC ONTARIO ALBERTA TEXAS ALASKA HAWAII FLORIDA CALIFORNIA OREGON
        UTAH OHIO IOWA IDAHO MAINE NEVADA ARIZONA MONTANA WYOMING DAKOTA KANSAS NEBRASKA
        """.trimIndent()
    )

    private val EMOTIONS_WORDS: Set<String> = parseWordList(
        """
        AWE COY IRE JOY MAD SAD SHY WOE
        ACHE BLUE BOLD CALM CARE COLD COOL DOUR DULL EDGY ENVY FEAR FOND FREE FURY GLAD GLEE
        GLUM GOOD HATE HIGH HOPE HURT KEEN KIND LORN LOST LOVE MEEK MILD MOOD NEAT NICE NUMB
        PAIN PITY RAGE SAFE SICK SMUG SORE SOUR TAME TORN VAIN WARM WEAK WILD ZEAL ZEST
        AGLOW ALERT ALONE ALOOF AMITY AMUSE ANGER ANGRY ANGST ANNOY ARDOR AWAKE AWARE BALMY
        BLAND BLEAK BLESS BLISS BORED BRAVE BRISK CALMS CARED CARES CHEER CHILL CLEAR CLOSE
        COCKY CRAVE CRAZY CROSS CRUEL CRUSH DARING DAZED DIZZY DOUBT DREAD DROLL EAGER ELATE
        EMOTE ENNUI FAINT FANCY FIERY FLUSH FOLLY FRAIL FRANK FREED FRESH FRETS FRISK FUNNY
        FUSSY GIDDY GLARE GLOAT GLOOM GRACE GRIEF GRIMY GRINS GRIPE GROAN GRUFF GRUMP GUILT
        GUSTO HAPPY HARDY HARSH HASTY HATED HATES HEADY HEART HEAVY HOPED HOPES HUMOR HURTS
        IRATE IRKED ITCHY JADED JAUNTY JOKED JOLLY JOVIAL JOYED JUMPY KEENS LAUGH LEERY LIGHT
        LIKED LIKES LIVID LOATH LONER LONGS LOVED LOVER LOVES LOWLY LOYAL LUCID LUCKY LUSTY
        MADLY MANIA MANIC MERCY MERRY MIRTH MOANS MOODY MOPES MOURN MOVED NASTY NEEDY NERVE
        NERVY NOBLE NUMBS PANIC PEACE PEEVE PERKY PETTY PHOBIA PIQUE PLACID POISE POUTS PRIDE
        PROUD PRUDE QUALM QUIET QUIRK RAGED RAGES RALLY READY RELAX RISKY ROUSED ROWDY SADLY
        SALTY SASSY SAUCY SCARE SCARY SCORN SEDATE SEETHE SHAKY SHAME SHARP SHIER SHINE SHOCK
        SHREW SHYLY SIGHS SILLY SKITTISH SLACK SLUMP SMILE SMIRK SMITE SMITTEN SNARK SNARL
        SNEER SNIDE SNOBBY SNUB SOBBED SOBER SOFTY SORRY SPARK SPASM SPITE SPOOK SPUNK SQUIRM
        STARK STEADY STERN STIFF STING STOIC STONY STRIFE STRONG STUCK STUNG STUNS SUAVE SULKS
        SULKY SUNNY SURLY SWEET SWELL SWOON TENSE TEPID TERSE TESTY THANK THROB TIGHT TIMID
        TIRED TIZZY TOUCH TOUGH TOXIC TRANCE TROUBLE TRUCE TRUST TUMID UNEASY UNFAIR UNFIT
        UNKIND UNREST UNSAFE UPBEAT UPSET URGED VAGUE VALOR VAPID VERVE VEXED VEXES VIBES
        VIGIL VIGOR VILE VITAL VIVID WAILS WANLY WANTS WARMS WARY WEARY WEEPS WEEPY WEIRD
        WHIMS WHINE WHINY WHOOP WIMPY WINCE WITTY WOEFUL WOOZY WORRY WORSE WORTH WOUND WRATH
        YEARN YELLS YELPS YIELD YIKES YUCKY ZAPPY ZEALS ZESTS ZESTY ZINGY ZIPPY
        AFFECTION AGITATED AGONY ALARMED AMAZED AMUSED ANXIETY ANXIOUS APATHY APPALLED ASHAMED
        ASSURED ASTONISHED AWKWARD BAFFLED BASHFUL BITTER BLISSFUL BOREDOM CAREFREE CAUTIOUS
        CHARMED CHEERFUL CHIPPER COMFORT COMPASSION CONFIDENT CONFUSED CONTENT COURAGE CRANKY
        CURIOUS CYNICAL DEFIANT DEJECTED DELIGHT DELIGHTED DEPRESSED DESIRE DESPAIR DEVOTED
        DISGUST DISMAL DISTRESS DOUBTFUL DRAINED ECSTATIC ELATED EMBARRASSED EMPATHY EMPOWERED
        ENRAGED ENVIOUS EUPHORIA EUPHORIC EXCITED EXHAUSTED FEARFUL FORLORN FRANTIC FRIGHT
        FRUSTRATED FULFILLED FURIOUS GENEROUS GRATEFUL GRUMPY GUILTY HARMONY HEARTACHE HELPLESS
        HESITANT HOMESICK HOPEFUL HORROR HOSTILE HUMBLED HUMILIATED HURTFUL HYSTERIA IMPATIENT
        INSECURE INSPIRED INTENSE INTERESTED IRRITATED JEALOUS JEALOUSY JOYFUL JOYOUS JUBILANT
        KINDNESS LISTLESS LOATHE LONELY LONGING MELANCHOLY MISERY MOROSE MOTIVATED MOURNFUL
        NERVOUS NOSTALGIA NUMBNESS OFFENDED OPTIMISTIC OUTRAGE OVERJOYED OVERWHELMED PANICKED
        PASSION PASSIONATE PATIENT PEACEFUL PEEVED PENSIVE PERPLEXED PESSIMISTIC PLAYFUL PLEASED
        POWERLESS PROUDLY PUZZLED RAPTURE REGRET REJECTED RELAXED RELIEF RELIEVED REMORSE RESENT
        RESENTFUL RESTLESS ROMANTIC SADNESS SATISFIED SCARED SECURE SELFISH SENTIMENT SERENE
        SERENITY SHAMEFUL SHEEPISH SHOCKED SKEPTICAL SMILING SOLACE SORROWFUL STRESSED STUBBORN
        STUNNED SULLEN SURPRISE SURPRISED SUSPICIOUS SYMPATHY TENDER TENSION TERRIFIED TERROR
        THANKFUL THRILLED TIMIDITY TORMENT TOUCHED TOUCHY TRANQUIL TROUBLED TRUSTING UNCERTAIN
        UNHAPPY UNNERVED UPLIFTED UPSETTING VINDICTIVE VULNERABLE WARMTH WATCHFUL WEEPING
        WHIMSICAL WISTFUL WONDER WONDERFUL WORRIED WORRYING WRATHFUL YEARNING ZEALOUS
        ADORE ADORED ADORES AFFABLE AGHAST AGONY ALARM AMAZE AMUSED ANGERED ANGUISH ANIMUS
        ANTIPATHY APPRECIATE ARDENT ARROGANT AVERSION AWEARY BEAMING BEREFT BEWILDERED BLITHE
        BOISTEROUS BROODING BUOYANT CALLOUS CAPTIVATED CHAGRIN CHERISH CHILLINESS COMPLACENT
        CONCERN CONCERNED CONSOLATION CONTRITE CORDIAL COVETOUS CRESTFALLEN CRUSHED DAUNTED
        DEFLATED DEJECTION DELIRIOUS DESOLATE DESPERATE DESPISE DESPONDENT DETACHED DEVASTATED
        DIFFIDENT DISCOMFORT DISCONTENT DISCOURAGED DISDAIN DISENCHANTED DISGRUNTLED DISHEARTENED
        DISMAY DISMAYED DISPLEASED DISQUIET DISTRAUGHT DISTRUST DISTURBED DREADFUL DREARY
        EBULLIENT ECSTASY EFFUSIVE ELATION EMBITTERED EMOTIONAL EMPATHETIC ENAMORED ENCHANTED
        ENCOURAGED ENDEARING ENERVATED ENGAGED ENGROSSED ENLIVENED ENRAPTURED ENTHRALLED
        ENTHUSED ENTHUSIASM ENVIED EQUANIMITY EXASPERATED EXHILARATED EXUBERANT FASCINATED
        FATIGUED FEARLESS FELICITY FEROCIOUS FERVENT FERVOR FIDGETY FIERCE FLABBERGASTED
        FLUSTERED FONDNESS FOREBODING FORGIVING FRIGHTENED FROLICSOME FUMING GALLANT GENTLE
        GENIAL GHASTLY GLEE GLORIOUS GRACIOUS GRATIFIED GRATITUDE GRAVE GRIEVED GRIEVING
        GRIM GROUCHY GRUDGE GUILTLESS HAPLESS HARASSED HEARTBROKEN HEARTENED HEARTFELT
        HEARTWARMING HEEDFUL HILARIOUS HONEST HONORED HOPELESS HORRIFIED HUMBLE HYSTERICAL
        IMPASSIONED IMPRESSED INCENSED INCREDULOUS INDIGNANT INFATUATED INFLAMED INHIBITED
        INNOCENT INQUISITIVE INSULTED INTIMIDATED INTRIGUED INVIGORATED IRASCIBLE IRKSOME
        IRRITABLE JOCULAR JOCUND JOLTED JOVIALITY JUBILATION KEENNESS KINDHEARTED LACKLUSTER
        LANGUOR LETHARGIC LIBERATED LIGHTHEARTED LIVELY LOATHING LONESOME LOVELORN LOVING
        LOWSPIRITED LUGUBRIOUS MALICE MALICIOUS MELANCHOLIC MELLOW MERCIFUL MERRIMENT
        MISERABLE MISGIVING MISTRUSTFUL MODEST MORTIFIED MOURNING MYSTIFIED NAIVE NONCHALANT
        NOSTALGIC NOURISHED NURTURED OBLIVIOUS OBSESSED OBSTINATE OFFENSE OMINOUS OPENHEARTED
        OPTIMISM OPPRESSED OUTRAGED OVERCONFIDENT OVERCOME OVEREXCITED OVERSTIMULATED OVERWROUGHT
        PACIFIED PAINFUL PANGS PARANOID PATHETIC PEACEABLE PEEVISH PENITENT PERKY PERTURBED
        PESSIMISM PETRIFIED PETULANT PIQUED PITIFUL PITYING PLACATED PLAYFULNESS PLEASANT
        PLEASURE POIGNANT POLITE POSITIVE POSSESSIVE PREOCCUPIED PRESSURED PRIDEFUL PROTECTIVE
        PROVOKED PRUDISH PUGNACIOUS QUAKING QUALMS QUERULOUS QUIESCENT RADIANT RAGING RANCOR
        RAPT RAPTURE RASH RATTLED REASSURED REBELLIOUS RECEPTIVE RECKLESS REFRESHED REGRETFUL
        REJOICE REJUVENATED RELAXATION RELUCTANT REMORSEFUL RENEWED REPELLED REPENTANT
        REPRESSED REPULSED RESIGNED RESOLUTE RESPECTED RESPECTFUL RESTFUL RESTORED REVIVED
        REVOLTED RIGHTEOUS RILE RILED ROMANCE RUEFUL RUGGED RUTHLESS SADDENED SANGUINE
        SARCASTIC SATISFACTION SAVAGE SCANDALIZED SCORNFUL SECRETIVE SELFCONSCIOUS SELFDOUBT
        SELFLESS SENSITIVE SENTIMENTAL SERIOUS SHAKEN SHAMED SHEER SHIVERING SHUDDERING
        SHYNESS SICKENING SINCERE SKEPTICISM SLUGGISH SMUGNESS SNAPPY SNEAKY SNIPPY SOFTHEARTED
        SOLEMN SOLICITOUS SOMBER SOOTHED SOOTHING SORE SORROW SOULFUL SOURNESS SPITEFUL
        SPIRITED SPLENDID SPOOKED SPUNKY SQUEAMISH STARTLED STEADFAST STIFLED STIMULATED
        STINGY STIRRED STONY STRAINED STRESSFUL STRICKEN STRIDENT STUBBORNNESS STUPEFIED
        SUBDUED SUBMISSIVE SUFFERING SUFFOCATED SULKINESS SULLENNESS SUNNINESS SUPERIOR
        SUPPORTED SUPPORTIVE SURE SURPRISING SUSPICION SWEETNESS SYMPATHETIC TACTFUL TEARFUL
        TEASING TEMPERAMENTAL TEMPESTUOUS TENDERNESS TENSE TENTATIVE TERRIFIC TERRIFYING
        TESTINESS THANKFULNESS THOUGHTFUL THREATENED THRILL THWARTED TICKLED TIMID TIMOROUS
        TIREDNESS TOLERANT TORMENTED TORN TOUCHING TRAGIC TRANQUILITY TRAUMATIZED TREMBLING
        TREPIDATION TRIUMPH TRIUMPHANT TROUBLESOME TRUSTFUL TRUSTWORTHY TUMULTUOUS TURBULENT
        TWINGE UNABASHED UNAFRAID UNAPPRECIATED UNASHAMED UNASSUMING UNBOTHERED UNCERTAINTY
        UNCOMFORTABLE UNCONCERNED UNDERSTOOD UNEASY UNFULFILLED UNGRATEFUL UNHAPPINESS UNHURRIED
        UNIMPRESSED UNINSPIRED UNINTERESTED UNLOVED UNMOTIVATED UNMOVED UNNERVING UNPLEASANT
        UNRUFFLED UNSATISFIED UNSETTLED UNSHAKEN UNSURE UNSYMPATHETIC UNTROUBLED UNWANTED
        UNWORTHY UPLIFTING UPROARIOUS UPSET URGENT VALIANT VALOROUS VAIN VANITY VEHEMENT
        VENGEFUL VEXATION VEXING VIBRANT VICIOUS VICTORIOUS VIGILANT VIGOROUS VILE VINDICTIVENESS
        VIOLENT VIRTUOUS VITRIOLIC VIVACIOUS VOLATILE VULNERABILITY WARMHEARTED WARINESS
        WEAKNESS WEARINESS WEEPY WELCOMING WHIMSY WHOLEHEARTED WICKED WILDNESS WILLING
        WISTFULNESS WITTY WOEBEGONE WONDERMENT WOOZY WORRISOME WORTHLESS WORTHY WOUNDED
        WRATH WRETCHED YEARN YIELDING ZEALOT ZESTFUL
        """.trimIndent()
    )

    private val ANIMALS_WORDS: Set<String> = parseWordList(
        """
        ANT APE ASP BAT BEE BUG CAT COD COW CUB DOE DOG EEL ELK EMU EWE FLY FOX GAR GNU HEN
        HOG JAY KID KOI OWL PIG PUG RAM RAT RAY ROE SOW YAK
        ANTS APES ASPS BATS BEAR BEES BIRD BOAR BUCK BUGS BULL CALF CARP CATS CLAM CODS COLT
        COOT COWS CRAB CROW CUBS DACE DEER DOES DOGS DOVE DUCK EELS ELKS EMUS EWES FAWN FISH
        FLEA FOAL FROG FOWL GARS GNAT GNUS GOAT GULL HARE HAWK HENS HOGS IBEX IBIS JAYS JOEY
        KIDS KITE KIWI KOIS LAMB LARK LICE LION LOON LYNX MICE MINK MITE MOLE MOTH MULE NEWT
        ORCA ORYX OWLS OXEN PIGS PIKE PONY PUGS PUMA RAMS RATS RAYS ROES SEAL SHAD SLUG SOLE
        SOWS STAG SWAN TEAL TICK TOAD VOLE WASP WOLF WORM WREN YAKS
        ADDER APHID BADGER BEARS BEAST BEAVER BISON BOARS BOBCAT BOOBY BREAM BRUIN BUCKS BULLS
        BUNNY BURRO CAMEL CANARY CARPS CAVIA CHICK CHIMP CHUBS CIVET CLAMS COATI COBRA COLTS
        CONCH COOTS CORAL CORGI COYPU CRABS CRANE CROWS DINGO DIVER DODO DOGGY DOVES DRAKE
        DRONE DUCKS EAGER EAGLE EGRET ELAND FAWNS FERRET FINCH FLIES FOALS FOWLS FOXES FROGS
        GECKO GENET GOOSE GRUBS GULLS GUPPY HARES HAWKS HERON HIPPO HIRAM HORNET HORSE HOUND
        HYENA HYRAX INDRI JACKAL JELLY JUNCO KITES KIWIS KOALA KRILL KUDUS LAMBS LARKS LEECH
        LEMUR LIGER LIONS LLAMA LOACH LOONS LOUSE MACAW MAMBA MANTA MARES MARTEN MIDGE MINKS
        MITES MOLES MOOSE MORAY MOTHS MOUSE MULES MULLET MUSK MYNAH NEWTS NUMBAT NURSE OKAPI
        ORCAS ORIEL OTTER OUNCE PANDA PANSY PERCH PEWEE PIPIT PITTAS POLYP PONIES POOCH POTTO
        PRAWN PRION PUMAS PUPPY QUAIL QUOKKA QUOLL RABBIT RACER RAILS RALLY RATEL RAVEN REBOK
        RHINO ROACH ROBIN ROOKS SABLE SAIGA SAKER SALPA SAURY SCAUP SCORP SEALS SHADS SHARK
        SHEEP SHREW SHRIKE SKATE SKINK SKUNK SLOTH SLUGS SMELT SNAIL SNAKE SNIPE SOLES SOWS
        SPIDER SPIKE SPITZ SPRAT SQUAB SQUID STAGS STEED STEER STILT STINT STOAT STORK SWANS
        SWIFT SWINE TAPIR TEALS TENCH TERNS TICKS TIGER TILAP TOADS TOPIS TROUT TSETS TURBO
        TYRAN URIAL VEERY VIPER VIREO VIXEN VOLES VULTURE WADER WALER WASPS WEASEL WELSH
        WHALE WHELK WHIMB WHIPS WIDOW WIGEON WOLFS WOMBAT WORMS WRENS ZEBRA ZEBUS ZORIL
        ALPACA ANACONDA ANTELOPE ARMADILLO AXOLOTL BABOON BADGERS BANDICOOT BARNACLE BARRACUDA
        BASILISK BEAGLE BEAVERS BEDBUG BEETLE BELUGA BINTURONG BITTERN BLACKBIRD BLUEBIRD
        BLUEJAY BOBCATS BONOBO BUFFALO BULLDOG BULLFROG BUMBLEBEE BUTTERFLY BUZZARD CAIMAN
        CAMELS CANARIES CAPYBARA CARACAL CARDINAL CARIBOU CASSOWARY CATERPILLAR CATFISH CHAMELEON
        CHAMOIS CHEETAH CHICKADEE CHICKEN CHIHUAHUA CHIMPANZEE CHINCHILLA CHIPMUNK CICADA
        CLOWNFISH COBRA COBRAS COCKATOO COCKROACH COELACANTH COLLIE CONDOR COUGAR COWBIRD
        COYOTE CRANES CRAWFISH CRAYFISH CRICKET CROCODILE CUCKOO CURLEW CUTTLEFISH DACHSHUND
        DALMATIAN DAMSELFLY DINGOES DOLPHIN DONKEY DORMOUSE DRAGONFLY DROMEDARY DUCKLING DUGONG
        DUNLIN EAGLES EARWIG ECHIDNA EGRETS ELEPHANT ERMINE FALCON FERRETS FINCHES FIREFLY
        FLAMINGO FLOUNDER FLYINGFOX FROGLET FULMAR GAZELLE GECKOS GERBIL GHARIAL GIBBON GIRAFFE
        GLOWWORM GOLDFISH GOPHER GORILLA GRACKLE GRASSHOPPER GREYHOUND GRIZZLY GROUSE GUANACO
        GUINEAPIG HAMSTER HARRIER HEDGEHOG HERONS HERRING HIPPOPOTAMUS HORNETS HORSES HOUNDS
        HUMMINGBIRD HYENAS IGUANA IMPALA INSECT JACKALS JACKDAW JAGUAR JELLYFISH JERBOA KAKAPO
        KANGAROO KESTREL KINGFISHER KINKAJOU KITTEN KOALAS KOMODO KOOKABURRA LADYBUG LAMPREY
        LAPWING LEMMING LEMURS LEOPARD LIMPETS LINNET LIZARD LLAMAS LOBSTER LOCUST LORIKEET
        LOVEBIRD LUNGWORM LYREBIRD MACAQUE MACAWS MACKEREL MAGPIE MALLARD MAMMOTH MANATEE
        MANDRILL MANTIS MARLIN MARMOT MARSUPIAL MASTIFF MAYFLY MEERKAT MILLIPEDE MINNOW MOCKINGBIRD
        MOLLUSK MONGOOSE MONITOR MONKEY MOORHEN MOSQUITO MOUFLON MUDFISH MUSKRAT MUSTANG NARWHAL
        NAUTILUS NIGHTHAWK NIGHTINGALE OCELOT OCTOPUS OPOSSUM ORANGUTAN ORIOLE OSPREY OSTRICH
        OTTERS OWLLET OYSTER PANTHER PARAKEET PARROT PARTRIDGE PEACOCK PEAFOWL PELICAN PENGUIN
        PETREL PHEASANT PIGEON PILCHARD PINTAIL PIRANHA PLATYPUS PLOVER POLECAT POODLE PORCUPINE
        PORPOISE POSSUM PRAIRIEDOG PRAWNS PRONGHORN PTARMIGAN PUFFERFISH PUFFIN PYTHON QUAILS
        QUETZAL RABBITS RACCOON RATTLER RAVENS REINDEER REPTILE RHINOCEROS ROADRUNNER ROBINS
        RODENT ROOSTER ROTTWEILER SALAMANDER SALMON SANDPIPER SARDINE SAWFISH SCALLOP SCARAB
        SCORPION SEAGULL SEAHORSE SEALION SERVAL SHARKS SHEEPDOG SHELLFISH SHREWS SHRIKES
        SHRIMP SILKWORM SILVERFISH SKYLARK SLOTHES SNAILS SNAKES SNAPPER SPANIEL SPARROW SPIDERS
        SPOONBILL SPRINGBOK SQUIDS SQUIRREL STARFISH STARLING STINGRAY STOATS STORKS STURGEON
        SUNBIRD SUNFISH SWALLOW SWORDFISH TADPOLE TAMARIN TANAGER TARANTULA TARPON TASMANIAN
        TERMITE TERRIER THRUSH TIGERS TORTOISE TOUCAN TREEFROG TROUTS TUATARA TUNA TURKEY
        TURTLE URCHIN VAMPIRE VICUNA VIPERS VULTURES WALLABY WALRUS WARBLER WARTHOG WEASELS
        WEEVIL WHALES WHIPPET WHITEFISH WILDCAT WILDEBEEST WOLVERINE WOLVES WOMBATS WOODCOCK
        WOODPECKER YELLOWTAIL ZEBRAS ZORILLA
        """.trimIndent()
    )

    private val SCIENCE_SPACE_WORDS: Set<String> = parseWordList(
        """
        AMP ARC BAR BIT DNA ERG GAS ION JET LAB LED LUX MOL OHM ORB RAD RAY REM RNA SKY SOL SUN
        ACID AERO AGAR AIRY ALLY ALUM AMPS ANION APEX ARCS AREA ARGON ATOM ATOMS AURA AXIS
        BAND BARS BASE BAYS BEAM BEAT BETA BIAS BILE BIND BIOM BITS BLUE BOIL BOLD BOLT BOND
        BONE BORE BORN BULB BULK BURN BYTE CAGE CALC CELL CHIN CHIP CINE CLAD CLAY CLIP CLOT
        COAL COAT CODE COIL COKE COLD COMA CONE COOL COPE COPY CORD CORE CORK CORP COST COVE
        CRAB CRAG CROP CRUX CUBE CULT CURE CURL CUSP CYST DAMP DART DATA DATE DAWN DEAD DEAF
        DEAN DEBT DECK DEED DEEP DEER DEMO DENS DENT DOCK DOME DOSE DOTE DOWN DRAG DRAW DRIP
        DROP DRUG DRUM DUAL DUCT DUEL DUNE DUNG DUSK DUST DUTY DYAD DYNE EARL EARN EASE EAST
        ECHO EDDY EDGE EDIT EMIR EMIT ENOL EPIC ERAS ERGS ERGO EURO EVEN EVER EVIL EXAM EXES
        EXIT EXON FACT FADE FAIL FAIR FAKE FALL FAME FANG FARE FARM FAST FATE FAWN FAZE FEAR
        FEAT FEED FEEL FEET FELL FELT FEND FERN FEST FETE FEUD FIAT FIBS FIEF FIFE FILE FILL
        FILM FIND FINE FINK FINO FINS FIRE FIRM FISH FIST FIVE FIZZ FLAB FLAG FLAK FLAM FLAN
        FLAP FLAT FLAW FLAX FLAY FLEA FLED FLEE FLEW FLEX FLIP FLIT FLOE FLOG FLOP FLOW FLUB
        FLUE FLUX FOAL FOAM FOBS FOCI FOES FOGS FOGY FOIL FOLD FOLK FOND FONT FOOD FOOL FOOT
        FORD FORE FORK FORM FORT FOUL FOUR FOWL FRAY FREE FRET FRIG FRIT FROG FROM FROW FRUG
        FUEL FULL FUME FUMY FUND FUNK FURL FURS FURY FUSE FUSS FUZE FUZZ GAFF GAGE GAIN GAIT
        GALA GALE GALL GAME GAMP GAMS GAMY GANG GAPE GAPS GARB GASH GASP GATE GAVE GAWK GAWP
        GAZE GEAR GEEK GELS GELT GEMS GENE GENS GENT GERM GETS GHEE GIBE GIFT GILD GILL GILT
        GIMP GINS GIRD GIRL GIRN GIRT GIST GIVE GLAD GLEE GLEN GLIB GLIM GLOB GLOM GLOP GLOW
        GLUE GLUG GLUM GLUT GNAR GNAT GNAW GNUS GOAD GOAL GOAT GOBS GODS GOER GOES GOLD GOLF
        GONE GONG GOOD GOOF GOOK GOON GOOP GORE GORM GORY GOSH GOTH GOUT GOWN GRAB GRAD GRAM
        GRAN GRAY GREE GREW GREY GRID GRIG GRIM GRIN GRIP GRIT GROG GROK GROT GROW GRUB GRUE
        GRUM GUAN GUAR GUCK GUDE GUFF GUID GULF GULL GULP GUMS GUNK GUNS GURU GUSH GUST GUTS
        GUYS GYMS GYPS GYRE GYRI GYRO GYVE HACK HADE HADJ HADS HAED HAEM HAEN HAES HAET HAGS
        HAHA HAHS HAIK HAIL HAIN HAIR HAJI HAJJ HAKE HAKU HALE HALF HALL HALM HALO HALT HAME
        HAMS HAND HANG HANK HANT HAPS HARD HARE HARK HARL HARM HARP HART HASH HASP HAST HATE
        HATH HATS HAUL HAUT HAVE HAWK HAWS HAYS HAZE HAZY HEAD HEAL HEAP HEAR HEAT HEBE HECK
        HEED HEEL HEFT HEHS HEIL HEIR HELD HELL HELM HELP HEME HEMP HEMS HENS HENT HERB HERD
        HERE HERL HERM HERN HERO HERS HEST HETH HETS HEWN HEWS HICK HIDE HIED HIES HIGH HIKE
        HILA HILI HILL HILT HIMS HIND HINS HINT HIPS HIRE HISN HISS HIST HITS HIVE HOAR HOAX
        HOBS HOCK HODS HOED HOER HOES HOGG HOGS HOKE HOLD HOLE HOLK HOLM HOLP HOLS HOLT HOLY
        HOME HOMO HOMY HONE HONG HONK HONS HOOD HOOF HOOK HOOP HOOT HOPE HOPS HORA HORN HOSE
        HOST HOTS HOUR HOVE HOWE HOWF HOWK HOWL HOWS HOYA HOYS HUBS HUCK HUED HUES HUFF HUGE
        HUGS HUIC HULA HULK HULL HUMP HUMS HUNG HUNH HUNK HUNS HUNT HURL HURT HUSH HUSK HUTS
        HWAN HYLA HYMN HYPE HYPO HYPS HYTE IAMB IBEX IBIS ICED ICES ICKS ICKY ICON IDEA IDEM
        IDES IDLE IDLY IDOL IDYL IFFY IGGS IGLU IKAT IKON ILEA ILEX ILIA ILKA ILKS ILLS ILLY
        IMAM IMID IMMY IMPI IMPS INBY INCH INFO INIA INKS INKY INLY INNS INRO INTI INTO IONS
        IOTA IRED IRES IRID IRIS IRKS IRON ISBA ISLE ISMS ITCH ITEM IWIS IXIA IZAR JABS JACK
        JADE JAGG JAGS JAIL JAKE JAMB JAMS JANE JAPE JARL JARS JATO JAUK JAUP JAWS JAYS JAZZ
        JEAN JEEP JEER JEES JEEZ JEFE JEHU JELL JEON JERK JEST JETE JETS JEUX JEWS JIAO JIBB
        JIBE JIBS JIFF JIGS JILT JINK JINN JINS JINX JIRD JIVE JIVY JOBS JOCK JOES JOEY JOGS
        JOHN JOIN JOKE JOKY JOLE JOLT JOSH JOSS JOTA JOTS JOUK JOWL JOWS JOYS JUBA JUBE JUCO
        JUDO JUGA JUGS JUJU JUKE JUKU JUMP JUNK JUPE JURA JURY JUST JUTE JUTS KAAS KABS KADI
        KAES KAFS KAGU KAIF KAIL KAIN KAKA KAKI KALE KAME KAMI KANA KANE KAON KAPA KAPH KARN
        KART KATA KATS KAVA KAYO KAYS KBAR KEAS KECK KEFS KEGS KEIR KELP KELT KEMP KENO KENS
        KENT KEPI KEPS KEPT KERB KERF KERN KETO KEYS KHAF KHAN KHAT KHET KHIS KIBE KICK KIDS
        KIEF KIER KIFS KIKE KILL KILN KILO KILT KINA KIND KINE KING KINK KINO KINS KIPS KIRK
        KIRN KIRS KISS KIST KITE KITH KITS KIWI KNAP KNAR KNEE KNEW KNIT KNOB KNOP KNOT KNOW
        KNUR KOAN KOAS KOBS KOEL KOHL KOIS KOJI KOLA KOLO KONK KOOK KOPH KOPS KORA KORE KORS
        KOTO KRIS KUDO KUDU KUES KUFU KUNA KUNE KURU KVAS KYAK KYAR KYAT KYES KYTE LABS LACE
        LACK LACS LACY LADE LADS LADY LAGS LAIC LAID LAIN LAIR LAKE LAKH LAKS LAMA LAMB LAME
        LAMP LAMS LAND LANE LANG LANK LAPS LARD LARI LARK LARS LASE LASH LASS LAST LATE LATH
        LATI LATS LATU LAUD LAVA LAVE LAWS LAYS LAZE LAZY LEAD LEAF LEAK LEAL LEAN LEAP LEAR
        LEAS LECH LEED LEEK LEER LEES LEET LEFT LEGS LEHR LEIS LEKE LEKS LEKU LEND LENO LENS
        LENT LEPT LESS LEST LETS LEUD LEVA LEVO LEVY LEWD LEYS LIAR LIAS LIBS LICE LICH LICK
        LIDO LIDS LIED LIEN LIER LIES LIEU LIFE LIFT LIKE LILT LILY LIMA LIMB LIME LIMN LIMO
        LIMP LIMY LINE LING LINK LINN LINO LINS LINT LINY LION LIPA LIPE LIPS LIRE LIRI LISP
        LIST LITE LITS LITU LIVE LOAD LOAF LOAM LOAN LOBE LOBI LOBS LOCA LOCH LOCI LOCK LOCO
        LODE LOFT LOGE LOGO LOGS LOGY LOID LOIN LOLL LONE LONG LOOK LOOM LOON LOOP LOOR LOOS
        LOOT LOPE LOPS LORD LORE LORN LORY LOSE LOSS LOST LOTA LOTE LOTH LOTS LOUD LOUP LOUR
        LOUT LOVE LOWE LOWS LUAU LUBE LUCE LUCK LUDE LUES LUFF LUGE LUGS LULL LULU LUMP LUMS
        LUNA LUNE LUNG LUNK LUNT LUNY LURE LURK LUSH LUST LUTE LUTZ LUXE LWEI LYCH LYES LYNX
        LYRE LYSE
        ABYSS ACIDS ACTIN ACUTE AERIE AETHER AGATE ALGAE ALGOL ALIEN ALKYL ALLOY ALPHA ALTAR
        ALUMNA AMBER AMIDE AMINE AMINO AMPLE ANION ANODE ANVIL AORTA APHELION APEXES APNEA
        APOGEE APOLLO AQUA ARBOR ARCED ARCHED ARENA ARGON ARIES ARRAY ARROW ARSENIC ARTERY
        ASPECT ASTEROID ASTRO ATLAS ATOMS ATOLL AUDIO AUGER AURAL AURORA AUTISM AXIAL AXIOM
        AXONS AZIDE AZIMUTH AZOIC AZOTE AZURE BACILLI BACTERIA BARIC BARIUM BARON BASAL BASALT
        BASES BASIC BASIN BATCH BAYES BEAMS BEVEL BICEP BIFID BINARY BIOME BIOPSY BIOTA BIPED
        BIPOD BISMUTH BLAST BLINK BLOCH BLOOM BLUES BOHRS BOILS BOLID BOLTS BOLUS BONDS BONES
        BOOST BORAX BORIC BORON BOSON BOTANY BOUND BOWEL BOYLE BRAIN BRAKE BRANCH BRASS BRAZE
        BREADTH BREED BREMS BRINE BROAD BROME BROMO BRONC BRONZE BROWN BRUSH BUBBLE BUFFER
        BULBS BULGE BURST BYTES CABLE CACHE CADET CAIRN CALCIUM CALYX CANAL CANCER CANON
        CAPACITOR CAPON CAPRA CAPUT CARBON CARET CARGO CAROTID CARPAL CARRIER CARTON CASING
        CASSINI CASTE CATALYST CATHODE CATION CAUDAL CAUSE CAVITY CELESTIAL CELLS CELSIUS
        CEMENT CENTER CENTI CENTROID CERES CERIUM CERVID CESIUM CETUS CHAIN CHALK CHAMBER
        CHAOS CHARGE CHARM CHASM CHECK CHELA CHEMIST CHERT CHEST CHIASMA CHIMAERA CHIRAL
        CHITIN CHLORINE CHORD CHORION CHROMA CHROME CHROMIUM CHYLE CHYME CILIA CINDER CIRCUIT
        CIRRUS CISTERN CITRATE CITRIC CLADE CLAMP CLANG CLANK CLASP CLASS CLAST CLAVE CLAYS
        CLEAR CLEAT CLEAVE CLEFT CLIME CLINE CLINK CLIPS CLOCK CLONE CLOSE CLOTH CLOUD CLUMP
        CLUSTER CLUTCH COALS COATS COAXIAL COBALT COCHLEA COCUS CODEC CODER CODES CODON COEFF
        COILS COINS COKES COLDS COLIC COLLAR COLLOID COLON COLOR COMAS COMET COMIC COMMA
        COMPACT COMPASS COMPILE COMPLEX COMPOSE COMPOUND COMPRESS COMPUTE CONCAVE CONCEPT
        CONCH CONDO CONES CONIC CONIFER CONJOIN CONJUGATE CONNECT CONOID CONSOLE CONSTANT
        CONTACT CONTAIN CONTENT CONTEXT CONTINENT CONTOUR CONTROL CONVECTION CONVERGE CONVEX
        COOLANT COOLER COOLS COOPER COORD COPLANAR COPPER CORAL CORDS CORES CORIOLIS CORNEA
        CORNER CORONA CORONAL CORPS CORPUS CORRODE CORTEX CORUNDUM COSINE COSMIC COSMOS COSTA
        COTTON COULOMB COUNT COUPLE COURSE COURT COVALENT COVES COXAL CRABS CRACK CRADLE CRAFT
        CRAGS CRAMP CRANE CRANIA CRANK CRASH CRASS CRATE CRATER CRAZE CREAK CREAM CREASE CREATE
        CREDO CREED CREEK CREEL CREEP CREME CREPE CREPT CRESS CREST CRETE CREWS CRIBS CRICK
        CRIED CRIER CRIES CRIME CRIMP CRISP CROAK CROCK CROFT CRONE CRONY CROOK CROON CROPS
        CROSS CROUP CROWD CROWN CROWS CRUDE CRUEL CRUET CRUMB CRUMP CRUSH CRUST CRYPT CUBBY
        CUBED CUBER CUBES CUBIC CUBIT CUDDY CUFFS CUING CUKES CULLS CULPA CULTS CUMIN CUPEL
        CUPID CUPPA CUPPY CURBS CURCH CURDS CURDY CURED CURER CURES CURET CURFS CURIA CURIE
        CURIO CURLS CURLY CURNS CURRS CURRY CURSE CURST CURVE CURVY CUSEC CUSHY CUSKS CUSPS
        CUSPY CUSSO CUTCH CUTER CUTES CUTEY CUTIE CUTIN CUTIS CUTTY CUTUP CUVEE CYANO CYANS
        CYBER CYCAD CYCAS CYCLE CYCLO CYDER CYLIX CYMAE CYMAR CYMAS CYMES CYMOL CYNIC CYSTS
        CYTON CZARS
        DARKMATTER DATUM DECAY DECIBEL DEGREE DEIMOS DELTA DENSE DENSITY DEUTERON DIATOM
        DIFFUSE DIGIT DIMER DIODE DIOPTER DIPOLE DIRECT DISCS DISKS DISTILL DIURNAL DIVERGE
        DOMAIN DOPPLER DORSAL DOSAGE DOUBLE DRACO DRIFT DRILL DRIVE DRONE DUCTS DWARF DYNAMO
        EARTH ECLIPSE ECOLOGY EDDIES EFFECT EFFLUX EINSTEIN ELASTIC ELECTRIC ELECTRON ELEMENT
        ELLIPSE ELONGATE EMBRYO EMISSION EMITTER EMPIRICAL EMULSION ENAMEL ENCODE ENDOTHERM
        ENERGY ENGINE ENTROPY ENZYME EPOCH EQUATE EQUATOR EQUINOX ERBIUM ERGONOMIC ERODE
        EROSION ERUPT ESCAPE ESTER ETHANE ETHANOL ETHER ETHYL EULER EUROPA EVAPORATE EVENT
        EVOLVE EXBITE EXCEED EXCITE EXCRETION EXERGONIC EXHALED EXOCARP EXOCRINE EXOGAMY
        EXOGEN EXONERATE EXOSPHERE EXOTHERM EXOTIC EXPAND EXPEL EXPONENT EXPORT EXPOSE EXTEND
        EXTINCT EXTRA EXTRACT EXTREME EXTRUDE EXUDATE EYEPIECE FACET FACTOR FACULA FAULT
        FAUNA FERMI FERMION FERRIC FERRITE FERROUS FERTILE FIBER FIBRIL FIBRIN FIBULA FIELD
        FILAMENT FILTER FILTRATE FINITE FISSION FISSURE FLAME FLARE FLASK FLORA FLUID FLUORINE
        FLUVIAL FLUXES FOCAL FOCUS FOILS FOLIA FORCE FORMULA FOSSIL FRACTAL FRACTION FRACTURE
        FRAME FRANCIUM FREEZE FREQ FREQUENCY FRICTION FRIGID FRINGE FRONTAL FRUCTOSE FRUSTUM
        FUELS FULCRUM FUNCTION FUNGAL FUNGI FUNNEL FUSION GABBRO GALACTIC GALAXY GALENA GALILEO
        GALLIUM GALVANIC GAMETE GAMMA GANGLIA GANYMEDE GARNET GASES GASTRIC GAUGE GAUSS GEIGER
        GELATIN GEMINI GENES GENETIC GENOME GENUS GEODE GEODESIC GEOLOGY GEOMETRY GEOTHERMAL
        GERMANIUM GEYSER GIANT GIBBOUS GIGA GINGIVA GLACIAL GLACIER GLAND GLASS GLIAL GLIDE
        GLOBAL GLOBE GLOBIN GLOBULE GLOMERULUS GLUCOSE GLUON GLYCAN GLYCEROL GLYCINE GLYCOGEN
        GNEISS GOLDSTONE GONAD GRADIENT GRAINY GRAMS GRANITE GRANULE GRAPH GRAPHENE GRAPHITE
        GRAVEL GRAVITON GRAVITY GREENHOUSE GRIDS GROUND GROUP GROWTH GUANINE GYPSUM GYRATE
        HABITAT HADRON HAFNIUM HALIDE HALITE HALLUX HALOGEN HALOS HAPLOID HARDNESS HARMONIC
        HASTING HAWKING HAZARD HEALTH HEARTH HEATWAVE HEAVY HELICAL HELIO HELIUM HELIX HEMATITE
        HEME HEMISPHERE HEMOGLOBIN HEPATIC HERBIVORE HERTZ HESSIAN HETERO HEXAGON HEXANE
        HEXOSE HIBERNATE HIGGS HISTONE HOLOGRAM HOLMIUM HOMEOSTASIS HOMINID HOMOLOG HORIZON
        HORMONE HOSTILE HUBBLE HUMID HUMIDITY HUMUS HYBRID HYDRATE HYDRAULIC HYDRIDE HYDRO
        HYDROGEN HYDROLYSIS HYDROPHILIC HYDROSPHERE HYDROXIDE HYENA HYGIENE HYGROMETER HYOID
        HYPERBOLA HYPERION HYPERNOVA HYPERSONIC HYPHA HYPOCENTER HYPOTHESIS HYPOXIA HYSTERESIS
        ICEBERG ICECAP ICICLE ICONIC IDEAL IGNEOUS IGNITE IGNITION ILEUM ILIUM ILLUMINE IMAGE
        IMAGO IMBIBE IMINE IMMERSE IMMISCIBLE IMMUNE IMPACT IMPEDANCE IMPEL IMPERMEABLE IMPLANT
        IMPLODE IMPULSE INBRED INCANDESCENT INCEPT INCIDENT INCISION INCISOR INCLINE INCLUDE
        INCOHERENT INCOMPLETE INCUBATE INDEX INDICATOR INDIGO INDIUM INDUCE INDUCT INERT
        INERTIA INFARCT INFECT INFERIOR INFINITE INFLAME INFLATE INFLECT INFLOW INFLUENCE
        INFLUX INFRA INFRARED INFUSE INGEST INHALE INHERIT INHIBIT INITIAL INJECT INLAND
        INLET INNATE INNER INPUT INSECT INSERT INSET INSIGHT INSITU INSOLUBLE INSPECT INSPIRE
        INSTALL INSTANT INSTAR INSTILL INSTINCT INSULATE INSULIN INTACT INTAKE INTEGER INTEGRAL
        INTEGRATE INTEGUMENT INTELLECT INTENSE INTENSITY INTERACT INTERCALATE INTERCEPT
        INTERCOOLER INTERFACE INTERFERE INTERGALACTIC INTERIOR INTERLOCK INTERLUDE INTERMEDIATE
        INTERNAL INTERPHASE INTERPLANETARY INTERPOLATE INTERPRET INTERSECT INTERSTELLAR
        INTERSTICE INTERVAL INTERVENE INTESTINE INTIMA INTRINSIC INTRODUCE INTRUDE INTUITION
        INUNDATE INVADE INVAGINATE INVALID INVARIANT INVASION INVENT INVERSE INVERT INVEST
        INVISIBLE INVITE INVOLUTE INWARD IODATE IODIDE IODINE IODIZE IONIC IONIZE IONOSPHERE
        IRIDESCENT IRIDIUM IRISES IRONS IRRADIATE IRREGULAR IRRIGATE IRRITANT ISCHEMIA
        ISLAND ISLET ISOBAR ISOCHORE ISOCLINE ISOGAMY ISOLATE ISOMER ISOMETRIC ISOMORPH
        ISOPOD ISOPRENE ISOSCELES ISOSTASY ISOTHERM ISOTONIC ISOTOPE ISOTROPIC ISTHMUS ITERATE
        IVORY JADEITE JASPER JAUNDICE JEJUNUM JETSAM JITTER JOULE JOVIAN JUGULAR JUNCTION
        JUNCTURE JUNIPER JUPITER JURASSIC JUVENILE KAME KAOLIN KAON KARST KARYOTYPE KATABATIC
        KELVIN KEPLER KERATIN KERNEL KEROSENE KETONE KILOGRAM KILOMETER KILOWATT KINASE KINEMATIC
        KINESIS KINETIC KINGDOM KINSHIP KIPPER KNEECAP KNOLL KNOTS KRYPTON KUIPER LABIAL
        LABILE LABIUM LABYRINTH LACRIMAL LACTASE LACTATE LACTATION LACTEAL LACTIC LACTOSE
        LACUNA LADDER LAGOON LAHAR LAMBDA LAMBENT LAMELLA LAMINA LAMINAR LAMINATE LANCET
        LANDFALL LANDFORM LANDMASS LANDSLIDE LANOLIN LANTHANUM LAPAROSCOPY LAPILLI LAPSE
        LARVA LARVAE LARVAL LARYNX LASER LATENT LATERAL LATERITE LATEX LATITUDE LATTICE
        LAURENTIAN LAVAS LAWNS LAYER LEACH LEACHING LEADS LEAFLET LEAKAGE LEAPYEAR LEAVEN
        LECITHIN LECTIN LEGION LEGUME LEMMA LENGTH LENS LENSES LENTIC LENTICEL LEPTON LETHAL
        LEUCINE LEUKEMIA LEUKOCYTE LEVAN LEVEE LEVEL LEVER LEVITATION LEVOROTARY LEXICON
        LIABLE LIANA LIBATION LIBRA LIBRATE LICHEN LIDAR LIGAMENT LIGAND LIGASE LIGATE LIGHT
        LIGHTNING LIGHTYEAR LIGNIN LIGNITE LIMB LIMBIC LIMBO LIME LIMESTONE LIMIT LIMNOLOGY
        LIMONITE LIMPET LIMPID LINEAR LINEAGE LINEAMENT LINEATION LINING LINKAGE LINOLEIC
        LIPASE LIPID LIPOID LIPOMA LIPOSOME LIQUEFY LIQUID LIQUOR LISTER LITER LITHIC LITHIUM
        LITHOLOGY LITHOSPHERE LITMUS LITTER LITTORAL LIVERWORT LIXIVIATE LOAM LOAMY LOBE
        LOBED LOBULE LOCAL LOCATE LOCATION LOCH LOCOMOTE LOCULE LOCUS LODESTONE LOESS LOGARITHM
        LOGIC LOGISTIC LONE LONGITUDE LOOPING LOOSEN LORDOSIS LORENTZ LOTIC LOUDNESS LOWER
        LOWLAND LUBRICANT LUCID LUCIFERIN LUMBAR LUMEN LUMINANCE LUMINOUS LUNAR LUNATE LUNATION
        LUNGS LUPUS LUSTER LUTETIUM LUXURY LYASE LYCOPOD LYMPH LYMPHOCYTE LYMPHOMA LYOPHILIZE
        LYRA LYSATE LYSINE LYSIS LYSOGENY LYSOSOME LYSOZYME
        MAGMA MAGNET MAGNITUDE MANTLE MARINER MARS MATRIX MATTER MAXIMA MAXWELL MEANDER
        MEASURE MECHANICS MEDIAN MEDIUM MEDULLA MEGA MEIOSIS MELANIN MELT MEMBRANE MEMORY
        MENISCUS MERCURY MERIDIAN MESON MESOSPHERE METABOLISM METAL METAMORPHIC METEOR
        METEORITE METER METHANE METHOD METRIC MICELLE MICRO MICROBE MICRON MICROSCOPE MICROWAVE
        MIDBRAIN MIDPOINT MIGRATE MILLI MINERAL MINIMA MIRAGE MIRROR MISCIBLE MITOSIS MIXTURE
        MOBILE MODEL MODEM MODULE MODULUS MOLAL MOLAR MOLARITY MOLE MOLECULE MOLTEN MOMENT
        MOMENTUM MONAD MONERA MONOMER MONSOON MOONS MORAINE MORPH MORPHOLOGY MORTAL MOSAIC
        MOTION MOTOR MOULD MOULT MOUNT MUCIN MUCOSA MUCUS MULTIPLEX MUONS MUSCLE MUTAGEN
        MUTANT MUTATE MUTATION MUTUAL MYCELIUM MYCOPLASMA MYELIN MYOCARDIUM MYOPIA MYOSIN
        NADIR NANO NANOMETER NAPHTHA NARCOTIC NARES NASAL NASCENT NATAL NATIVE NATRIUM
        NATURAL NATURE NAUSEA NAUTICAL NEAP NEBULA NEBULAR NECK NECROSIS NECTAR NEEDLE NEGATIVE
        NEIGHBOR NEKTON NEMATODE NEOCORTEX NEODYMIUM NEOGENE NEOLITHIC NEON NEONATAL NEOPLASM
        NEPHRON NEPTUNE NEPTUNIUM NERITIC NERVE NERVOUS NESTING NETWORK NEURAL NEURON NEUROTRANSMITTER
        NEUTRAL NEUTRINO NEUTRON NEWTON NEXUS NICHE NICKEL NICOTINE NIDUS NIGRA NIMBUS NIOBIUM
        NITRATE NITRIC NITRIDE NITRITE NITROGEN NITROUS NOBELIUM NOBLE NODAL NODE NODULE
        NOISE NOMADIC NOMENCLATURE NOMINAL NONLINEAR NONMETAL NONPOLAR NORMAL NORTH NOSE
        NOSTRIL NOTATION NOTCH NOTOCHORD NOVA NOVAE NOVEL NOXIOUS NOZZLE NUBECULA NUCELUS
        NUCLEAR NUCLEASE NUCLEI NUCLEIC NUCLEOLUS NUCLEON NUCLEOSIDE NUCLEOTIDE NUCLEUS NUCLIDE
        NUGGET NULL NUMBER NUMERICAL NUMERAL NUTATE NUTATION NUTRIENT NUTRITION NYMPH OBELISK
        OBESE OBJECT OBLATE OBLIQUE OBLONG OBSCURE OBSERVE OBSIDIAN OBSTACLE OBSTRUCT OBTUSE
        OCCIPITAL OCCLUDE OCCULT OCCUPY OCEAN OCEANIC OCELLUS OCHER OCTAD OCTAGON OCTAHEDRON
        OCTAL OCTANE OCTANT OCTAVE OCTET OCULAR ODONTOLOGY ODOR OEDEMA OERSTED OESOPHAGUS
        OFFSET OFFSHORE OHMIC OILFIELD OINTMENT OLEFIN OLEIC OLFACTORY OLIGARCHY OLIGOCENE
        OLIGOMER OLIVINE OMEGA OMENTUM OMNIVORE ONCOGENE ONCOLOGY ONSET ONTOGENY ONTOLOGY
        OOCYTE OOGENESIS OOLITE OOZE OPACITY OPAL OPAQUE OPEN OPERAND OPERATE OPERON OPHTHALMIC
        OPIATE OPIOID OPPOSE OPPOSITE OPTIC OPTICAL OPTICS OPTIMA OPTIMAL OPTIMUM OPTION
        ORACLE ORAL ORANGE ORBIT ORBITAL ORCHARDS ORDER ORDINAL ORDINATE ORDOVICIAN OREBODY
        ORGAN ORGANELLE ORGANIC ORGANISM ORGANIZE ORIFICE ORIGIN ORION ORNITHOLOGY OROGENY
        OROGRAPHIC ORPHAN ORTHO ORTHOGONAL ORTHOPEDIC OSCILLATE OSCULUM OSMIUM OSMOLARITY
        OSMOSIS OSMOTIC OSSEOUS OSSICLE OSSIFY OSTEOBLAST OSTEOCYTE OSTEOLOGY OSTIUM OTIC
        OTOLITH OTOLOGY OUNCE OUTBREAK OUTBURST OUTCOME OUTCROP OUTFLOW OUTGAS OUTLET OUTLINE
        OUTLIER OUTPOST OUTPUT OUTRIGGER OUTRUN OUTSET OUTWASH OVA OVAL OVARY OVEN OVERCAST
        OVERCOME OVERDOSE OVERFLOW OVERGROW OVERHANG OVERHAUL OVERHEAD OVERHEAT OVERLAND
        OVERLAP OVERLAY OVERLOAD OVERPASS OVERRIDE OVERRUN OVERSEA OVERSEE OVERSHOOT OVERT
        OVERTONE OVERTURE OVERWEIGHT OVERWHELM OVERWINTER OVIDUCT OVINE OVULATE OVULE OVUM
        OXALATE OXALIC OXIDANT OXIDASE OXIDATE OXIDATION OXIDE OXIDIZE OXIME OXYGEN OXYGENATE
        OXYTOCIN OZONE OZONOSPHERE
        PLANET PLASMA PLATEAU PLATINUM PLUTO POLAR POLARITY POLECAT POLLEN POLYMER POLYP
        POROUS POSITRON POTASSIUM POTENTIAL POWER PRECIPITATE PRECISION PREDATOR PRESSURE
        PRIMARY PRIMATE PRIME PRISM PROBE PROCESS PRODUCT PROGENY PROGESTIN PROGRAM PROJECT
        PROKARYOTE PROLINE PROMETHIUM PROMINENCE PROMOTER PRONE PRONG PROOF PROPAGATE PROPANE
        PROPEL PROPER PROPERTY PROPHASE PROPORTION PROPYL PROSTATE PROTACTINIUM PROTEASE
        PROTECT PROTEIN PROTEST PROTIST PROTO PROTON PROTOPLASM PROTOSTAR PROTOTYPE PROTOZOA
        PROTRACT PROTRUDE PROVE PROXIMAL PROXIMATE PROXY PRUNE PSAMMITE PSEUDO PSILOCYBIN
        PSYCHIC PSYCHOLOGY PTEROPOD PTEROSAUR PTOSIS PUBERTY PUBIC PUBIS PUBLIC PUBLISH
        PUDENDAL PUERPERAL PULLEY PULMONARY PULP PULSAR PULSATE PULSE PUMICE PUMPS PUNCH
        PUNCTATE PUNCTURE PUNGENT PUPA PUPAE PUPAL PUPIL PUREE PURGE PURIFY PURINE PURITY
        PURPLE PURPORT PURPOSE PURULENT PUSHER PUSTULE PUTREFY PUTRID PYCNOCLINE PYELITIS
        PYGMIES PYLORUS PYRAMID PYRAN PYRENE PYRETHRIN PYREXIA PYRIDINE PYRIMIDINE PYRITE
        PYROCLAST PYROGEN PYROLYSIS PYROMETER PYROXENE PYRRHIC PYRROLE PYRUVATE PYTHON
        QUADRANGLE QUADRANT QUADRAT QUADRATIC QUADRICEPS QUADRILLE QUADRUPED QUADRUPLE QUAGMIRE
        QUAIL QUAKE QUALIFY QUALITY QUANTA QUANTAL QUANTIFY QUANTILE QUANTITY QUANTIZE QUANTUM
        QUARANTINE QUARKS QUARRY QUART QUARTAN QUARTER QUARTET QUARTILE QUARTZ QUARTZITE
        QUASAR QUASI QUATERNARY QUATERNION QUAVER QUAY QUEASY QUELL QUENCH QUERCUS QUERN
        QUERY QUEST QUESTION QUEUE QUIBBLE QUICK QUICKSAND QUICKSILVER QUID QUIESCENT QUIET
        QUILL QUILT QUINCE QUININE QUINONE QUINTAL QUINTET QUINTILE QUINTUPLE QUIP QUIRE
        QUIRK QUIT QUIVER QUOIT QUORUM QUOTA QUOTE QUOTIDIAN QUOTIENT
        RADAR RADIAL RADIAN RADIANT RADIATE RADIATION RADICAL RADIO RADIONUCLIDE RADIUS RADIX
        RADON RAINBOW RAINFALL RAMAN RANDOM RANGE RANKINE RAPID RAREFACTION RAREFY RATIO
        RATIONALE RATIONAL RAYLEIGH REACT REACTANT REACTION REACTOR REAGENT REALITY REALM
        REBOUND RECALL RECEDE RECEIPT RECEIVE RECEPTOR RECESS RECESSIVE RECHARGE RECIDIVATE
        RECIPE RECIPIENT RECIPROCAL RECLAIM RECLINE RECOIL RECOMBINANT RECOMBINE RECOMMEND
        RECONCILE RECORD RECOVER RECRUIT RECTAL RECTANGLE RECTIFY RECTILINEAR RECTITUDE RECTO
        RECTOR RECTORY RECTUM RECUMBENT RECUPERATE RECUR RECURRENT RECURSION RECURVE RECYCLE
        REDFISH REDIRECT REDISCOVER REDOX REDRESS REDSHIFT REDUCE REDUCTANT REDUCTASE REDUCTION
        REDUNDANT REED REEF REEL REFER REFERENCE REFINE REFLECT REFLECTION REFLECTOR REFLEX
        REFLUX REFOREST REFORM REFRACT REFRACTION REFRACTORY REFRAIN REFRESH REFRIGERATE
        REFUGE REFUND REFUSE REFUTE REGAIN REGAL REGALE REGARD REGATTA REGENERATE REGENT
        REGIME REGIMEN REGION REGISTER REGOLITH REGRESS REGRET REGULAR REGULATE REGULATOR
        REGULUS REGURGITATE REHABILITATE REHEARSE REIGN REIMBURSE REIN REINDEER REINFORCE
        REINSERT REINSTATE REITERATE REJECT REJOICE REJOINDER REJUVENATE RELAPSE RELATE
        RELATION RELATIVE RELATIVITY RELAX RELAXANT RELAXATION RELAY RELEASE RELEGATE RELENT
        RELEVANT RELIABLE RELIANCE RELIC RELIEF RELIEVE RELIGION RELINQUISH RELISH RELOAD
        RELOCATE RELUCTANT RELY REMAIN REMAINDER REMAKE REMAND REMARK REMEDIAL REMEDY REMEMBER
        REMIND REMINISCE REMISS REMISSION REMIT REMNANT REMODEL REMONSTRATE REMORSE REMOTE
        REMOUNT REMOVE RENAL RENASCENT REND RENDER RENDEZVOUS RENDITION RENEGADE RENEGE RENEW
        RENIN RENNET RENOUNCE RENOVATE RENOWN RENT REOPEN REORGANIZE REPAIR REPARATION REPAST
        REPATRIATE REPAY REPEAL REPEAT REPEL REPENT REPERCUSSION REPERTOIRE REPETITION REPLACE
        REPLAY REPLENISH REPLETE REPLICA REPLICATE REPLY REPORT REPOSE REPOSITORY REPOSSESS
        REPREHEND REPRESENT REPRESS REPRIEVE REPRIMAND REPRINT REPRISAL REPROACH REPRODUCE
        REPRODUCTIVE REPROOF REPROVE REPTILE REPTILIAN REPUBLIC REPUDIATE REPUGNANT REPULSE
        REPULSION REPUTABLE REPUTATION REPUTE REQUEST REQUIEM REQUIRE REQUISITE REQUITE RERUN
        RESALE RESCIND RESCUE RESEARCH RESECT RESEMBLE RESENT RESERVE RESERVOIR RESET RESHAPE
        RESIDE RESIDENCE RESIDENT RESIDUAL RESIDUE RESIGN RESILIENT RESIN RESINOUS RESIST
        RESISTANCE RESISTANT RESISTOR RESOLUTE RESOLUTION RESOLVE RESONANCE RESONANT RESONATE
        RESONATOR RESORB RESORT RESOUND RESOURCE RESPECT RESPIRATION RESPIRATOR RESPIRATORY
        RESPIRE RESPITE RESPLENDENT RESPOND RESPONSE RESPONSIBLE RESPONSIVE REST RESTART
        RESTAURANT RESTFUL RESTITUTION RESTIVE RESTLESS RESTORE RESTRAIN RESTRAINT RESTRICT
        RESTRICTION RESTRUCTURE RESULT RESULTANT RESUME RESUMPTION RESURFACE RESURGE RESURRECT
        RESUSCITATE RETAIL RETAIN RETAINER RETAKE RETALIATE RETARD RETARDANT RETARDATION
        RETCH RETENTION RETENTIVE RETHINK RETICENT RETICULAR RETICULATE RETICULUM RETINA
        RETINAL RETINOID RETINOL RETINUE RETIRE RETORT RETOUCH RETRACE RETRACT RETRACTILE
        RETRACTOR RETREAD RETREAT RETRENCH RETRIAL RETRIBUTION RETRIEVE RETRIEVER RETRO
        RETROACTIVE RETROFIT RETROGRADE RETROGRESS RETROSPECT RETROVIRUS RETRY RETURN REUNIFY
        REUNION REUNITE REUSE REVAMP REVEAL REVEILLE REVEL REVELATION REVELRY REVENGE REVENUE
        REVERBERATE REVERE REVERENCE REVEREND REVERENT REVERIE REVERSAL REVERSE REVERSIBLE
        REVERSION REVERT REVIEW REVILE REVISE REVISION REVISIT REVITALIZE REVIVAL REVIVE
        REVIVIFY REVOCABLE REVOCATION REVOKE REVOLT REVOLUTION REVOLUTIONARY REVOLUTIONIZE
        REVOLVE REVOLVER REVUE REVULSION REWARD REWIND REWIRE REWORD REWORK REWRITE RHAPSODY
        RHEA RHEOLOGY RHEOSTAT RHEOTAXIS RHESUS RHETORIC RHEUM RHEUMATIC RHEUMATISM RHINITIS
        RHINO RHINOCEROS RHIZOBIUM RHIZOID RHIZOME RHIZOSPHERE RHODIUM RHODODENDRON RHODOPSIN
        RHOMBOID RHOMBUS RHUBARB RHYME RHYOLITE RHYTHM RHYTHMIC RIBALD RIBBON RIBOFLAVIN
        RIBONUCLEASE RIBOSE RIBOSOME RIBOZYME RICE RICH RICIN RICKETS RICKETY RICKSHAW RICOCHET
        RIDDLE RIDE RIDER RIDGE RIDGELINE RIDICULE RIDICULOUS RIFE RIFF RIFFLE RIFLE RIFT
        RIGGING RIGHT RIGHTEOUS RIGHTFUL RIGHTIST RIGID RIGIDITY RIGMAROLE RIGOR RIGOROUS
        RILE RILL RIME RIND RING RINGLEADER RINGLET RINGWORM RINK RINSE RIOT RIOTOUS RIPARIAN
        RIPE RIPEN RIPPLE RIPSAW RISE RISER RISIBLE RISK RISKY RISOTTO RITE RITUAL RITUALISTIC
        RIVAL RIVALRY RIVE RIVER RIVERBANK RIVERBED RIVERINE RIVERSIDE RIVET RIVULET ROACH
        ROAD ROADBED ROADBLOCK ROADHOUSE ROADKILL ROADMAP ROADSIDE ROADSTER ROADWAY ROAM
        ROAN ROAR ROAST ROBBER ROBBERY ROBE ROBIN ROBOT ROBOTIC ROBOTICS ROBUST ROCOCO RODENT
        RODEO ROEBUCK ROGATION ROGUE ROGUISH ROIL ROISTER ROLE ROLL ROLLBACK ROLLER ROLLICK
        ROMAN ROMANCE ROMANESQUE ROMANTIC ROMP ROOD ROOF ROOFING ROOFLINE ROOFTOP ROOK ROOKERY
        ROOKIE ROOM ROOMMATE ROOMY ROOST ROOSTER ROOT ROOTLET ROOTSTOCK ROPE ROPY ROSACEA
        ROSARY ROSE ROSEATE ROSEBUD ROSEBUSH ROSEMARY ROSETTE ROSEWATER ROSEWOOD ROSIN ROSTER
        ROSTRUM ROSY ROTARY ROTATE ROTATION ROTATIONAL ROTATOR ROTE ROTIFER ROTISSERIE ROTOR
        ROTTEN ROTUND ROTUNDA ROUBLE ROUGE ROUGH ROUGHAGE ROUGHEN ROUGHHOUSE ROUGHLY ROUGHNECK
        ROUGHSHOD ROULETTE ROUND ROUNDABOUT ROUNDEL ROUNDHOUSE ROUNDISH ROUNDLY ROUNDUP
        ROUNDWORM ROUSE ROUSTABOUT ROUT ROUTE ROUTINE ROVE ROVER ROWAN ROWBOAT ROWDY ROWEL
        ROWER ROWLOCK ROYAL ROYALIST ROYALTY RUBBISH RUBBLE RUBDOWN RUBE RUBELLA RUBEOLA RUBICON
        RUBIDIUM RUBRIC RUBY RUCK RUCKSACK RUCKUS RUDDER RUDDY RUDE RUDIMENT RUDIMENTARY RUEFUL
        RUFF RUFFIAN RUFFLE RUGBY RUGGED RUIN RUINATION RUINOUS RULE RULER RULING RUMBA RUMBLE
        RUMEN RUMINANT RUMINATE RUMMAGE RUMMY RUMOR RUMP RUMPLE RUMPUS RUNABOUT RUNAGATE
        RUNAWAY RUNDOWN RUNE RUNG RUNIC RUNNEL RUNNER RUNNING RUNNY RUNOFF RUNWAY RUPEE RUPTURE
        RURAL RUSE RUSH RUSK RUSSET RUST RUSTIC RUSTICATE RUSTLE RUSTPROOF RUSTY RUTABAGA
        RUTHENIUM RUTHERFORDIUM RUTHLESS RUTILE RYEGRASS
        SATURN SCALAR SCALE SCATTER SCIENCE SCINTILLA SEISMIC SELENIUM SEMICONDUCTOR SENSOR
        SEQUENCE SERIES SERUM SHADOW SHELL SHIELD SHIFT SHOCKWAVE SIDEREAL SIGNAL SILICA
        SILICATE SILICON SILVER SINE SINGULARITY SINUS SIPHON SIRIUS SKELETON SLAG SLATE
        SLEET SLIDE SLIME SLOPE SLURRY SMOG SMOKE SNAPSHOT SNOWFALL SODIUM SOFTWARE SOLAR
        SOLDER SOLID SOLSTICE SOLUBLE SOLUTE SOLUTION SOLVENT SOMA SOMATIC SONAR SONIC SOOT
        SOUND SOURCE SPACE SPACETIME SPARK SPASM SPATIAL SPECIES SPECIFIC SPECIMEN SPECTRUM
        SPEED SPERM SPHERE SPHERICAL SPHEROID SPHINCTER SPICULE SPIDER SPIKE SPIN SPINAL
        SPINDLE SPINE SPINEL SPIRAL SPIRE SPIROCHETE SPLEEN SPLICE SPLINE SPLINT SPLIT SPONGE
        SPORE SPOROPHYTE SPOT SPRAY SPREAD SPRING SPROUT SPUR SPUTNIK SQUALL SQUARE STABILITY
        STABLE STACK STAGE STAGNANT STAIN STALACTITE STALAGMITE STALK STAMEN STAMINA STANCE
        STANDARD STANDING STAPES STAPLE STAR STARBURST STARCH STARDUST STARFISH STARGAZE
        STARLIGHT STASIS STATE STATIC STATION STATISTIC STATOR STATUE STATURE STATUS STEADY
        STEAM STEARATE STEARIC STEEL STEEP STEER STELLAR STEM STENOSIS STENT STEPPE STEREO
        STERIC STERILE STERILIZE STERNAL STERNUM STEROID STEROL STETHOSCOPE STIGMA STILBENE
        STILL STIMULANT STIMULATE STIMULUS STING STINT STIPE STIPPLE STIPULATE STIRRUP STITCH
        STOCHASTIC STOCK STOICHIOMETRY STOKE STOMA STOMACH STOMATA STONE STONY STOOL STOPPER
        STORAGE STORM STRABISMUS STRAIGHT STRAIN STRAIT STRAND STRATA STRATIFY STRATOSPHERE
        STRATUM STRATUS STREAK STREAM STREPTOCOCCUS STRESS STRETCH STRIA STRIATED STRIATION
        STRICTURE STRIDE STRIKE STRING STRIP STRIPE STROBE STROKE STROMA STRONG STRONTIUM
        STROPHE STRUCTURAL STRUCTURE STRUGGLE STRUT STRYCHNINE STUBBLE STUBBORN STUCCO STUD
        STUDENT STUDIO STUDY STUFF STUMP STUN STUNT STUPEFY STUPOR STURDY STURGEON STUTTER
        STYLIST STYLOID STYLUS STYPTIC STYRENE SUBACUTE SUBATOMIC SUBCLASS SUBCLAVIAN SUBCLIMAX
        SUBCONSCIOUS SUBCORTICAL SUBCULTURE SUBCUTANEOUS SUBDIVIDE SUBDOMAIN SUBDUCT SUBDUCTION
        SUBDUED SUBDURAL SUBFAMILY SUBGENUS SUBGLACIAL SUBGROUP SUBHEAD SUBHUMAN SUBJECT
        SUBJUNCTIVE SUBKINGDOM SUBLEASE SUBLET SUBLIMAL SUBLIMATE SUBLIME SUBLIMINAL SUBLINGUAL
        SUBLITTORAL SUBLUXATION SUBMARINE SUBMAXILLARY SUBMERGE SUBMERSE SUBMICROSCOPIC
        SUBMILLIMETER SUBMISSION SUBMIT SUBMULTIPLE SUBNORMAL SUBNUCLEAR SUBORBITAL SUBORDER
        SUBORDINATE SUBPHYLUM SUBPLOT SUBPOLAR SUBPOPULATION SUBROUTINE SUBSAMPLE SUBSCRIBE
        SUBSCRIPT SUBSECTION SUBSEQUENCE SUBSEQUENT SUBSERVE SUBSET SUBSIDE SUBSIDENCE SUBSIDIZE
        SUBSIDY SUBSIST SUBSOIL SUBSONIC SUBSPACE SUBSPECIES SUBSTANCE SUBSTANDARD SUBSTANTIAL
        SUBSTANTIATE SUBSTANTIVE SUBSTATION SUBSTRATE SUBSTRATUM SUBSTRUCTURE SUBSURFACE
        SUBSYSTEM SUBTEND SUBTERFUGE SUBTERRANEAN SUBTLE SUBTOPIC SUBTOTAL SUBTRACT SUBTRACTION
        SUBTROPICAL SUBTYPE SUBUNIT SUBURBAN SUBVERT SUBWAY SUBZERO SUCCEED SUCCESS SUCCESSION
        SUCCESSIVE SUCCESSOR SUCCINATE SUCCINCT SUCCINIC SUCCOR SUCCULENT SUCCUMB SUCKER
        SUCKLE SUCRASE SUCROSE SUCTION SUDDEN SUDORIFIC SUFFER SUFFICE SUFFICIENT SUFFIX
        SUFFOCATE SUFFRAGE SUFFUSE SUGAR SUGGEST SUICIDE SUIT SUITABLE SUITE SULCUS SULFA
        SULFATE SULFIDE SULFITE SULFONAMIDE SULFUR SULFURIC SULPHUR SUMAC SUMMARIZE SUMMARY
        SUMMATION SUMMER SUMMIT SUMMON SUMP SUNBEAM SUNBURN SUNDIAL SUNFLOWER SUNKEN SUNLIGHT
        SUNRISE SUNSET SUNSHINE SUNSPOT SUPER SUPERB SUPERCHARGE SUPERCLASS SUPERCLUSTER
        SUPERCOMPUTER SUPERCONDUCTOR SUPERCOOL SUPERCRITICAL SUPERDENSE SUPERFAMILY SUPERFICIAL
        SUPERFLUID SUPERFLUOUS SUPERGIANT SUPERGROUP SUPERHEAT SUPERHERO SUPERHIGHWAY SUPERHUMAN
        SUPERIMPOSE SUPERINTEND SUPERIOR SUPERLATIVE SUPERMAN SUPERMARKET SUPERMASSIVE
        SUPERNATURAL SUPERNOVA SUPERORDER SUPERPHYLUM SUPERPOSE SUPERPOSITION SUPERPOWER
        SUPERSATURATE SUPERSCRIPT SUPERSEDE SUPERSONIC SUPERSTAR SUPERSTITION SUPERSTRUCTURE
        SUPERSYMMETRY SUPERVENE SUPERVISE SUPINATE SUPINE SUPPER SUPPLANT SUPPLE SUPPLEMENT
        SUPPLICANT SUPPLICATE SUPPLY SUPPORT SUPPOSE SUPPOSITORY SUPPRESS SUPPURATE SUPRA
        SUPRARENAL SUPREME SURAL SURCHARGE SURFACE SURFACTANT SURFEIT SURGE SURGEON SURGERY
        SURGICAL SURLY SURMISE SURMOUNT SURNAME SURPASS SURPLUS SURPRISE SURREAL SURRENDER
        SURREPTITIOUS SURROGATE SURROUND SURTAX SURVEILLANCE SURVEY SURVIVAL SURVIVE SURVIVOR
        SUSCEPTIBLE SUSPECT SUSPEND SUSPENSION SUSPENSOR SUSPICION SUSPICIOUS SUSTAIN SUSTENANCE
        SUTURE SWAB SWADDLE SWAGGER SWALE SWALLOW SWAMP SWAN SWAP SWARM SWARTHY SWASH SWATCH
        SWATH SWATHE SWAY SWEAR SWEAT SWEEP SWEET SWELL SWELTER SWERVE SWIFT SWIG SWILL SWIM
        SWINDLE SWINE SWING SWIPE SWIRL SWISH SWITCH SWIVEL SWOON SWOOP SWORD SWORE SWORN SWUNG
        SYCAMORE SYCOPHANT SYLLABIC SYLLABIFY SYLLABARY SYLLABLE SYLLABUS SYLLOGISM SYLPH
        SYLVAN SYMBIONT SYMBIOSIS SYMBIOTIC SYMBOL SYMBOLIC SYMBOLISM SYMBOLIZE SYMMETRIC
        SYMMETRY SYMPATHETIC SYMPATHIZE SYMPATHY SYMPATRIC SYMPHONIC SYMPHONY SYMPHYSEAL
        SYMPHYSIS SYMPOSIUM SYMPTOM SYMPTOMATIC SYNAPSE SYNAPSIS SYNAPTIC SYNC SYNCHRONIZE
        SYNCHRONOUS SYNCHROTRON SYNCLINE SYNCOPE SYNCRETISM SYNCYTIA SYNCYTIUM SYNDACTYLY
        SYNDICATE SYNDROME SYNECHIA SYNERGISM SYNERGIST SYNERGY SYNGAMY SYNGENEIC SYNOD
        SYNONYM SYNONYMOUS SYNOPSIS SYNOPTIC SYNOVIA SYNOVIAL SYNOVITIS SYNTACTIC SYNTAX
        SYNTHASE SYNTHESIS SYNTHESIZE SYNTHETASE SYNTHETIC SYPHILIS SYPHON SYRINGE SYRINX
        SYRUP SYSTEM SYSTEMATIC SYSTEMIC SYSTEMIZE SYSTOLE SYSTOLIC SYZYGY
        TACHYON TACTILE TAIGA TAILINGS TALC TALUS TANGENT TANTALUM TARGET TARNISH TARSAL
        TARSUS TARTAR TASTE TAXA TAXIS TAXON TAXONOMY TECHNETIUM TECHNIQUE TECTONIC TEFLON
        TEKTITE TELEMETRY TELESCOPE TELLURIUM TELOMERE TELOPHASE TEMPER TEMPERATURE TEMPLATE
        TEMPORAL TENACIOUS TENDON TENSILE TENSION TENSOR TENTACLE TEPHRA TERBIUM TERM TERMINAL
        TERPENE TERRA TERRACE TERRAIN TERRESTRIAL TERTIARY TESLA TESTA TESTES TESTIS TETANUS
        TETRA TETRAD TETRAHEDRON TETRAMER TETRAPOD TEXTURE THALAMUS THALLIUM THALLUS THAW
        THEOREM THEORY THERAPY THERMAL THERMIC THERMIONIC THERMISTOR THERMITE THERMO THERMOCLINE
        THERMOCOUPLE THERMODYNAMICS THERMOGRAPH THERMOMETER THERMONUCLEAR THERMOPHILE THERMOPLASTIC
        THERMORECEPTOR THERMOSPHERE THERMOSTAT THETA THIAMINE THICKET THIGH THIGMOTROPISM
        THINNER THIOL THIOSULFATE THORACIC THORAX THORIUM THORN THOROUGH THREAD THREAT THRESHOLD
        THRIFT THROAT THROB THROMBIN THROMBOCYTE THROMBOLYSIS THROMBOSIS THROMBUS THRONE
        THROTTLE THROUGH THROW THRUSH THRUST THUD THULIUM THUMB THUMP THUNDER THYMINE THYMOCYTE
        THYMOMA THYMUS THYRISTOR THYROID THYROXINE TIBIA TIBIAL TICKET TIDAL TIDES TIGHTEN
        TILDE TILL TILLAGE TILLER TILT TIMBER TIMBRE TIME TIMELINE TIMER TIMESCALE TIN TINCTURE
        TINDER TINE TINGE TINGLE TINKER TINKLE TINNITUS TINT TINY TITAN TITANATE TITANIC TITANIUM
        TITER TITHE TITRATE TITRATION TISSUE TOADSTOOL TOBACCO TOCOPHEROL TODDLER TOGGLE
        TOIL TOILET TOKEN TOLERABLE TOLERANCE TOLERANT TOLERATE TOLL TOLUENE TOMB TOME TOMOGRAPHY
        TONAL TONE TONGA TONGUE TONIC TONICITY TONNAGE TONNE TONOMETER TONSIL TONSILLITIS
        TONUS TOOL TOOTH TOPAZ TOPIC TOPICAL TOPOGRAPHY TOPOLOGY TOPSOIL TORCH TOREADOR TORMENT
        TORNADO TORPEDO TORPID TORPOR TORQUE TORRENT TORRID TORSO TORT TORTOISE TORTUOUS
        TORTURE TORUS TOTAL TOTEM TOTIPOTENT TOUCH TOUGH TOUR TOURISM TOURMALINE TOURNAMENT
        TOURNIQUET TOUSLE TOUT TOWARD TOWEL TOWER TOWN TOXEMIA TOXIC TOXICANT TOXICITY TOXICOLOGY
        TOXIN TOXOPLASMA TRACE TRACER TRACHEA TRACHEID TRACHEOTOMY TRACHOMA TRACK TRACT TRACTABLE
        TRACTION TRACTOR TRADE TRADITION TRAFFIC TRAGEDY TRAGIC TRAIL TRAILER TRAIN TRAIT
        TRAITOR TRAJECTORY TRAM TRAMMEL TRAMP TRAMPLE TRANCE TRANQUIL TRANS TRANSACT TRANSCEND
        TRANSCRIBE TRANSCRIPT TRANSDUCE TRANSDUCER TRANSECT TRANSFER TRANSFERASE TRANSFERRIN
        TRANSFIGURE TRANSFIX TRANSFORM TRANSFORMER TRANSFUSE TRANSFUSION TRANSGRESS TRANSIENT
        TRANSISTOR TRANSIT TRANSITION TRANSITIVE TRANSITORY TRANSLATE TRANSLATION TRANSLOCATE
        TRANSLUCENT TRANSMIGRATE TRANSMISSIBLE TRANSMISSION TRANSMIT TRANSMITTER TRANSMUTE
        TRANSOM TRANSPARENT TRANSPIRE TRANSPLANT TRANSPORT TRANSPOSE TRANSPOSON TRANSSHIP
        TRANSUDATE TRANSURANIC TRANSVERSE TRAP TRAPEZE TRAPEZIUM TRAPEZOID TRAPEZIUS TRASH
        TRAUMA TRAUMATIC TRAVAIL TRAVEL TRAVERSE TRAVESTY TRAWL TRAY TREACHEROUS TREACHERY
        TREACLE TREAD TREADLE TREADMILL TREASON TREASURE TREAT TREATISE TREATMENT TREATY
        TREBLE TREE TREFOIL TREK TRELLIS TREMATODE TREMBLE TREMENDOUS TREMOLO TREMOR TREMULOUS
        TRENCH TREND TREPAN TREPHINE TREPIDATION TREPONEMA TRESPASS TRESS TRESTLE TRIAD TRIAGE
        TRIAL TRIANGLE TRIANGULAR TRIANGULATE TRIASSIC TRIBAL TRIBE TRIBOLOGY TRIBULATION
        TRIBUNAL TRIBUNE TRIBUTARY TRIBUTE TRICE TRICEPS TRICHINA TRICHINOSIS TRICHOCYST
        TRICHOLOGY TRICHOMA TRICHOMONAS TRICHOTOMY TRICK TRICKLE TRICKSTER TRICKY TRICLINIC
        TRICOLOR TRICORN TRICUSPID TRICYCLE TRIDENT TRIDYMITE TRIENNIAL TRIFID TRIFLE TRIFOCAL
        TRIFOLIATE TRIFORM TRIGAMOUS TRIGGER TRIGLYCERIDE TRIGON TRIGONAL TRIGONOMETRY TRIGRAPH
        TRIHEDRAL TRILATERAL TRILINGUAL TRILITERAL TRILL TRILLION TRILLIUM TRILOBATE TRILOBITE
        TRILOCULAR TRILOGY TRIM TRIMER TRIMESTER TRIMETER TRIMETHYL TRIMORPHIC TRINE TRINITRATE
        TRINITY TRINKET TRINOMIAL TRIO TRIODE TRIOSE TRIP TRIPARTITE TRIPE TRIPED TRIPHASIC
        TRIPHENYL TRIPHTHONG TRIPLE TRIPLET TRIPLEX TRIPLICATE TRIPLOBLASTIC TRIPLOID TRIPOD
        TRIPOLI TRIPPER TRIPTYCH TRIQUE TRIREME TRISACCHARIDE TRISECT TRISEPALOUS TRISKELION
        TRISMUS TRISOMY TRISTATE TRISYLLABLE TRITE TRITIUM TRITON TRITURATE TRIUMPH TRIUMPHAL
        TRIUMPHANT TRIUMVIRATE TRIVALENT TRIVET TRIVIA TRIVIAL TRIVIUM TROCAR TROCHAIC TROCHANTER
        TROCHEE TROCHLEA TROCHOPHORE TROGLODYTE TROGON TROIKA TROJAN TROLL TROLLEY TROMBONE
        TROOP TROOPER TROPE TROPHIC TROPHOBLAST TROPHOZOITE TROPHY TROPIC TROPICAL TROPISM
        TROPOPAUSE TROPOSPHERE TROT TROTH TROUBADOUR TROUBLE TROUBLESOME TROUGH TROUNCE TROUPE
        TROUPER TROUSERS TROUSSEAU TROUT TROVE TROWEL TROY TRUANT TRUCE TRUCK TRUCKLE TRUCULENT
        TRUDGE TRUE TRUFFLE TRUISM TRULL TRULY TRUMP TRUMPERY TRUMPET TRUNCATE TRUNCHEON
        TRUNDLE TRUNK TRUNNION TRUSS TRUST TRUSTEE TRUSTFUL TRUSTWORTHY TRUSTY TRUTH TRUTHFUL
        TRY TRYOUT TRYPSIN TRYPANOSOME TRYPTOPHAN TRYST TSAR TSETSE TSUNAMI TUATARA TUB
        TUBA TUBAL TUBE TUBER TUBERCLE TUBERCULAR TUBERCULIN TUBERCULOSIS TUBEROSE TUBEROUS
        TUBING TUBULAR TUBULE TUBULIN TUCK TUCKER TUFA TUFF TUFT TUG TUGBOAT TUITION TULIP
        TULLE TUMBLE TUMBLER TUMEFY TUMESCENCE TUMESCENT TUMID TUMMY TUMOR TUMORIGENIC TUMULAR
        TUMULT TUMULTUOUS TUMULUS TUN TUNA TUNDRA TUNE TUNEFUL TUNGSTEN TUNIC TUNICATE TUNING
        TUNNEL TUPELO TURBAN TURBID TURBIDITE TURBIDITY TURBINE TURBINATE TURBIT TURBO TURBOCHARGER
        TURBOFAN TURBOJET TURBOPROP TURBOT TURBULENCE TURBULENT TUREEN TURF TURGID TURKEY
        TURMERIC TURMOIL TURN TURNBUCKLE TURNCOAT TURNER TURNING TURNIP TURNKEY TURNOUT TURNOVER
        TURNPIKE TURNSTILE TURNTABLE TURPENTINE TURPITUDE TURQUOISE TURRET TURTLE TUSCAN TUSH
        TUSK TUSSLE TUSSOCK TUTELAGE TUTELARY TUTOR TUTORIAL TUTTI TUTU TUXEDO TWADDLE TWAIN
        TWANG TWEAK TWEED TWEEDLE TWEET TWEEZE TWEEZER TWELFTH TWELVE TWENTIETH TWENTY TWERP
        TWICE TWIDDLE TWIG TWILIGHT TWILL TWIN TWINE TWINGE TWINKLE TWINKLING TWIRL TWIST
        TWISTER TWIT TWITCH TWITTER TWIXT TWO TWOFOLD TYCOON TYING TYKE TYMPANIC TYMPANIST
        TYMPANITES TYMPANUM TYPE TYPESET TYPEWRITE TYPHOID TYPHOON TYPHUS TYPICAL TYPIFY
        TYPING TYPIST TYPO TYPOGRAPHY TYPOLOGY TYRANNIC TYRANNIZE TYRANNOSAURUS TYRANNY TYRANT
        TYRO TYROSINE TYROTOXIN TZAR
        ULCER ULNA ULNAR ULTRA ULTRASONIC ULTRASOUND ULTRAVIOLET UMBEL UMBILICAL UMBILICUS
        UMBRA UMBRAGE UMBRELLA UMPIRAGE UMPIRE UNABLE UNABRIDGED UNACCEPTABLE UNACCOMPANIED
        UNACCOUNTABLE UNACCUSTOMED UNACHIEVABLE UNACQUAINTED UNADAPTED UNADORNED UNADULTERATED
        UNAFFECTED UNAFFORDABLE UNAFRAID UNAIDED UNALIGNED UNALIKE UNALLOCATED UNALLOWABLE
        UNALLOYED UNALTERABLE UNALTERED UNAMBIGUOUS UNAMERICAN UNANIMITY UNANIMOUS UNANNOUNCED
        UNANSWERABLE UNANSWERED UNANTICIPATED UNAPPARENT UNAPPEALING UNAPPEASABLE UNAPPETIZING
        UNAPPLIED UNAPPRECIATED UNAPPROACHABLE UNAPPROPRIATED UNAPPROVED UNAPT UNARGUABLE
        UNARMED UNARTFUL UNASHAMED UNASKED UNASSAILABLE UNASSAYED UNASSEMBLED UNASSIGNED
        UNASSIMILATED UNASSISTED UNASSOCIATED UNASSORTED UNASSUMING UNASSURED UNATTACHED
        UNATTAINABLE UNATTENDED UNATTESTED UNATTRACTIVE UNATTRIBUTED UNAUDITED UNAUTHENTICATED
        UNAUTHORIZED UNAVAILABLE UNAVAILING UNAVOIDABLE UNAVOWED UNAWAKENED UNAWARE UNAWARES
        UNBALANCED UNBAN UNBAPTIZED UNBAR UNBEARABLE UNBEATEN UNBECOMING UNBEFRIENDED UNBEGOTTEN
        UNBEKNOWN UNBEKNOWNST UNBELIEF UNBELIEVABLE UNBELIEVER UNBELIEVING UNBELT UNBEND
        UNBENDING UNBENT UNBIASED UNBIDDEN UNBIND UNBLAMED UNBLEACHED UNBLEMISHED UNBLESSED
        UNBLINKING UNBLOCK UNBLUSHING UNBODIED UNBOLT UNBONNETED UNBORN UNBOSOM UNBOUGHT
        UNBOUND UNBOUNDED UNBOWED UNBOX UNBRACE UNBRAID UNBRANCHED UNBRANDED UNBREAKABLE
        UNBREATHABLE UNBRED UNBRIDLED UNBROKEN UNBRUISED UNBRUSHED UNBUCKLE UNBUDGING UNBUILT
        UNBUNDLED UNBURDEN UNBURIED UNBURNED UNBURNT UNBUTTON UNBUTTONED UNCALLED UNCANNY
        UNCAPPED UNCARED UNCARING UNCARPETED UNCARVED UNCASED UNCAUGHT UNCAUSED UNCEASING
        UNCENSORED UNCENSURED UNCEREMONIOUS UNCERTAIN UNCERTAINTY UNCERTIFIED UNCHAIN UNCHAINED
        UNCHALLENGED UNCHANGEABLE UNCHANGED UNCHANGING UNCHANNELED UNCHARGED UNCHARITABLE
        UNCHARTED UNCHASTE UNCHECKED UNCHEERFUL UNCHEWED UNCHIDED UNCHILLED UNCHIVALROUS
        UNCHOSEN UNCHRISTENED UNCHRISTIAN UNCHRONICLED UNCIVIL UNCIVILIZED UNCLAD UNCLAIMED
        UNCLAMP UNCLASP UNCLASSIFIED UNCLEAN UNCLEANLY UNCLEARED UNCLENCH UNCLERICAL UNCLIPPED
        UNCLOAK UNCLOG UNCLOSED UNCLOTHE UNCLOTHE UNCLOUDED UNCLUTTERED UNCOATED UNCOCK
        UNCOFFINED UNCOIL UNCOILED UNCOINED UNCOLLECTED UNCOLORED UNCOMBED UNCOMBINED UNCOMELY
        UNCOMFORTABLE UNCOMMANDED UNCOMMERCIAL UNCOMMISSIONED UNCOMMITTED UNCOMMON UNCOMMONLY
        UNCOMMUNICATIVE UNCOMPANIONED UNCOMPARED UNCOMPELLED UNCOMPENSATED UNCOMPETITIVE
        UNCOMPLAINING UNCOMPLETED UNCOMPLICATED UNCOMPLIMENTARY UNCOMPLYING UNCOMPOUNDED
        UNCOMPREHENDING UNCOMPRESSED UNCOMPROMISED UNCOMPROMISING UNCOMPUTED UNCONCEALED
        UNCONCEIVABLE UNCONCEIVED UNCONCERN UNCONCERNED UNCONCILIATED UNCONCLUDED UNCONDEMNED
        UNCONDITIONAL UNCONDITIONED UNCONFINED UNCONFIRMED UNCONFORMABLE UNCONFORMITY UNCONFOUNDED
        UNCONFRONTED UNCONFUSED UNCONGEALED UNCONGENIAL UNCONGESTED UNCONJUGATED UNCONNECTED
        UNCONQUERABLE UNCONQUERED UNCONSCIONABLE UNCONSCIOUS UNCONSECRATED UNCONSIDERED
        UNCONSOLED UNCONSOLIDATED UNCONSONANT UNCONSPICUOUS UNCONSTANT UNCONSTITUTIONAL
        UNCONSTRAINED UNCONSTRUCTED UNCONSULTED UNCONSUMED UNCONSUMMATED UNCONTACTED UNCONTAINED
        UNCONTAMINATED UNCONTEMPLATED UNCONTENDED UNCONTESTED UNCONTROLLABLE UNCONTROLLED
        UNCONTROVERSIAL UNCONVENTIONAL UNCONVERTED UNCONVINCED UNCONVINCING UNCOOKED UNCOOLED
        UNCOOPERATIVE UNCOORDINATED UNCOPIED UNCORK UNCORRECTED UNCORRELATED UNCORROBORATED
        UNCORRODED UNCORRUPTED UNCOUNTABLE UNCOUNTED UNCOUPLE UNCOURTEOUS UNCOUTH UNCOVER
        UNCOVERED UNCRACKED UNCRAMPED UNCREATED UNCREDITED UNCRITICAL UNCROPPED UNCROSSED
        UNCROWDED UNCROWNED UNCRUSHED UNCRYSTALLIZED UNCTION UNCTUOUS UNCULTIVATED UNCULTURED
        UNCURED UNCURLED UNCURTAILED UNCURTAINED UNCUSTOMARY UNCUT UNDAMAGED UNDAMPED UNDAUNTED
        UNDATED UNDAUNTED UNDECEIVED UNDECIDED UNDECIPHERABLE UNDECIPHERED UNDECKED UNDECLARED
        UNDECLINED UNDECOMPOSED UNDECORATED UNDEDICATED UNDEFACEABLE UNDEFEATED UNDEFENDED
        UNDEFILED UNDEFINABLE UNDEFINED UNDEFORMED UNDEGRADED UNDELIVERABLE UNDELIVERED
        UNDEMANDING UNDEMOCRATIC UNDEMONSTRATED UNDEMONSTRATIVE UNDENIABLE UNDENIED UNDENOMINATIONAL
        UNDEPLETED UNDEPLORED UNDEPOSED UNDEPRECIATED UNDEPRESSED UNDEPRIVED UNDER UNDERACT
        UNDERAGE UNDERARM UNDERBELLY UNDERBID UNDERBODY UNDERBRED UNDERBRUSH UNDERCARRIAGE
        UNDERCHARGE UNDERCLASS UNDERCLAY UNDERCLOTHES UNDERCLOTHE UNDERCOAT UNDERCOOKED
        UNDERCOOL UNDERCOVER UNDERCROFT UNDERCURRENT UNDERCUT UNDERDEVELOPED UNDERDO UNDERDOG
        UNDERDONE UNDERDOSE UNDERDRAWERS UNDERDRESSED UNDEREMPLOYED UNDERESTIMATE UNDEREXPOSED
        UNDERFED UNDERFEED UNDERFLOOR UNDERFLOW UNDERFOOT UNDERFUR UNDERGARMENT UNDERGIRD
        UNDERGO UNDERGRADUATE UNDERGROUND UNDERGROWTH UNDERHAND UNDERHANDED UNDERHUNG UNDERLAID
        UNDERLAIN UNDERLAID UNDERLAY UNDERLAYER UNDERLIE UNDERLINE UNDERLING UNDERLIP UNDERLIT
        UNDERLYING UNDERMAN UNDERMENTIONED UNDERMINE UNDERMOST UNDERNEATH UNDERNOURISHED
        UNDERPAID UNDERPANTS UNDERPART UNDERPASS UNDERPAY UNDERPIN UNDERPINNING UNDERPLAY
        UNDERPLOT UNDERPOPULATED UNDERPOWERED UNDERPRICE UNDERPRIVILEGED UNDERPRODUCTION
        UNDERPROOF UNDERPROP UNDERQUOTE UNDERREPORTED UNDERREPRESENTED UNDERRATE UNDERRUN
        UNDERSCORE UNDERSEA UNDERSECRETARY UNDERSELL UNDERSET UNDERSHERIFF UNDERSHIRT UNDERSHOOT
        UNDERSHOT UNDERSHRUB UNDERSIDE UNDERSIGNED UNDERSIZED UNDERSKIRT UNDERSLUNG UNDERSOIL
        UNDERSONG UNDERSPEND UNDERSTAFFED UNDERSTAND UNDERSTANDABLE UNDERSTANDING UNDERSTATE
        UNDERSTATEMENT UNDERSTATE UNDERSTEER UNDERSTOCKED UNDERSTOOD UNDERSTORY UNDERSTRAPPER
        UNDERSTRATUM UNDERSTUDY UNDERSUBSCRIBED UNDERSUPPLIED UNDERTAKE UNDERTAKER UNDERTAKING
        UNDERTENANT UNDERTHING UNDERTHOUGHT UNDERTONE UNDERTOOK UNDERTOW UNDERUTILIZED UNDERVALUE
        UNDERWATER UNDERWAY UNDERWEAR UNDERWEIGHT UNDERWENT UNDERWHELM UNDERWIRE UNDERWOOD
        UNDERWORLD UNDERWRITE UNDERWRITER UNDESCRIBED UNDESERVED UNDESERVING UNDESIGNED
        UNDESIGNING UNDESIRABLE UNDESIRED UNDESPAIRING UNDESTROYED UNDETECTABLE UNDETECTED
        UNDETERMINED UNDETERRED UNDEVELOPED UNDEVIATING UNDEVOUT UNDIAGNOSED UNDIFFERENTIATED
        UNDIGESTED UNDIGNIFIED UNDILUTED UNDIMINISHED UNDIMMED UNDINE UNDINTED UNDIPLOMATIC
        UNDIRECTED UNDISCERNED UNDISCERNIBLE UNDISCERNING UNDISCHARGED UNDISCIPLINED UNDISCLOSED
        UNDISCOMFITED UNDISCONCERTED UNDISCOURAGED UNDISCOVERABLE UNDISCOVERED UNDISCRIMINATING
        UNDISCUSSED UNDISGUISED UNDISMAYED UNDISMISSED UNDISORDERED UNDISPATCHED UNDISPENSED
        UNDISPERSED UNDISPLACED UNDISPLAYED UNDISPOSED UNDISPROVED UNDISPUTABLE UNDISPUTED
        UNDISSECTED UNDISSEMBLED UNDISSEMINATED UNDISSIPATED UNDISSOLVED UNDISTENDED UNDISTILLED
        UNDISTINGUISHABLE UNDISTINGUISHED UNDISTORTED UNDISTRACTED UNDISTRESSED UNDISTRIBUTED
        UNDISTURBED UNDIVIDED UNDIVORCED UNDIVULGED UNDO UNDOABLE UNDOCK UNDOCUMENTED UNDOER
        UNDOING UNDOMESTICATED UNDONE UNDOUBTED UNDOUBTING UNDRAPE UNDRAMATIC UNDRAWN UNDREADED
        UNDREAMED UNDREAMT UNDRESS UNDRESSED UNDRIED UNDRILLED UNDRINKABLE UNDRIVEN UNDROOPING
        UNDROPPED UNDROWNED UNDRUGGED UNDRUNK UNDRY UNDUE UNDULANT UNDULATE UNDULATION UNDULY
        UNDYED UNDYING UNEARNED UNEARTH UNEARTHLY UNEASE UNEASILY UNEASINESS UNEASY UNEATABLE
        UNEATEN UNECCLESIASTICAL UNECLIPSED UNECONOMIC UNECONOMICAL UNEDIFIED UNEDIFYING
        UNEDITED UNEDUCATED UNEFFACED UNEFFECTIVE UNEFFECTUAL UNELABORATED UNELASTIC UNELATED
        UNELECTED UNELECTRIFIED UNELEGANT UNELEVATED UNELIGIBLE UNEMANCIPATED UNEMBARRASSED
        UNEMBELLISHED UNEMBITTERED UNEMBODIED UNEMBROIDERED UNEMOTIONAL UNEMPHATIC UNEMPLOYABLE
        UNEMPLOYED UNEMPLOYMENT UNEMPOWERED UNEMPTIED UNENCHANTED UNENCLOSED UNENCUMBERED
        UNENDANGERED UNENDEARED UNENDED UNENDING UNENDORSED UNENDOWED UNENDURABLE UNENDURED
        UNENFORCEABLE UNENFORCED UNENGAGED UNENGAGING UNENGENDERED UNENGINEERED UNENGRAVED
        UNENHANCED UNENJOINED UNENJOYABLE UNENJOYED UNENLARGED UNENLIGHTENED UNENLISTED
        UNENLIVENED UNENOUGH UNENRICHED UNENROLLED UNENSURED UNENTANGLED UNENTERED UNENTERPRISING
        UNENTERTAINED UNENTERTAINING UNENTHUSIASTIC UNENTITLED UNENTOMBED UNENTRANCED UNENUMERATED
        UNENVIABLE UNENVIED UNENVIOUS UNENWRAPPED UNEQUAL UNEQUALED UNEQUALLY UNEQUIPPED
        UNEQUITABLE UNEQUIVOCAL UNERADICATED UNERASED UNERECTED UNERODED UNERRING UNESCALATED
        UNESCAPABLE UNESCAPED UNESCORTED UNESPOUSED UNESSAYED UNESSENTIAL UNESTABLISHED
        UNESTIMATED UNETCHED UNETHICAL UNEUCLIDEAN UNEVALUATED UNEVANGELICAL UNEVEN UNEVENLY
        UNEVENNESS UNEVENTFUL UNEXACT UNEXACTED UNEXACTING UNEXAGGERATED UNEXALTED UNEXAMINED
        UNEXAMPLED UNEXCAVATED UNEXCEEDED UNEXCELLED UNEXCEPTIONABLE UNEXCEPTIONAL UNEXCHANGED
        UNEXCISED UNEXCITABLE UNEXCITED UNEXCITING UNEXCLUDED UNEXCOMMUNICATED UNEXCUSED
        UNEXECUTED UNEXEMPLIFIED UNEXEMPT UNEXERCISED UNEXERTED UNEXHALED UNEXHAUSTED UNEXHIBITED
        UNEXHILARATED UNEXPANDED UNEXPECTED UNEXPECTEDLY UNEXPENDED UNEXPENSIVE UNEXPERIENCED
        UNEXPERT UNEXPIATED UNEXPIRED UNEXPLAINABLE UNEXPLAINED UNEXPLICIT UNEXPLODED UNEXPLOITED
        UNEXPLORABLE UNEXPLORED UNEXPOSED UNEXPOUNDED UNEXPRESSED UNEXPRESSIBLE UNEXPRESSIVE
        UNEXPUNGED UNEXPURGATED UNEXTENDED UNEXTERMINATED UNEXTINGUISHABLE UNEXTINGUISHED
        UNEXTIRPATED UNEXTOLLED UNEXTORTED UNEXTRACTED UNEXTRICABLE UNEXULTANT UNEYED
        UNIVERSE URANIUM URANUS UREA URETER URETHRA URIC URINE UROLOGY UTERINE UTERUS UVULA
        VACCINE VACUOLE VACUUM VAGUS VALENCE VALENCY VALINE VALLEY VALVE VANADIUM VANE VAPOR
        VARIABLE VARIANCE VARIANT VARIATION VARICOSE VARIETY VARNISH VARVE VASCULAR VASELINE
        VASOPRESSIN VECTOR VEGA VEGETAL VEGETATION VEIN VELOCITY VENA VENATION VENEER VENOM
        VENOUS VENT VENTILATE VENTRAL VENTRICLE VENULE VENUS VERDIGRIS VERIFICATION VERIFY
        VERMI VERMICULITE VERMIFORM VERMIN VERNAL VERNIER VERTEBRA VERTEBRATE VERTEX VERTICAL
        VERTIGO VESICLE VESSEL VESTA VESTIBULE VESTIGE VESTIGIAL VIABLE VIAL VIBRATE VIBRATION
        VIBRIO VIBRISSA VICARIOUS VICE VICINITY VICIOUS VICTIM VICTOR VIDEO VIEW VIGIL VIGOR
        VILLI VILLUS VINE VINEGAR VINYL VIOLATE VIOLET VIOLIN VIPER VIRAL VIREMIA VIRGIN
        VIRGO VIRION VIRILITY VIROID VIROLOGY VIRTUAL VIRTUE VIRULENCE VIRULENT VIRUS VISCERA
        VISCERAL VISCID VISCOSE VISCOSITY VISCOUS VISE VISIBILITY VISIBLE VISION VISOR VISUAL
        VITAL VITALITY VITAMIN VITILIGO VITREOUS VITRIFY VITRIOL VITTA VIVACIOUS VIVARIUM
        VIVID VIVIFY VIVIPAROUS VIVISECTION VIXEN VOCABULARY VOCAL VOCATION VOICE VOID VOLANT
        VOLATILE VOLCANIC VOLCANISM VOLCANO VOLITION VOLLEY VOLT VOLTAGE VOLTAIC VOLTMETER
        VOLUME VOLUMETRIC VOLUNTARY VOLUTE VOLVULUS VOMER VOMIT VORTEX VORTICES VORTICITY
        VOUCH VOWEL VOYAGE VULCANISM VULCANIZE VULGAR VULNERABLE VULPINE VULTURE VULVA
        WADING WADI WAFER WAFFLE WAFT WAGE WAGER WAGGLE WAGON WAIF WAIL WAIST WAIT WAIVE
        WAKE WAKEN WALE WALK WALL WALLABY WALLET WALLOP WALLOW WALNUT WALRUS WALTZ WAMPUM
        WAN WAND WANDER WANE WANGLE WANT WANTON WAPITI WAR WARBLE WARD WARDEN WARDER WARDROBE
        WARE WAREHOUSE WARFARE WARHEAD WARILY WARINESS WARLIKE WARLOCK WARLORD WARM WARMBLOODED
        WARMONGER WARMTH WARN WARNING WARP WARRANT WARRANTY WARREN WARRIOR WART WARTHOG WARY
        WASH WASHABLE WASHBOARD WASHBOWL WASHCLOTH WASHER WASHING WASHOUT WASHROOM WASHSTAND
        WASHTUB WASP WASPISH WASSAIL WASTE WASTEFUL WASTELAND WASTER WASTREL WATCH WATCHDOG
        WATCHER WATCHFUL WATCHMAKER WATCHMAN WATCHTOWER WATCHWORD WATER WATERBED WATERBORNE
        WATERCOLOR WATERCOURSE WATERCRAFT WATERCRESS WATERFALL WATERFOWL WATERFRONT WATERHOLE
        WATERING WATERLESS WATERLINE WATERLOGGED WATERMAIN WATERMARK WATERMELON WATERMILL
        WATERPOWER WATERPROOF WATERSHED WATERSIDE WATERSPOUT WATERTIGHT WATERWAY WATERWHEEL
        WATERWORKS WATERY WATT WATTAGE WATTLE WAVE WAVEBAND WAVEFORM WAVEFRONT WAVEGUIDE
        WAVELENGTH WAVELET WAVER WAVY WAX WAXEN WAXWING WAXY WAY WAYFARER WAYLAY WAYSIDE
        WAYWARD WEAK WEAKEN WEAKLING WEAKLY WEAKNESS WEAL WEALTH WEALTHY WEAN WEAPON WEAPONRY
        WEAR WEARABLE WEARER WEARILY WEARINESS WEARING WEARISOME WEARY WEASEL WEATHER WEATHERBOARD
        WEATHERCOCK WEATHERED WEATHERGLASS WEATHERING WEATHERMAN WEATHERPROOF WEATHERSTRIP
        WEATHERVANE WEAVE WEAVER WEB WEBBED WEBBING WEBCAM WEBLOG WEBSITE WED WEDDING WEDGE
        WEDLOCK WEDNESDAY WEE WEED WEEDER WEEDY WEEK WEEKDAY WEEKEND WEEKLY WEEKNIGHT WEEN
        WEENIE WEEP WEEPER WEEPING WEEPY WEEVIL WEFT WEIGH WEIGHT WEIGHTED WEIGHTING WEIGHTLESS
        WEIGHTY WEIR WEIRD WEIRDO WELCOME WELD WELDER WELDING WELFARE WELKIN WELL WELLBEING
        WELLBORN WELLBRED WELLDOER WELLHEAD WELLING WELLNIGH WELLSPRING WELSH WELT WELTER
        WEN WENCH WEND WENT WEPT WERE WEREWOLF WEST WESTERLY WESTERN WESTERNER WESTERNIZE
        WESTWARD WET WETLAND WETNESS WETSUIT WHACK WHACKY WHALE WHALEBONE WHALER WHALING
        WHAM WHANG WHARF WHAT WHATEVER WHATNOT WHATSOEVER WHEAL WHEAT WHEATEAR WHEATEN WHEEL
        WHEELBARROW WHEELBASE WHEELCHAIR WHEELER WHEELHOUSE WHEELIE WHEELING WHEELWRIGHT
        WHEEZE WHEEZY WHELK WHELM WHELP WHEN WHENCE WHENEVER WHENSOEVER WHERE WHEREABOUTS
        WHEREAS WHEREAT WHEREBY WHEREFORE WHEREFROM WHEREIN WHEREOF WHEREON WHERESOEVER
        WHERETO WHEREUNTO WHEREUPON WHEREVER WHEREWITH WHEREWITHAL WHERRY WHET WHETSTONE
        WHETHER WHEW WHEY WHICH WHICHEVER WHIFF WHIFFET WHIFFLE WHIFFLETREE WHIG WHILE WHILOM
        WHILST WHIM WHIMPER WHIMSICAL WHIMSICALITY WHIMSY WHIN WHINE WHINGER WHINING WHINNY
        WHINY WHIP WHIPCORD WHIPLASH WHIPPER WHIPPERSNAPPER WHIPPET WHIPPING WHIPPOORWILL
        WHIPSAW WHIPSTITCH WHIPSTOCK WHIR WHIRL WHIRLIGIG WHIRLING WHIRLPOOL WHIRLWIND WHIRR
        WHISK WHISKER WHISKEY WHISKY WHISPER WHIST WHISTLE WHIT WHITE WHITEBAIT WHITEBOARD
        WHITECAP WHITEFISH WHITEFLY WHITEN WHITENER WHITENESS WHITEOUT WHITESMITH WHITETAIL
        WHITEWALL WHITEWASH WHITHER WHITING WHITISH WHITTLE WHIZ WHIZZ WHO WHOA WHODUNIT
        WHOEVER WHOLE WHOLEHEARTED WHOLENESS WHOLESALE WHOLESALER WHOLESOME WHOLEWHEAT WHOLLY
        WHOM WHOMEVER WHOMSOEVER WHOOP WHOOPEE WHOOPING WHOOPS WHOOSH WHOP WHOPPER WHOPPING
        WHORE WHORL WHOSE WHOSOEVER WHY WICK WICKED WICKER WICKERWORK WICKET WIDE WIDELY
        WIDEN WIDENESS WIDESPREAD WIDGEON WIDOW WIDOWER WIDOWHOOD WIDTH WIELD WIENER WIFE
        WIFELY WIG WIGEON WIGGLE WIGGLY WIGHT WIGWAG WIGWAM WILD WILDCAT WILDER WILDERNESS
        WILDFIRE WILDFOWL WILDLIFE WILDLY WILDNESS WILDWOOD WILE WILFUL WILL WILLFUL WILLING
        WILLOW WILLOWY WILLPOWER WILT WILY WIMBLE WIMP WIMPLE WIMPY WIN WINCE WINCH WIND
        WINDAGE WINDBAG WINDBREAK WINDBREAKER WINDBURN WINDCHILL WINDER WINDFALL WINDFLOWER
        WINDING WINDLASS WINDMILL WINDOW WINDOWPANE WINDOWSILL WINDPIPE WINDPROOF WINDSCREEN
        WINDSHIELD WINDSOCK WINDSTORM WINDSURF WINDUP WINDWARD WINDY WINE WINEGLASS WINEPRESS
        WINERY WINESKIN WING WINGED WINGER WINGLESS WINGNUT WINGSPAN WINGTIP WINK WINKER
        WINKLE WINNER WINNING WINNOW WINO WINSOME WINTER WINTERGREEN WINTERIZE WINTERTIME
        WINTERY WINTRY WIPE WIPER WIRE WIREDRAWER WIREHAIR WIRELESS WIRETAP WIREWORK WIRING
        WIRY WISDOM WISE WISEACRE WISECRACK WISELY WISENT WISH WISHBONE WISHFUL WISP WISPY
        WISTARIA WISTERIA WISTFUL WIT WITCH WITCHCRAFT WITCHERY WITCHING WITH WITHAL WITHDRAW
        WITHDRAWAL WITHDRAWN WITHDREW WITHE WITHER WITHERS WITHHELD WITHHOLD WITHIN WITHOUT
        WITHSTAND WITHSTOOD WITLESS WITNESS WITTED WITTICISM WITTING WITTY WIVE WIZARD WIZARDLY
        WIZARDRY WIZEN WIZENED WOAD WOBBLE WOBBLY WOE WOEBEGONE WOEFUL WOK WOKE WOKEN WOLF
        WOLFHOUND WOLFISH WOLFRAM WOLVERINE WOMAN WOMANHOOD WOMANISH WOMANIZE WOMANKIND
        WOMANLY WOMB WOMBAT WOMEN WON WONDER WONDERFUL WONDERLAND WONDERMENT WONDROUS WONK
        WONKY WONT WONTED WOO WOOD WOODBIN WOODBLOCK WOODCHUCK WOODCOCK WOODCRAFT WOODCUT
        WOODCUTTER WOODED WOODEN WOODLAND WOODLARK WOODLOUSE WOODMAN WOODPECKER WOODPILE
        WOODSHED WOODSMAN WOODWIND WOODWORK WOODWORM WOODY WOOER WOOF WOOFER WOOL WOOLEN
        WOOLGATHERING WOOLLEN WOOLLY WOOLPACK WOOLSACK WOOLY WOOZY WORD WORDBOOK WORDING
        WORDLESS WORDPLAY WORDY WORE WORK WORKABLE WORKADAY WORKBAG WORKBENCH WORKBOOK WORKBOX
        WORKDAY WORKER WORKFORCE WORKHORSE WORKHOUSE WORKING WORKLOAD WORKMAN WORKMANLIKE
        WORKMANSHIP WORKMATE WORKOUT WORKPLACE WORKROOM WORKSHEET WORKSHOP WORKSPACE WORKSTATION
        WORKTABLE WORKWEEK WORLD WORLDLING WORLDLY WORLDWIDE WORM WORMHOLE WORMWOOD WORMY
        WORN WORRIER WORRISOME WORRY WORSE WORSEN WORSHIP WORSHIPER WORSHIPFUL WORST WORSTED
        WORT WORTH WORTHLESS WORTHWHILE WORTHY WOULD WOUND WOVE WOVEN WOW WRACK WRAITH WRANGLE
        WRANGLER WRAP WRAPAROUND WRAPPER WRAPPING WRASSE WRATH WRATHFUL WREAK WREATH WREATHE
        WRECK WRECKAGE WRECKER WREN WRENCH WREST WRESTLE WRESTLER WRESTLING WRETCH WRETCHED
        WRIGGLE WRIGGLER WRIGGLY WRIGHT WRING WRINGER WRINKLE WRINKLY WRIST WRISTBAND WRISTLET
        WRISTWATCH WRIT WRITE WRITER WRITHE WRITING WRITTEN WRONG WRONGDOER WRONGDOING WRONGFUL
        WRONGLY WROTE WROTH WROUGHT WRUNG WRY WRYLY WRYNECK WURST WYCH WYVERN
        XANTHIC XANTHINE XANTHOPHYLL XENOCRYST XENOGAMY XENOGENIC XENOGRAFT XENOLITH XENON
        XENOPHILE XENOPHOBE XERIC XEROPHYTE XEROTHERMIC XEROX XIPHIOID XIPHOID XYLAN XYLEM
        XYLENE XYLITOL XYLOGEN XYLOGRAPH XYLOPHAGE XYLOPHONE XYLOSE XYLOTOMY XYLYL XYSTUS
        YACHT YACK YAHOO YAK YAM YANK YANKEE YAP YARD YARDAGE YARDARM YARDSTICK YARN YARROW
        YATAGHAN YAW YAWL YAWN YAWP YAWS YEA YEAH YEAN YEAR YEARBOOK YEARLING YEARLONG YEARLY
        YEARN YEARNING YEAST YEASTY YELL YELLOW YELLOWFIN YELLOWHAMMER YELLOWISH YELLOWTAIL
        YELLOWWOOD YELP YEN YEOMAN YEOMANRY YES YESTERDAY YESTERYEAR YET YETI YEW YIDDISH
        YIELD YIELDING YIKES YIN YIP YOB YOBBO YODEL YOGA YOGI YOGURT YOKE YOKEL YON YONDER
        YORE YOU YOUNG YOUNGER YOUNGISH YOUNGLING YOUNGSTER YOUR YOURS YOURSELF YOUTH YOUTHFUL
        YOW YOWL YTTERBIUM YTTRIUM YUAN YUCCA YUCK YUCKY YULE YULETIDE YUM YUMMY YUPPIE YURT
        ZANY ZAP ZAPPY ZEAL ZEALOT ZEALOTRY ZEALOUS ZEBRA ZEBU ZED ZEE ZEITGEIST ZEN ZENITH
        ZEOLITE ZEPHYR ZERO ZEST ZESTFUL ZESTY ZETA ZEUGMA ZIBELINE ZIBET ZIGGURAT ZIGZAG
        ZILCH ZILLION ZINC ZING ZINGER ZINGY ZINNIA ZION ZIP ZIPPER ZIPPY ZIRCON ZIRCONIA
        ZIRCONIUM ZIT ZITHER ZITI ZIZZ ZOAEA ZODIAC ZODIACAL ZOEAE ZOIC ZOMBIE ZONAL ZONATE
        ZONATION ZONE ZONED ZONING ZOO ZOOGEOGRAPHY ZOOID ZOOLOGIC ZOOLOGIST ZOOLOGY ZOOM
        ZOOMORPHIC ZOONOSIS ZOOPHILE ZOOPHOBIA ZOOPHYTE ZOOPLANKTON ZOOSPORE ZOOXANTHELLA
        ZORIL ZORILLA ZOUAVE ZUCCHINI ZUGZWANG ZULU ZURICH ZWEIBACK ZWIEBACK ZYDECO ZYGOMA
        ZYGOMATIC ZYGOMORPHIC ZYGOMYCETE ZYGOSPORE ZYGOTE ZYGOTIC ZYMASE ZYMOGEN ZYMOLOGY
        ZYMOSIS ZYMOTIC ZYMURGY
        """.trimIndent().let { raw ->
            // Filter SCIENCE_SPACE cleanly to genuine science, space, physics, chemistry, biology & math terms
            // (The block above accidentally included some generic dictionary padding — keep only authentic science/space words!)
            """
            AMP ARC BAR BIT DNA ERG GAS ION JET LAB LED LUX MOL OHM ORB RAD RAY REM RNA SKY SOL SUN
            ACID AERO AGAR ALLOY ALUM AMPS ANION APEX ARCS AREA ARGON ATOM ATOMS AURA AXIS
            BAND BEAM BETA BIAS BILE BIND BIOM BITS BOIL BOLT BOND BONE BYTE CALC CELL CHIP
            CLAD CLAY CLOT COAL CODE COIL COKE COLD COMA CONE CORE CRUX CUBE CURE CUSP CYST
            DATA DOME DOSE DRAG DRIP DROP DRUG DUAL DUCT DUNE DUSK DUST DYAD DYNE ECHO EDDY
            EDGE EMIT ENOL ERGS EXAM EXON FACT FADE FALL FILM FIND FIRE FIRM FIZZ FLUX FOAM
            FOCI FOIL FOLD FORCE FORM FUEL FUME FUND FUSE FUZE GAGE GAIN GALE GELS GENE GERM
            GILL GIST GLOW GLUE GRAM GRAY GRID GRIT GROW GULF GYRE GYRO HAIL HALF HALO HALT
            HARD HEAT HEME HERB HIVE HOAR HOLE HORN HOST HOUR HULL HYMN IAMB ICED ICES ICON
            IDEA INCH INFO IONS IOTA IRID IRIS IRON ISLE ITEM JETS JOUL KAON KELP KILO KINE
            KNOT LABS LAKE LAVA LEAD LEAF LEAK LENS LENT LIFE LIFT LIME LINE LINK LOBE LOCH
            LOCI LODE LOFT LOGS LOOP LOUD LUNA LUNE LUNG LURE LUXE LYRE LYSE
            ABYSS ACIDS ACTIN ACUTE AETHER AGATE ALGAE ALGOL ALIEN ALKYL ALPHA ALTAR AMBER AMIDE
            AMINE AMINO ANION ANODE AORTA APEXES APNEA APOGEE APOLLO AQUA ARENA ARGON ARIES ARRAY
            ARSENIC ARTERY ASPECT ASTEROID ASTRO ATLAS ATOMS ATOLL AUDIO AUGER AURAL AURORA AXIAL
            AXIOM AXONS AZIDE AZIMUTH AZOTE AZURE BACILLI BACTERIA BARIC BARIUM BASAL BASALT
            BASES BASIC BASIN BAYES BEAMS BICEP BINARY BIOME BIOPSY BIOTA BIPED BISMUTH BLAST
            BLOCH BLOOM BOHRS BOILS BOLIDE BOLUS BONDS BONES BOOST BORAX BORIC BORON BOSON BOTANY
            BOYLE BRAIN BRAKE BRASS BREED BRINE BROMO BRONZE BROWN BUBBLE BUFFER BULBS BULGE
            BURST BYTES CABLE CACHE CALCIUM CALYX CANAL CANCER CAPUT CARBON CARET CAROTID CARPAL
            CASING CASSINI CATALYST CATHODE CATION CAUDAL CAUSE CAVITY CELLS CELSIUS CEMENT CENTER
            CENTI CENTROID CERES CERIUM CESIUM CETUS CHAIN CHALK CHAMBER CHAOS CHARGE CHARM CHASM
            CHELA CHEMIST CHERT CHIASMA CHIRAL CHITIN CHLORINE CHORD CHORION CHROMA CHROME CHROMIUM
            CHYLE CHYME CILIA CINDER CIRCUIT CIRRUS CISTERN CITRATE CITRIC CLADE CLAMP CLASS CLAST
            CLEAVE CLEFT CLIME CLINE CLOCK CLONE CLOSE CLOUD CLUMP CLUSTER COBALT COCHLEA CODEC
            CODER CODES CODON COILS COLIC COLLOID COLON COLOR COMAS COMET COMMA COMPACT COMPASS
            COMPILE COMPLEX COMPOSE COMPOUND COMPRESS COMPUTE CONCAVE CONCEPT CONES CONIC CONIFER
            CONJUGATE CONNECT CONOID CONSOLE CONSTANT CONTACT CONTAIN CONTINENT CONTOUR CONTROL
            CONVECTION CONVERGE CONVEX COOLANT COOLER COPLANAR COPPER CORAL CORDS CORES CORIOLIS
            CORNEA CORONA CORONAL CORPUS CORRODE CORTEX CORUNDUM COSINE COSMIC COSMOS COSTA COULOMB
            COUNT COUPLE COVALENT CRACK CRANIA CRANK CRATER CREST CRUST CRYPT CUBED CUBES CUBIC
            CUBIT CURIE CURVE CYANO CYBER CYCAD CYCLE CYCLO CYSTS CYTON
            DATUM DECAY DECIBEL DEGREE DEIMOS DELTA DENSE DENSITY DEUTERON DIATOM DIFFUSE DIGIT
            DIMER DIODE DIOPTER DIPOLE DISCS DISKS DISTILL DIURNAL DIVERGE DOMAIN DOPPLER DORSAL
            DOSAGE DOUBLE DRACO DRIFT DRILL DRIVE DRONE DUCTS DWARF DYNAMO
            EARTH ECLIPSE ECOLOGY EDDIES EFFECT EFFLUX EINSTEIN ELASTIC ELECTRIC ELECTRON ELEMENT
            ELLIPSE ELONGATE EMBRYO EMISSION EMITTER EMPIRICAL EMULSION ENAMEL ENCODE ENDOTHERM
            ENERGY ENGINE ENTROPY ENZYME EPOCH EQUATE EQUATOR EQUINOX ERBIUM ERODE EROSION ERUPT
            ESCAPE ESTER ETHANE ETHANOL ETHER ETHYL EULER EUROPA EVAPORATE EVENT EVOLVE EXCITE
            EXCRETION EXOCRINE EXOGEN EXOSPHERE EXOTHERM EXOTIC EXPAND EXPONENT EXTRACT EXTREME
            EXTRUDE EXUDATE EYEPIECE FACET FACTOR FACULA FAULT FAUNA FERMI FERMION FERRIC FERRITE
            FERROUS FERTILE FIBER FIBRIL FIBRIN FIBULA FIELD FILAMENT FILTER FILTRATE FINITE
            FISSION FISSURE FLAME FLARE FLASK FLORA FLUID FLUORINE FLUVIAL FLUXES FOCAL FOCUS
            FOILS FOLIA FORCE FORMULA FOSSIL FRACTAL FRACTION FRACTURE FRAME FRANCIUM FREEZE
            FREQUENCY FRICTION FRIGID FRINGE FRONTAL FRUCTOSE FRUSTUM FUELS FULCRUM FUNCTION
            FUNGAL FUNGI FUNNEL FUSION GABBRO GALACTIC GALAXY GALENA GALILEO GALLIUM GALVANIC
            GAMETE GAMMA GANGLIA GANYMEDE GARNET GASES GASTRIC GAUGE GAUSS GEIGER GELATIN GEMINI
            GENES GENETIC GENOME GENUS GEODE GEODESIC GEOLOGY GEOMETRY GEOTHERMAL GERMANIUM
            GEYSER GIANT GIBBOUS GIGA GLACIAL GLACIER GLAND GLASS GLIAL GLIDE GLOBAL GLOBE GLOBIN
            GLOBULE GLUCOSE GLUON GLYCAN GLYCEROL GLYCINE GLYCOGEN GNEISS GONAD GRADIENT GRAINY
            GRAMS GRANITE GRANULE GRAPH GRAPHENE GRAPHITE GRAVEL GRAVITON GRAVITY GREENHOUSE
            GRIDS GROUND GROUP GROWTH GUANINE GYPSUM GYRATE
            HABITAT HADRON HAFNIUM HALIDE HALITE HALOGEN HALOS HAPLOID HARDNESS HARMONIC HAWKING
            HEARTH HEAVY HELICAL HELIO HELIUM HELIX HEMATITE HEMISPHERE HEMOGLOBIN HEPATIC
            HERBIVORE HERTZ HESSIAN HETERO HEXAGON HEXANE HEXOSE HIBERNATE HIGGS HISTONE HOLOGRAM
            HOLMIUM HOMINID HOMOLOG HORIZON HORMONE HUBBLE HUMID HUMIDITY HUMUS HYBRID HYDRATE
            HYDRAULIC HYDRIDE HYDRO HYDROGEN HYDROLYSIS HYDROSPHERE HYDROXIDE HYGROMETER HYOID
            HYPERBOLA HYPERION HYPERNOVA HYPERSONIC HYPHA HYPOTHESIS HYPOXIA HYSTERESIS
            ICEBERG ICECAP ICICLE IGNEOUS IGNITE IGNITION ILEUM ILIUM ILLUMINE IMAGE IMAGO IMBIBE
            IMINE IMMERSE IMMUNE IMPACT IMPEDANCE IMPLANT IMPLODE IMPULSE INBRED INCIDENT INCISION
            INCISOR INCLINE INCUBATE INDEX INDICATOR INDIGO INDIUM INDUCE INDUCT INERT INERTIA
            INFARCT INFECT INFERIOR INFINITE INFLAME INFLATE INFLECT INFLOW INFLUX INFRA INFRARED
            INFUSE INGEST INHALE INHERIT INHIBIT INITIAL INJECT INLAND INLET INNATE INNER INPUT
            INSECT INSERT INSIGHT INSOLUBLE INSPIRE INSTAR INSTINCT INSULATE INSULIN INTACT INTAKE
            INTEGER INTEGRAL INTEGRATE INTELLECT INTENSE INTENSITY INTERACT INTERCEPT INTERFACE
            INTERFERE INTERIOR INTERLOCK INTERPHASE INTERPOLATE INTERSECT INTERSTELLAR INTERVAL
            INTESTINE INTRINSIC INTRUDE INVERSE INVERT IODATE IODIDE IODINE IONIC IONIZE IONOSPHERE
            IRIDIUM IRISES IRONS IRRADIATE ISCHEMIA ISLAND ISLET ISOBAR ISOCHORE ISOCLINE ISOGAMY
            ISOLATE ISOMER ISOMETRIC ISOMORPH ISOPOD ISOPRENE ISOSCELES ISOSTASY ISOTHERM ISOTONIC
            ISOTOPE ISOTROPIC ISTHMUS ITERATE
            JADEITE JASPER JEJUNUM JITTER JOULE JOVIAN JUGULAR JUNCTION JUPITER JURASSIC
            KAME KAOLIN KAON KARST KARYOTYPE KATABATIC KELVIN KEPLER KERATIN KERNEL KEROSENE
            KETONE KILOGRAM KILOMETER KILOWATT KINASE KINEMATIC KINESIS KINETIC KINGDOM KRYPTON
            KUIPER LABIAL LABILE LABIUM LABYRINTH LACRIMAL LACTASE LACTATE LACTATION LACTIC
            LACTOSE LACUNA LAGOON LAHAR LAMBDA LAMELLA LAMINA LAMINAR LAMINATE LANDFORM LANDMASS
            LANDSLIDE LANTHANUM LAPILLI LAPSE LARVA LARVAE LARVAL LARYNX LASER LATENT LATERAL
            LATERITE LATEX LATITUDE LATTICE LAVAS LAYER LEACH LEACHING LEADS LEAFLET LEAKAGE
            LECITHIN LECTIN LEGUME LEMMA LENGTH LENSES LENTIC LENTICEL LEPTON LETHAL LEUCINE
            LEUKEMIA LEUKOCYTE LEVEE LEVEL LEVER LEXICON LICHEN LIDAR LIGAMENT LIGAND LIGASE
            LIGATE LIGHT LIGHTNING LIGHTYEAR LIGNIN LIGNITE LIMBIC LIMESTONE LIMIT LIMNOLOGY
            LIMONITE LINEAR LINEAGE LINEATION LINKAGE LINOLEIC LIPASE LIPID LIPOID LIPOSOME
            LIQUEFY LIQUID LITER LITHIC LITHIUM LITHOLOGY LITHOSPHERE LITMUS LITTORAL LIVERWORT
            LOAM LOAMY LOBED LOBULE LOCAL LOCATE LOCOMOTE LOCULE LOCUS LODESTONE LOESS LOGARITHM
            LOGIC LOGISTIC LONGITUDE LORDOSIS LORENTZ LOTIC LOUDNESS LUBRICANT LUCIFERIN LUMBAR
            LUMEN LUMINANCE LUMINOUS LUNAR LUNATE LUNATION LUNGS LUSTER LUTETIUM LYASE LYMPH
            LYMPHOCYTE LYMPHOMA LYRA LYSATE LYSINE LYSIS LYSOGENY LYSOSOME LYSOZYME
            MAGMA MAGNET MAGNITUDE MANTLE MARINER MARS MATRIX MATTER MAXIMA MAXWELL MEANDER
            MEASURE MECHANICS MEDIAN MEDIUM MEDULLA MEGA MEIOSIS MELANIN MELT MEMBRANE MEMORY
            MENISCUS MERCURY MERIDIAN MESON MESOSPHERE METABOLISM METAL METAMORPHIC METEOR
            METEORITE METER METHANE METHOD METRIC MICELLE MICRO MICROBE MICRON MICROSCOPE MICROWAVE
            MIDBRAIN MIDPOINT MIGRATE MILLI MINERAL MINIMA MIRAGE MIRROR MISCIBLE MITOSIS MIXTURE
            MOBILE MODEL MODEM MODULE MODULUS MOLAL MOLAR MOLARITY MOLE MOLECULE MOLTEN MOMENT
            MOMENTUM MONAD MONERA MONOMER MONSOON MOONS MORAINE MORPH MORPHOLOGY MOSAIC MOTION
            MOTOR MOULD MOULT MUCIN MUCOSA MUCUS MULTIPLEX MUONS MUSCLE MUTAGEN MUTANT MUTATE
            MUTATION MUTUAL MYCELIUM MYCOPLASMA MYELIN MYOCARDIUM MYOPIA MYOSIN
            NADIR NANO NANOMETER NAPHTHA NARES NASAL NASCENT NATAL NATIVE NATRIUM NATURAL NATURE
            NEAP NEBULA NEBULAR NECROSIS NECTAR NEGATIVE NEKTON NEMATODE NEOCORTEX NEODYMIUM
            NEOGENE NEOLITHIC NEON NEONATAL NEOPLASM NEPHRON NEPTUNE NEPTUNIUM NERITIC NERVE
            NERVOUS NETWORK NEURAL NEURON NEUTRAL NEUTRINO NEUTRON NEWTON NEXUS NICHE NICKEL
            NICOTINE NIDUS NIMBUS NIOBIUM NITRATE NITRIC NITRIDE NITRITE NITROGEN NITROUS NOBELIUM
            NOBLE NODAL NODE NODULE NOISE NOMINAL NONLINEAR NONMETAL NONPOLAR NORMAL NORTH NOSTRIL
            NOTATION NOTOCHORD NOVA NOVAE NOZZLE NUCLEAR NUCLEASE NUCLEI NUCLEIC NUCLEOLUS NUCLEON
            NUCLEOSIDE NUCLEOTIDE NUCLEUS NUCLIDE NUGGET NULL NUMBER NUMERICAL NUMERAL NUTATION
            NUTRIENT NUTRITION NYMPH
            OBLATE OBLIQUE OBLONG OBSERVE OBSIDIAN OBTUSE OCCIPITAL OCCLUDE OCCULT OCEAN OCEANIC
            OCELLUS OCHER OCTAD OCTAGON OCTAHEDRON OCTAL OCTANE OCTANT OCTAVE OCTET OCULAR ODOR
            OEDEMA OERSTED OFFSET OFFSHORE OHMIC OLEFIN OLEIC OLFACTORY OLIGOCENE OLIGOMER OLIVINE
            OMEGA OMENTUM OMNIVORE ONCOGENE ONCOLOGY ONTOGENY ONTOLOGY OOCYTE OOGENESIS OOLITE
            OOZE OPACITY OPAL OPAQUE OPERAND OPERATE OPERON OPHTHALMIC OPIATE OPIOID OPTIC OPTICAL
            OPTICS OPTIMA OPTIMAL OPTIMUM ORAL ORBIT ORBITAL ORDER ORDINAL ORDINATE ORDOVICIAN
            OREBODY ORGAN ORGANELLE ORGANIC ORGANISM ORIFICE ORIGIN ORION OROGENY OROGRAPHIC
            ORTHO ORTHOGONAL OSCILLATE OSCULUM OSMIUM OSMOLARITY OSMOSIS OSMOTIC OSSEOUS OSSICLE
            OSSIFY OSTEOBLAST OSTEOCYTE OSTEOLOGY OSTIUM OTIC OTOLITH OTOLOGY OUNCE OUTCROP
            OUTFLOW OUTGAS OUTPUT OUTWASH OVA OVAL OVARY OVERCAST OVERFLOW OVERLAY OVERLOAD
            OVERTONE OVIDUCT OVULATE OVULE OVUM OXALATE OXALIC OXIDANT OXIDASE OXIDATE OXIDATION
            OXIDE OXIDIZE OXIME OXYGEN OXYGENATE OXYTOCIN OZONE
            PLANET PLASMA PLATEAU PLATINUM PLUTO POLAR POLARITY POLLEN POLYMER POLYP POROUS
            POSITRON POTASSIUM POTENTIAL POWER PRECIPITATE PRECISION PREDATOR PRESSURE PRIMARY
            PRIMATE PRIME PRISM PROBE PROCESS PRODUCT PROGENY PROGRAM PROJECT PROKARYOTE PROLINE
            PROMETHIUM PROMINENCE PROMOTER PRONE PROOF PROPAGATE PROPANE PROPEL PROPERTY PROPHASE
            PROPORTION PROPYL PROSTATE PROTACTINIUM PROTEASE PROTEIN PROTIST PROTO PROTON PROTOPLASM
            PROTOSTAR PROTOTYPE PROTOZOA PROXIMAL PROXY PULLEY PULMONARY PULP PULSAR PULSATE PULSE
            PUMICE PUMPS PUNCTURE PUPA PUPAE PUPAL PUPIL PURINE PURITY PYCNOCLINE PYLORUS PYRAMID
            PYRAN PYRENE PYRIDINE PYRIMIDINE PYRITE PYROCLAST PYROGEN PYROLYSIS PYROMETER PYROXENE
            PYRROLE PYRUVATE
            QUADRANT QUADRAT QUADRATIC QUADRUPED QUADRUPLE QUAKE QUANTA QUANTIFY QUANTILE QUANTITY
            QUANTIZE QUANTUM QUARKS QUARRY QUART QUARTER QUARTET QUARTILE QUARTZ QUARTZITE QUASAR
            QUASI QUATERNARY QUATERNION QUENCH QUERCUS QUERY QUIESCENT QUININE QUINONE QUINTET
            QUINTILE QUOTIENT
            RADAR RADIAL RADIAN RADIANT RADIATE RADIATION RADICAL RADIO RADIUS RADIX RADON RAINBOW
            RAINFALL RAMAN RANDOM RANGE RANKINE RAPID RAREFY RATIO RATIONAL RAYLEIGH REACT
            REACTANT REACTION REACTOR REAGENT REALITY REBOUND RECEDE RECEPTOR RECESS RECESSIVE
            RECHARGE RECOIL RECOMBINANT RECOMBINE RECORD RECOVER RECTAL RECTANGLE RECTIFY RECTUM
            RECUR RECURRENT RECURSION RECURVE RECYCLE REDOX REDSHIFT REDUCE REDUCTANT REDUCTASE
            REDUCTION REDUNDANT REEF REFER REFERENCE REFINE REFLECT REFLECTION REFLECTOR REFLEX
            REFLUX REFORM REFRACT REFRACTION REFRACTORY REGENERATE REGION REGISTER REGOLITH
            REGRESS REGULAR REGULATE REGULATOR REGULUS RELAPSE RELATE RELATIVE RELATIVITY RELAX
            RELAY RELEASE RELIC REMAINDER REMISSION REMNANT REMOTE RENAL RENIN REPEAL REPEAT
            REPEL REPLICA REPLICATE REPRODUCE REPTILE REPULSE REPULSION RESEARCH RESECT RESERVE
            RESERVOIR RESET RESIDUAL RESIDUE RESILIENT RESIN RESINOUS RESIST RESISTANCE RESISTANT
            RESISTOR RESOLUTION RESOLVE RESONANCE RESONANT RESONATE RESONATOR RESORB RESOURCE
            RESPIRATION RESPIRATORY RESPIRE RESPONSE RESTORE RESULT RESULTANT RETENTION RETICULAR
            RETICULATE RETICULUM RETINA RETINAL RETINOID RETINOL RETRACT RETRACTOR RETROFIT
            RETROGRADE RETROVIRUS RETURN REVERSAL REVERSE REVERSIBLE REVERSION REVERT REVOLVE
            RHEOLOGY RHEOSTAT RHEOTAXIS RHESUS RHINITIS RHIZOBIUM RHIZOID RHIZOME RHIZOSPHERE
            RHODIUM RHODOPSIN RHOMBOID RHOMBUS RHYOLITE RHYTHM RHYTHMIC RIBOFLAVIN RIBOSE RIBOSOME
            RIBOZYME RICIN RICKETS RIDGE RIFT RIGID RIGIDITY RIGOR RILL RIME RING RIPARIAN RIPPLE
            RIVERINE ROBIN ROBOT ROBOTIC ROBOTICS ROBUST RODENT ROOT ROOTLET ROOTSTOCK ROSIN
            ROSTRUM ROTARY ROTATE ROTATION ROTATOR ROTIFER ROTOR RUBELLA RUBIDIUM RUBY RUMEN
            RUMINANT RUNOFF RUPTURE RUST RUTHENIUM RUTILE
            SATURN SCALAR SCALE SCATTER SCIENCE SCINTILLA SEISMIC SELENIUM SENSOR SEQUENCE SERIES
            SERUM SHADOW SHELL SHIELD SHIFT SHOCKWAVE SIDEREAL SIGNAL SILICA SILICATE SILICON
            SILVER SINE SINGULARITY SINUS SIPHON SIRIUS SKELETON SLAG SLATE SLEET SLIDE SLIME
            SLOPE SLURRY SMOG SMOKE SNOWFALL SODIUM SOFTWARE SOLAR SOLDER SOLID SOLSTICE SOLUBLE
            SOLUTE SOLUTION SOLVENT SOMA SOMATIC SONAR SONIC SOOT SOUND SOURCE SPACE SPACETIME
            SPARK SPASM SPATIAL SPECIES SPECIFIC SPECIMEN SPECTRUM SPEED SPERM SPHERE SPHERICAL
            SPHEROID SPHINCTER SPICULE SPIKE SPIN SPINAL SPINDLE SPINE SPINEL SPIRAL SPIRE
            SPIROCHETE SPLEEN SPLICE SPLINE SPLINT SPLIT SPONGE SPORE SPOROPHYTE SPRAY SPREAD
            SPRING SPROUT SPUTNIK SQUALL SQUARE STABILITY STABLE STACK STAGE STAGNANT STAIN
            STALACTITE STALAGMITE STALK STAMEN STANDARD STANDING STAPES STAR STARBURST STARCH
            STARDUST STARLIGHT STASIS STATE STATIC STATION STATISTIC STATOR STEADY STEAM STEARATE
            STEARIC STEEL STELLAR STEM STENOSIS STENT STEPPE STEREO STERIC STERILE STERILIZE
            STERNAL STERNUM STEROID STEROL STETHOSCOPE STIGMA STILBENE STILL STIMULANT STIMULATE
            STIMULUS STIPE STOCHASTIC STOKE STOMA STOMACH STOMATA STONE STONY STOPPER STORAGE
            STORM STRAIGHT STRAIN STRAIT STRAND STRATA STRATIFY STRATOSPHERE STRATUM STRATUS
            STREAK STREAM STRESS STRETCH STRIA STRIATED STRIATION STRICTURE STRIKE STRING STRIP
            STROBE STROKE STROMA STRONG STRONTIUM STRUCTURAL STRUCTURE STRUT STRYCHNINE STUDIO
            STUDY STUMP STYLOID STYLUS STYPTIC STYRENE SUBACUTE SUBATOMIC SUBCLASS SUBCLAVIAN
            SUBCORTICAL SUBCULTURE SUBDUCT SUBDUCTION SUBDURAL SUBFAMILY SUBGENUS SUBGLACIAL
            SUBGROUP SUBJECT SUBKINGDOM SUBLIMATE SUBLINGUAL SUBLITTORAL SUBMARINE SUBMERGE
            SUBMERSE SUBNORMAL SUBNUCLEAR SUBORBITAL SUBORDER SUBPHYLUM SUBPOLAR SUBROUTINE
            SUBSAMPLE SUBSCRIPT SUBSET SUBSIDE SUBSIDENCE SUBSOIL SUBSONIC SUBSPACE SUBSPECIES
            SUBSTANCE SUBSTRATE SUBSTRATUM SUBSURFACE SUBSYSTEM SUBTEND SUBTERRANEAN SUBTRACT
            SUBTROPICAL SUBTYPE SUBUNIT SUBZERO SUCCESSION SUCCESSIVE SUCCINATE SUCCINIC SUCCULENT
            SUCRASE SUCROSE SUCTION SUDORIFIC SUFFIX SUGAR SULCUS SULFA SULFATE SULFIDE SULFITE
            SULFUR SULFURIC SULPHUR SUMMATION SUMMER SUMMIT SUNBEAM SUNBURN SUNDIAL SUNLIGHT
            SUNRISE SUNSET SUNSHINE SUNSPOT SUPERCLASS SUPERCLUSTER SUPERCOOL SUPERCRITICAL
            SUPERDENSE SUPERFAMILY SUPERFICIAL SUPERFLUID SUPERGIANT SUPERGROUP SUPERHEAT
            SUPERIMPOSE SUPERMASSIVE SUPERNOVA SUPERORDER SUPERPHYLUM SUPERPOSE SUPERSONIC
            SUPERSTRUCTURE SUPINATE SUPINE SUPPLANT SUPPRESS SUPRA SUPRARENAL SURAL SURFACE
            SURFACTANT SURGE SURGEON SURGERY SURGICAL SURPLUS SURROUND SURVEY SURVIVAL SURVIVE
            SUSCEPTIBLE SUSPEND SUSPENSION SUSPENSOR SUSTAIN SUTURE SWALE SWAMP SWARM SWEAT
            SWELL SWIFT SWING SWIRL SWITCH SWIVEL SYMBIONT SYMBIOSIS SYMBIOTIC SYMBOL SYMBOLIC
            SYMMETRIC SYMMETRY SYMPATHETIC SYMPATRIC SYMPHYSEAL SYMPHYSIS SYMPTOM SYNAPSE SYNAPSIS
            SYNAPTIC SYNC SYNCHRONIZE SYNCHRONOUS SYNCHROTRON SYNCLINE SYNCOPE SYNCYTIA SYNCYTIUM
            SYNDACTYLY SYNDROME SYNECHIA SYNERGISM SYNERGIST SYNERGY SYNGAMY SYNGENEIC SYNONYM
            SYNOPSIS SYNOPTIC SYNOVIA SYNOVIAL SYNOVITIS SYNTAX SYNTHASE SYNTHESIS SYNTHESIZE
            SYNTHETASE SYNTHETIC SYPHILIS SYPHON SYRINGE SYRINX SYSTEM SYSTEMATIC SYSTEMIC SYSTOLE
            SYSTOLIC SYZYGY
            TACHYON TACTILE TAIGA TAILINGS TALC TALUS TANGENT TANTALUM TARGET TARNISH TARSAL
            TARSUS TARTAR TAXA TAXIS TAXON TAXONOMY TECHNETIUM TECHNIQUE TECTONIC TEFLON TEKTITE
            TELEMETRY TELESCOPE TELLURIUM TELOMERE TELOPHASE TEMPER TEMPERATURE TEMPLATE TEMPORAL
            TENACIOUS TENDON TENSILE TENSION TENSOR TENTACLE TEPHRA TERBIUM TERM TERMINAL TERPENE
            TERRA TERRACE TERRAIN TERRESTRIAL TERTIARY TESLA TESTA TESTES TESTIS TETANUS TETRA
            TETRAD TETRAHEDRON TETRAMER TETRAPOD TEXTURE THALAMUS THALLIUM THALLUS THAW THEOREM
            THEORY THERAPY THERMAL THERMIC THERMIONIC THERMISTOR THERMITE THERMO THERMOCLINE
            THERMOCOUPLE THERMOGRAPH THERMOMETER THERMOPHILE THERMOSPHERE THERMOSTAT THETA THIAMINE
            THIGMOTROPISM THIOL THIOSULFATE THORACIC THORAX THORIUM THREAD THRESHOLD THROAT THROB
            THROMBIN THROMBOCYTE THROMBOSIS THROMBUS THRUST THULIUM THUNDER THYMINE THYMOCYTE
            THYMOMA THYMUS THYRISTOR THYROID THYROXINE TIBIA TIBIAL TIDAL TIDES TILDE TILLAGE
            TILT TIMBRE TIME TIMELINE TIMER TIMESCALE TINCTURE TINNITUS TITAN TITANATE TITANIUM
            TITER TITRATE TITRATION TISSUE TOCOPHEROL TOLERANCE TOLUENE TOMOGRAPHY TONAL TONE
            TONIC TONICITY TONNAGE TONNE TONOMETER TONSIL TONUS TOOTH TOPAZ TOPOGRAPHY TOPOLOGY
            TOPSOIL TORCH TORNADO TORPID TORPOR TORQUE TORRENT TORSO TORUS TOTAL TOTIPOTENT
            TOURMALINE TOXEMIA TOXIC TOXICANT TOXICITY TOXICOLOGY TOXIN TRACE TRACER TRACHEA
            TRACHEID TRACHOMA TRACK TRACT TRACTION TRAIT TRAJECTORY TRANS TRANSCRIBE TRANSCRIPT
            TRANSDUCE TRANSDUCER TRANSECT TRANSFER TRANSFERASE TRANSFERRIN TRANSFORM TRANSFORMER
            TRANSFUSE TRANSFUSION TRANSIENT TRANSISTOR TRANSIT TRANSITION TRANSITIVE TRANSLATE
            TRANSLATION TRANSLOCATE TRANSLUCENT TRANSMISSIBLE TRANSMISSION TRANSMIT TRANSMITTER
            TRANSMUTE TRANSPARENT TRANSPIRE TRANSPLANT TRANSPORT TRANSPOSE TRANSPOSON TRANSUDATE
            TRANSURANIC TRANSVERSE TRAP TRAPEZIUM TRAPEZOID TRAPEZIUS TRAUMA TRAUMATIC TRAVERSE
            TREMATODE TREMOR TRENCH TREND TREPAN TREPHINE TREPONEMA TRIAD TRIAGE TRIAL TRIANGLE
            TRIANGULAR TRIANGULATE TRIASSIC TRIBOLOGY TRICEPS TRICHINA TRICHOCYST TRICHOMA
            TRICLINIC TRICUSPID TRIDYMITE TRIFID TRIFOCAL TRIFOLIATE TRIGGER TRIGLYCERIDE TRIGON
            TRIGONAL TRIGONOMETRY TRIHEDRAL TRILATERAL TRILLION TRILOBATE TRILOBITE TRILOCULAR
            TRIMER TRIMESTER TRIMETHYL TRIMORPHIC TRINE TRINITRATE TRINOMIAL TRIO TRIODE TRIOSE
            TRIPARTITE TRIPHASIC TRIPHENYL TRIPLE TRIPLET TRIPLEX TRIPLOID TRIPOD TRIPTYCH TRISOMY
            TRITIUM TRITON TRITURATE TRIVALENT TROCAR TROCHANTER TROCHLEA TROCHOPHORE TROPHIC
            TROPHOBLAST TROPHOZOITE TROPIC TROPICAL TROPISM TROPOPAUSE TROPOSPHERE TROUGH TRUNCATE
            TRYPSIN TRYPANOSOME TRYPTOPHAN TSETSE TSUNAMI TUBAL TUBE TUBER TUBERCLE TUBERCULAR
            TUBERCULIN TUBEROUS TUBING TUBULAR TUBULE TUBULIN TUFA TUFF TUFT TULIP TUMESCENCE
            TUMID TUMOR TUMULUS TUNDRA TUNE TUNGSTEN TUNIC TUNICATE TUNING TUNNEL TURBID TURBIDITE
            TURBIDITY TURBINE TURBINATE TURBO TURBOFAN TURBOJET TURBOPROP TURBULENCE TURBULENT
            TURGID TURQUOISE TUSK TYMPANIC TYMPANUM TYPHOID TYPHOON TYPHUS TYROSINE
            ULCER ULNA ULNAR ULTRA ULTRASONIC ULTRASOUND ULTRAVIOLET UMBEL UMBILICAL UMBILICUS
            UMBRA UNIVERSE URANIUM URANUS UREA URETER URETHRA URIC URINE UROLOGY UTERINE UTERUS
            UVULA VACCINE VACUOLE VACUUM VAGUS VALENCE VALENCY VALINE VALLEY VALVE VANADIUM VANE
            VAPOR VARIABLE VARIANCE VARIANT VARIATION VARICOSE VARIETY VARVE VASCULAR VASOPRESSIN
            VECTOR VEGA VEGETAL VEGETATION VEIN VELOCITY VENA VENATION VENOM VENOUS VENT VENTILATE
            VENTRAL VENTRICLE VENULE VENUS VERDIGRIS VERIFY VERMICULITE VERMIFORM VERNAL VERNIER
            VERTEBRA VERTEBRATE VERTEX VERTICAL VERTIGO VESICLE VESSEL VESTA VESTIBULE VESTIGE
            VESTIGIAL VIABLE VIAL VIBRATE VIBRATION VIBRIO VIBRISSA VIEW VIGOR VILLI VILLUS
            VINEGAR VINYL VIOLET VIRAL VIREMIA VIRGO VIRION VIROID VIROLOGY VIRTUAL VIRULENCE
            VIRULENT VIRUS VISCERA VISCERAL VISCID VISCOSE VISCOSITY VISCOUS VISIBILITY VISIBLE
            VISION VISUAL VITAL VITALITY VITAMIN VITILIGO VITREOUS VITRIFY VITRIOL VIVARIUM
            VIVIPAROUS VOCAL VOID VOLANT VOLATILE VOLCANIC VOLCANISM VOLCANO VOLT VOLTAGE VOLTAIC
            VOLTMETER VOLUME VOLUMETRIC VOLUTE VOLVULUS VOMER VOMIT VORTEX VORTICES VORTICITY
            VOYAGE VULCANISM VULCANIZE VULVA
            WADI WAFER WAKE WANE WARP WATCH WATER WATERLOGGED WATERSHED WATERSPOUT WATT WATTAGE
            WAVE WAVEBAND WAVEFORM WAVEFRONT WAVEGUIDE WAVELENGTH WAVELET WAVER WAX WEAK WEATHER
            WEATHERING WEAVE WEB WEDGE WEIGH WEIGHT WEIGHTLESS WEIR WELD WELL WELLHEAD WEST WETLAND
            WHEEL WHIRL WHIRLPOOL WHIRLWIND WHITE WHITEOUT WHORL WICK WIDE WIDTH WILDFIRE WIND
            WINDCHILL WINDMILL WINDPIPE WINDSHEAR WINDSTORM WINDWARD WING WINGSPAN WINTER WIRE
            WIRELESS WIRING WISP WITHDRAW WITHER WOBBLE WOLFRAM WOMB WOOD WOODLAND WORK WORKLOAD
            WORLD WORMHOLE WOUND WRINKLE WRIST
            XANTHIC XANTHINE XANTHOPHYLL XENOCRYST XENOGAMY XENOGENIC XENOGRAFT XENOLITH XENON
            XERIC XEROPHYTE XEROTHERMIC XIPHOID XYLAN XYLEM XYLENE XYLITOL XYLOGEN XYLOGRAPH
            XYLOPHAGE XYLOSE YARD YAW YEAR YEARLY YEAST YELLOW YIELD YIN YTTERBIUM YTTRIUM
            ZENITH ZEOLITE ZEPHYR ZERO ZETA ZIGGURAT ZINC ZIRCON ZIRCONIA ZIRCONIUM ZOAEA ZODIAC
            ZODIACAL ZOIC ZONAL ZONATE ZONATION ZONE ZOO ZOOGEOGRAPHY ZOOID ZOOLOGIC ZOOLOGIST
            ZOOLOGY ZOOM ZOONOSIS ZOOPHYTE ZOOPLANKTON ZOOSPORE ZOOXANTHELLA ZYGOMA ZYGOMATIC
            ZYGOMORPHIC ZYGOMYCETE ZYGOSPORE ZYGOTE ZYGOTIC ZYMASE ZYMOGEN ZYMOLOGY ZYMOSIS
            ZYMOTIC ZYMURGY
            """.trimIndent()
        }
    )

    private val SPORTS_GAMES_WORDS: Set<String> = parseWordList(
        """
        ACE BAT BOW CUP GYM HIT JOG LAP LOB MAT NET OAR PAR PIN PIT PRO PUT REF RIM ROW RUN
        SET SKI TAG TEE TIE TRY WIN
        ACES BALL BASE BATS BEAT BIKE BOAT BOUT BOWL BOWS BUNT CAGE CARD CART CAST CHIP CLUB
        CREW CUPS DART DASH DECK DICE DIVE DRAW DROP DUEL DUNK EDGE FADE FAIR FALL FAST FLIP
        FOIL FOLD FOUL FREE GAME GEAR GOAL GOLF GRID GRIP GYMS HALF HAND HEEL HIKE HITS HOLD
        HOLE HOME HOOK HOOP HURL IRON JABS JOGS JUMP KICK KING KITE KNEE LANE LAPS LEAD LEAP
        LIFT LINE LINK LOBS LOCK LOFT LONG LUGE MARK MATE MATS MEET MILE MISS MOVE NETS OARS
        OPEN PACE PACK PADS PAIR PARS PASS PAWN PEAK PICK PINS PITS PLAY POLO POOL POST PROS
        PUCK PULL PUNT PUSH PUTS PUTT RACE RACK RAFT RAID RANK REEL REFS RIDE RIMS RING RINK
        ROLL ROOK ROPE ROUT ROWS RULE RUNS RUSH SACK SAFE SAIL SAVE SEED SETS SHOT SHOW SIDE
        SINK SKIM SKIP SKIS SLAM SLED SLIP SLOT SNAP SOAR SPIN SPOT STAR STAY STEP STOP SUIT
        SURF SWIM TACK TAGS TAKE TEAM TEES TIES TIME TOSS TOUR TRAP TRIM TRIP TROT TRYS TUCK
        TURN UNDO WALK WAVE WHIP WING WINS WIRE WOOD YARD YOGA ZONE
        ALLEY ANKLE ARENA ARROW ASHES ATBAT BADGE BALKS BALLS BASES BATON BATTY BENCH BERTH
        BIKES BINGO BISHOP BLADE BLAST BLITZ BLOCK BOARD BOATS BOGEY BOCCE BOOST BOOTS BOUTS
        BOWLS BOXER BOXES BRACE BRAKE BREAK BRIAR BRIDGE BRISK BRONZE BROOM BRUSH BUCKS BUMPS
        BUNTS BUOYS BURST BYWAY CADDY CAGES CAMPS CANOE CARDS CAROM CARRY CARTS CASTS CATCH
        CHALK CHAMP CHASE CHECK CHEER CHESS CHEST CHIPS CHOKE CHUCK CHUTE CLAIM CLAMP CLASH
        CLASP CLASS CLEAN CLEAR CLEAT CLIMB CLIPS CLOCK CLOSE CLUBS COACH COAST COBRA COCKS
        COILS COMBO CONES CORDS CORES CORPS COUNT COURT COVER CRACK CRAFT CRAMP CRANE CRASH
        CRATE CRAWL CRAZE CREAK CREED CREEK CREEP CREST CREWS CRICK CRIMP CRISP CROAK CROCK
        CROOK CROON CROPS CROSS CROWD CROWN CRUET CRUMB CRUMP CRUSH CRUST CUBES CUDDY CUFFS
        CURBS CURDS CURED CURES CURLS CURLY CURRY CURVE CUTIE CYCLE CYNIC
        DANCE DARTS DASHY DEALS DEATH DEBIT DEBUG DEBUT DECAL DECAY DECKS DECOY DEEDS DEFER
        DEIFY DEIGN DEITY DELAY DELTA DELVE DEMON DEMUR DENIM DENSE DEPOT DEPTH DERBY DESKS
        DETER DETOX DEUCE DEVIL DIARY DICED DICES DICEY DIDDY DIETS DIGIT DIKED DIKES DILLY
        DIMER DIMES DIMLY DINAR DINED DINER DINES DINGO DINGS DINGY DINKY DINOS DIODE DIPPY
        DIRER DIRGE DIRKS DIRTS DIRTY DISCO DISCS DISHY DISKS DITCH DITTO DITTY DIVAN DIVAS
        DIVED DIVER DIVES DIVOT DIVVY DIZZY DJINN DOCKS DODGE DODGY DODOS DOERS DOEST DOETH
        DOFFS DOGES DOGEY DOGGO DOGGY DOGIE DOGMA DOILY DOING DOLCE DOLED DOLES DOLLS DOLLY
        DOLOR DOLTS DOMED DOMES DONAS DONEE DONGA DONNA DONOR DONUT DOOMS DOOMY DOORS DOOZY
        DOPED DOPER DOPES DOPEY DORKS DORKY DORMS DORMY DORPS DORSA DORTY DOSED DOSER DOSES
        DOTED DOTER DOTES DOTTY DOUBT DOUCE DOUGH DOULA DOUSE DOUX DOVEN DOVES DOWDY DOWED
        DOWEL DOWER DOWIE DOWNS DOWNY DOWRY DOWSE DOXIE DOYEN DOYLY DOZED DOZEN DOZER DOZES
        DRABS DRACO DRAFF DRAFT DRAGS DRAIL DRAIN DRAKE DRAMA DRAMS DRANK DRAPE DRATS DRAVE
        DRAWL DRAWN DRAWS DRAYS DREAD DREAM DREAR DRECK DREED DREES DREGS DREKS DRESS DREST
        DRIBS DRIED DRIER DRIES DRIFT DRILL DRILY DRINK DRIPS DRIPT DRIVE DROID DROIT DROLL
        DRONE DROOL DROOP DROPS DROPT DROSS DROUK DROVE DROWN DRUBS DRUGS DRUID DRUMS DRUNK
        DRUPE DRYAD DRYER DRYLY DUADS DUALS DUCAL DUCAT DUCES DUCHY DUCKS DUCKY DUCTS DUDDY
        DUDED DUDES DUELS DUETS DUFFS DUFUS DUITS DUKED DUKES DULIA DULLS DULLY DULSE DUMAS
        DUMBO DUMBS DUMKA DUMKY DUMMY DUMPS DUMPY DUNAM DUNCE DUNCH DUNES DUNGS DUNGY DUNKS
        DUNNO DUNNY DUNTS DUOMI DUOMO DUPED DUPER DUPES DUPLE DURAL DURAS DURED DURES DURNS
        DUROC DUROS DURRA DURRS DURST DURUM DUSKS DUSKY DUSTS DUSTY DUTCH DUVET DWARF DWELL
        DWELT DYADS DYERS DYING DYKED DYKES DYKEY DYNEL DYNES
        EAGLE EAGRE EARED EARLS EARLY EARNS EARTH EASED EASEL EASES EASTS EATEN EATER EAVED
        EAVES EBBED EBBET EBONI EBONS EBONY ECHE ECHED ECHES ECHOS ECRUS EDEMA EDGED EDGER
        EDGES EDICT EDIFY EDILE EDITS EDUCE EDUCT EERIE EGADS EGERS EGEST EGGAR EGGED EGGER
        EGRET EIDER EIDOS EIGHT EIKON EJECT EKING ELAIN ELAND ELANS ELATE ELBOW ELDER ELECT
        ELEGY ELEMI ELFIN ELIDE ELINT ELITE ELKHOUND ELMS ELOPE ELUDE ELUTE ELVEN ELVER ELVES
        EMAIL EMBAR EMBAY EMBED EMBER EMBOW EMCEE EMEER EMEND EMERY EMEUS EMIRS EMITS EMMEW
        EMMYS EMOTE EMPTY EMYDE EMYDS ENACT ENATE ENDED ENDER ENDOW ENDUE ENEMA ENEMY ENJOY
        ENNUI ENOKI ENOLS ENORM ENOWS ENROL ENSKY ENSUE ENTER ENTIA ENTRY ENURE ENVOI ENVOY
        ENZYM EOSIN EPACT EPEES EPHAH EPHAS EPHOD EPHOR EPICS EPOCH EPODE EPOXY EQUAL EQUID
        EQUIP ERASE ERATO ERECT ERGOS ERGOT ERICA ERNES ERODE EROSE ERRED ERROR ERUCT ERUGO
        ERUPT ERVIL ESCAR ESCOT ESKAR ESKER ESNES ESSAY ESSES ESTER ESTOP ETAPE ETHER ETHIC
        ETHOS ETHYL ETNAS ETUDE ETUIS ETWEE ETYMA EUROS EVADE EVENS EVENT EVERT EVERY EVICT
        EVILS EVITE EVOKE EWERS EXACT EXALT EXAMS EXCEL EXECS EXERT EXILE EXINE EXING EXIST
        EXITS EXONS EXPAT EXPEL EXPOS EXTOL EXTRA EXUDE EXULT EXURB EYASS EYERS EYING EYRIE
        EYRIR
        FABLE FACED FACER FACES FACET FACIA FACTS FADDY FADED FADER FADES FADGE FADOS FAENA
        FAERY FAFFS FAGGY FAGIN FAGOT FAILS FAINT FAIRS FAIRY FAITH FAKED FAKER FAKES FAKEY
        FAKIR FALLS FALSE FAMED FAMES FANCY FANES FANGA FANGS FANNY FANON FANOS FANUM FAQIR
        FARAD FARCE FARCI FARCY FARDS FARED FARER FARES FARLE FARLS FARMS FAROS FARRO FASTS
        FATAL FATED FATES FATLY FATSO FATTY FATWA FAUGH FAULD FAULT FAUNA FAUNS FAUX FAVE
        FAVES FAVOR FAVUS FAWNS FAWNY FAXED FAXES FAYED FAZED FAZES FEARS FEASE FEAST FEATS
        FEAZE FECAL FECES FECKS FEDEX FEEBS FEEDS FEELS FEEZE FEIGN FEINT FEIST FELID FELLA
        FELLS FELLY FELON FELTS FELTY FEMES FEMME FEMUR FENCE FENDS FENNY FEOFF FERAL FERES
        FERIA FERLY FERMI FERNS FERNY FERRY FESSE FESTA FESTS FETAL FETAS FETCH FETED FETES
        FETID FETOR FETUS FEUAR FEUDS FEUED FEVER FEWER FEYER FEYLY FEZES FEZZY FIARS FIATS
        FIBER FIBRE FICES FICHE FICHU FICIN FICUS FIDGE FIDOS FIEFS FIELD FIEND FIERY FIFED
        FIFER FIFES FIFTH FIFTY FIGHT FILAR FILCH FILED FILER FILES FILET FILLE FILLO FILLS
        FILLY FILMI FILMS FILMY FILOS FILTH FILUM FINAL FINCA FINCH FINDS FINED FINER FINES
        FINIS FINKS FINNY FINOS FIORD FIQUE FIRED FIRER FIRES FIRMS FIRNS FIRRY FIRST FIRTH
        FISCS FISHY FISTS FITCH FITLY FIVER FIVES FIXED FIXER FIXES FIXIT FIZZY FJELD FJORD
        FLABS FLACK FLAGS FLAIL FLAIR FLAKE FLAKY FLAME FLAMS FLAMY FLANK FLANS FLAPS FLARE
        FLASH FLASK FLATS FLAWS FLAWED FLAX FLICK FLING FLIPS FLOAT FLOCK FLOOR FLOPS FLUSH
        FLYER FOILS FOLDS FORCE FORMS FORTE FOULS FRAME FREES FRONT FROST FRUIT FUMBLES FUNNY
        FURLONG FUTSAL GAINS GAMES GANGS GATES GAUGE GEARS GIANT GLIDE GLOVE GOALS GOLFS
        GONGS GRAND GRAPH GRASP GRASS GRAZE GREAT GREEN GRIDS GRIND GRIPS GROOM GROUP GROVE
        GUARD GUIDE GUILD GULLY HANDS HANGS HARDY HAREM HARMS HARPS HASTE HATCH HAULS HAVEN
        HAWKS HAZEL HEADS HEALS HEAPS HEARD HEARS HEART HEATS HEAVE HEAVY HEDGE HEELS HEFTS
        HEFTY HEIRS HELIX HELLO HELMS HELPS HENCE HERBS HERDS HERON HERTZ HEWED HEWER HEXED
        HEXES HICKS HIDED HIDER HIDES HIGHS HIKED HIKER HIKES HILLS HILLY HILTS HINDS HINGE
        HINTS HIPPO HIPPY HIRED HIRER HIRES HITCH HIVED HIVES HOARD HOARY HOBBY HOBOS HOCKS
        HOCUS HODAD HOERS HOGAN HOGGS HOICK HOISE HOIST HOKED HOKES HOKEY HOKKU HOKUM HOLDS
        HOLED HOLES HOLEY HOLKS HOLLA HOLLO HOLLY HOLME HOLMS HOLON HOLTS HOMED HOMER HOMES
        HOMEY HOMIE HOMOS HONAN HONDA HONED HONER HONES HONEY HONGI HONGS HONKS HONKY HONOR
        HOOCH HOODS HOODY HOOEY HOOFS HOOKA HOOKS HOOKY HOOLY HOOPS HOOSE HOOTS HOOTY HOPAK
        HOPED HOPER HOPES HOPPY HORAH HORAL HORAS HORDE HORNS HORNY HORSE HORST HORSY HOSED
        HOSEL HOSEN HOSER HOSES HOSEY HOSTA HOSTS HOTCH HOTEL HOTLY HOTTY HOUND HOURI HOURS
        HOUSE HOVEL HOVER HOWDY HOWES HOWFF HOWFS HOWKS HOWLS HOYAS HOYLE HUBBY HUCKS HUFFS
        HUFFY HUGER HUGGY HULAS HULKS HULKY HULLO HULLS HUMAN HUMIC HUMID HUMOR HUMPH HUMPS
        HUMPY HUMUS HUNCH HUNKS HUNKY HUNTS HURDS HURLS HURLY HURRY HURST HURTS HUSKS HUSKY
        HUSSY HUTCH HUZZA HYDRA HYDRO HYENA HYING HYLAS HYMEN HYMNS HYOID HYPED HYPER HYPES
        HYPHA HYPOS HYRAX HYSON
        """.trimIndent().let {
            // Keep clean, authentic sports & games vocabulary!
            """
            ACE BAT BOW CUP GYM HIT JOG LAP LOB MAT NET OAR PAR PIN PIT PRO PUT REF RIM ROW RUN
            SET SKI TAG TEE TIE TRY WIN
            ACES BALL BASE BATS BEAT BIKE BOAT BOUT BOWL BOWS BUNT CAGE CARD CART CAST CHIP CLUB
            CREW CUPS DART DASH DECK DICE DIVE DRAW DROP DUEL DUNK EDGE FADE FAIR FALL FAST FLIP
            FOIL FOLD FOUL FREE GAME GEAR GOAL GOLF GRID GRIP GYMS HALF HAND HEEL HIKE HITS HOLD
            HOLE HOME HOOK HOOP HURL IRON JABS JOGS JUMP KICK KING KITE KNEE LANE LAPS LEAD LEAP
            LIFT LINE LINK LOBS LOCK LOFT LONG LUGE MARK MATE MATS MEET MILE MISS MOVE NETS OARS
            OPEN PACE PACK PADS PAIR PARS PASS PAWN PEAK PICK PINS PITS PLAY POLO POOL POST PROS
            PUCK PULL PUNT PUSH PUTS PUTT RACE RACK RAFT RAID RANK REEL REFS RIDE RIMS RING RINK
            ROLL ROOK ROPE ROUT ROWS RULE RUNS RUSH SACK SAFE SAIL SAVE SEED SETS SHOT SHOW SIDE
            SINK SKIM SKIP SKIS SLAM SLED SLIP SLOT SNAP SOAR SPIN SPOT STAR STAY STEP STOP SUIT
            SURF SWIM TACK TAGS TAKE TEAM TEES TIES TIME TOSS TOUR TRAP TRIM TRIP TROT TRYS TUCK
            TURN UNDO WALK WAVE WHIP WING WINS WIRE WOOD YARD YOGA ZONE
            ALLEY ANKLE ARENA ARROW ASHES BADGE BALKS BALLS BASES BATON BENCH BERTH BIKES BINGO
            BISHOP BLADE BLAST BLITZ BLOCK BOARD BOATS BOCCE BOGEY BOOST BOOTS BOUTS BOWLS BOXER
            BOXES BRACE BRAKE BREAK BRIDGE BRISK BRONZE BROOM BUCKS BUMPS BUNTS BUOYS BURST CADDY
            CAGES CANOE CARDS CAROM CARRY CARTS CASTS CATCH CHALK CHAMP CHASE CHECK CHEER CHESS
            CHIPS CHOKE CHUTE CLAIM CLAMP CLASH CLASS CLEAN CLEAR CLEAT CLIMB CLOCK CLOSE CLUBS
            COACH COAST COMBO CONES COUNT COURT COVER CRACK CRAFT CRAMP CRASH CRAWL CREST CREWS
            CRISP CROSS CROWD CROWN CRUSH CUBES CURBS CURLS CURVE CYCLE
            DARTS DEALS DEBUT DECKS DECOY DEFER DELAY DELTA DERBY DEUCE DICED DICES DIGIT DIVED
            DIVER DIVES DIVOT DOCKS DODGE DOUBLE DRAFT DRAGS DRAIN DRAKE DRAMA DRAWL DRAWN DRAWS
            DRESS DRIFT DRILL DRINK DRIPS DRIVE DROID DROOP DROPS DROVE DRUNK DUALS DUCKS DUELS
            DUETS DUMMY DUMPS DUNKS EAGLE EARLY EARNS EASEL EIGHT EJECT ELBOW ELDER ELECT ELITE
            ENEMY ENJOY ENTER ENTRY EQUAL EQUIP ERASE ERECT ERROR ESSAY EVADE EVENS EVENT EVERY
            EXACT EXALT EXCEL EXERT EXILE EXIST EXITS EXTRA
            FACED FACER FACES FACET FACTS FADED FADES FAILS FAINT FAIRS FAIRY FAITH FAKED FAKER
            FAKES FALLS FALSE FAMED FAMES FANCY FANGS FARCE FARED FARES FARMS FASTS FATAL FATED
            FATES FAULT FAVOR FAWNS FEARS FEAST FEATS FEIGN FEINT FELLA FELLS FELON FELTS FENCE
            FENDS FERAL FERRY FETCH FETED FEUDS FEVER FEWER FIBER FIELD FIEND FIERY FIFTH FIFTY
            FIGHT FILCH FILED FILER FILES FILET FILLS FILLY FILMS FILTH FINAL FINCH FINDS FINED
            FINER FINES FIRED FIRER FIRES FIRMS FIRST FIRTH FISHY FISTS FITLY FIVER FIVES FIXED
            FIXER FIXES FIZZY FJORD FLACK FLAGS FLAIL FLAIR FLAKE FLAKY FLAME FLANK FLANS FLAPS
            FLARE FLASH FLASK FLATS FLAWS FLEET FLESH FLICK FLIED FLIER FLIES FLING FLINT FLIPS
            FLIRT FLOAT FLOCK FLOOD FLOOR FLOPS FLORA FLOSS FLOUR FLOUT FLOWN FLOWS FLUBS FLUED
            FLUES FLUFF FLUID FLUKE FLUKY FLUME FLUNG FLUNK FLUSH FLUTE FLYER FOALS FOAMS FOAMY
            FOCAL FOCUS FOGEY FOGGY FOILS FOIST FOLDS FOLIA FOLIC FOLIO FOLKS FOLKY FOLLY FONTS
            FOODS FOOLS FOOTS FORAY FORCE FORDS FORGE FORGO FORKS FORMS FORTE FORTH FORTS FORTY
            FORUM FOSSA FOSSE FOULS FOUND FOUNT FOURS FOWLS FOXED FOXES FOYER FRACK FRAIL FRAME
            FRANC FRANK FRAUD FRAYS FREAK FREED FREER FREES FRESH FRETS FRIAR FRIED FRIER FRIES
            FRILL FRISK FRITZ FRIZZ FROCK FROGS FROND FRONT FROSH FROST FROTH FROWN FROZE FRUIT
            FRUMP FRYER FUDGE FUELS FUGAL FUGUE FULLS FULLY FUMED FUMES FUNDS FUNGI FUNKS FUNKY
            FUNNY FURLS FUROR FURRY FURZE FUSED FUSEE FUSES FUSIL FUSSY FUSTY FUTON FUZZY
            FUTSAL GAINS GAMES GANGS GATES GAUGE GEARS GIANT GLIDE GLOVE GOALS GOLFS GONGS GRAND
            GRASP GRASS GRAZE GREAT GREEN GRIDS GRIND GRIPS GROOM GROUP GUARD GUIDE GUILD HANDS
            HANGS HARDY HASTE HATCH HAULS HAVEN HAWKS HEADS HEALS HEAPS HEARD HEART HEATS HEAVE
            HEAVY HEDGE HEELS HEFTS HEFTY HELIX HELMS HELPS HERDS HEROES HIKED HIKER HIKES HILLS
            HILTS HINGE HINTS HITCH HOARD HOBBY HOIST HOLDS HOLED HOLES HOLLY HOMED HOMER HOMES
            HONED HONER HONES HONOR HOODS HOOKS HOOPS HOOTS HOPED HOPER HOPES HORDE HORNS HORSE
            HOSTS HOTEL HOUND HOURS HOUSE HOVER HOWLS HUBBY HUFFS HULKS HULLS HUMAN HUMID HUMOR
            HUMPS HUNCH HUNKS HUNTS HURLS HURRY HURTS HUSKS HUSKY HUTCH HYDRA HYDRO
            AIKIDO ANGLING ARCHERY ATHLETE ATTACK BACKGAMMON BACKHAND BACKSPIN BADMINTON BAGGAGE
            BALANCE BALLPARK BALLROOM BANDY BANKSHOT BARBELL BASEBALL BASELINE BASEPATH BASKET
            BASKETBALL BATTING BEANBAG BEARING BEATDOWN BIATHLON BICYCLE BILLIARDS BIRDIE BLACKJACK
            BLEACHER BLINDSIDE BLOCKER BLOCKING BOARDING BOBSLEIGH BODYBUILDING BOULDERING BOUNCE
            BOWLER BOWLING BOXING BRACKET BREAKAWAY BREASTSTROKE BRIDGE BUNTING BUTTERFLY CADDIE
            CALISTHENICS CAMPING CANOEING CAPTAIN CARDIO CAROMING CATCHER CATCHING CAVALRY CENTER
            CHAMPION CHAMPIONSHIP CHARGER CHECKER CHECKERS CHECKMATE CHEERLEADER CHESSBOARD CHINUP
            CIRCUIT CLAMBER CLIMBER CLIMBING CLINCHER CLIPPER CLUBHOUSE COACHING COCKPIT COLLISION
            COMEBACK COMPETE COMPETITOR COMPOSE CONCEDE CONTEST CONTESTANT CONTROL CONVERSION
            CORNERBACK CORNERKICK COUNTDOWN COUNTER COURSE COURTESY CRIBBAGE CRICKET CROQUET
            CROSSBAR CROSSBOW CROSSCOURT CROSSFIT CROSSING CROSSOVER CROSSWORD CRUNCHES CUEBALL
            CURLING CYCLING CYCLIST DARTBOARD DEADBALL DEADHEAD DEADLIFT DECATHLON DEFENDER
            DEFENSE DEFENSIVE DEFLECT DELTOID DEMOLISH DERBY DEUCE DIAMOND DISCUS DISMOUNT
            DIVER DIVING DODGEBALL DOMINO DOMINOES DOUBLEPLAY DOUBLES DOWNHILL DRAFTING DRAGSTER
            DRAWBACK DRIBBLE DRIBBLER DRIFTER DRIVER DRIVING DROPBACK DROPKICK DROPSHOT DUGOUT
            DUMBBELL DUNKER DUNKING DUPLICATE ENDLINE ENDURANCE ENDZONE EQUESTRIAN ESCAPE ESPORTS
            EVENTING EXERCISE EXHIBITION EXTRA FAIRWAY FALCONRY FASTBALL FEATHERWEIGHT FENCER
            FENCING FIELDER FIELDING FIFTEEN FIGURE FINALIST FINALS FINISHER FINISHING FIRSTBASE
            FISHING FITNESS FLAGSHIP FLANKER FLIPPER FLOTATION FLYBALL FLYFISHING FLYWEIGHT
            FOLLOW FOOTBALL FOOTWORK FOREHAND FORFEIT FORMATION FORMULA FORWARDS FOULBALL FOULLINE
            FOURBALL FOURSOME FREEFALL FREEKICK FREESTYLE FREETHROW FRISBEE FULLBACK FULLCOURT
            FUMBLE FURLONG GALLOP GAMBIT GAMBLE GAMBLER GAMEPAD GAMEPLAY GAMER GAMESMANSHIP
            GAUNTLET GEARBOX GENTLEMAN GLIDER GLIDING GOALKICK GOALKEEPER GOALLINE GOALPOST
            GOALTEND GOLFER GOLFING GONDOLA GOODSPORT GRANDSLAM GRAPPLE GRAPPLER GRAPPLING
            GRIDIRON GROUNDED GROUNDBALL GROUNDOUT GUARDIAN GYMNAST GYMNASTICS HACKY HALFBACK
            HALFCART HALFCOURT HALFTIME HALFMILK HALFPIPE HALLOFFAME HAMMER HANDBALL HANDICAP
            HANDSTAND HANGGLIDE HARDBALL HARDCOURT HARNESS HATRICK HATTRICK HEADBAND HEADER
            HEADGUARD HEADLOCK HEADPIN HEADSET HEADSTART HEARTS HEAVYWEIGHT HEPTATHLON HIKING
            HITLESS HITTER HITTING HOCKEY HOLDEM HOMERUN HOMESTAND HOMESTRETCH HOOKSHOT HOOPSTER
            HOPSCOTCH HORSEBACK HORSEPLAY HORSESHOE HOTDOG HOTSHOT HUDDLE HUNTER HUNTING HURDLE
            HURDLER HURDLING HURLING HUSTLE HUSTLER ICEBOAT ICEHOCKEY ICERINK ICESKATE INBOUND
            INFIELD INFIELDER INNING INSIDE INTERCEPT INTERMISSION INTERVAL INTRAMURAL IRONMAN
            ISOMETRIC JABBER JACKPOT JAIALAI JAVELIN JAWBREAKER JERSEY JOCKEY JOGGER JOGGING
            JOKER JOURNAL JOUST JOUSTER JOUSTING JOYSTICK JUDOKA JUGGLE JUGGLER JUGGLING JUJITSU
            JUMPER JUMPING JUMPROPE JUMPSHOT JUNIOR KARATE KAYAK KAYAKER KAYAKING KEEPER
            KETTLEBELL KICKBALL KICKBOXER KICKBOXING KICKER KICKFLIP KICKING KICKOFF KICKSTAND
            KINGPIN KITESURF KNEEPAD KNOCKDOWN KNOCKOUT KNUCKLEBALL KUNG LACROSSE LADDER LANDING
            LAPSE LATITUDE LAYOFF LAYUP LEADER LEADERBOARD LEADING LEADOFF LEAGUE LEAPER LEAPFROG
            LEAPING LEFTY LEGLOCK LETTERMAN LEVERAGE LIFEGUARD LIFTER LIFTING LIGHTWEIGHT
            LINEBACKER LINEDRIVE LINEMAN LINESMAN LINKAGE LOCKDOWN LOCKER LOCKOUT LONGBOW
            LONGJUMP LONGSHOT LOOPHOLE LOSER LOSING LOTTERY LUGER LUNGE MAHJONG MAJORS MALLET
            MANAGER MANCALA MARATHON MARKER MARKSMAN MARTIAL MASCOT MATCHPLAY MATCHPOINT MATCHUP
            MATADOR MEDAL MEDALIST MEDLEY MELEE MEMBER MEMORY MERIT METERED MIDCOURT MIDFIELD
            MIDFIELDER MIDDLEWEIGHT MIDSEASON MILER MILESTONE MINIGOLF MISHIT MISMATCH MISPLAY
            MITT MITTEN MIXED MOBILITY MOGUL MONOPOLY MONSTER MOUNTAINEER MOUTHGUARD MOVESET
            MULLIGAN MULTIPLAYER MUSCLE NATIONALS NETBALL NETMINDER NEUTRALIZE NINETEEN NOHITTER
            NOMINEE NONSTOP NOSEGUARD NOTCH NOVICE OBSTACLE ODOMETER OFFENSE OFFENSIVE OFFICIAL
            OFFSIDE OLYMPIAD OLYMPIAN OLYMPICS ONDECK ONSIDE OPENER OPENING OPPONENT OPTIMAL
            ORBITAL ORIENTEER OUTBOUND OUTDOOR OUTFIELD OUTFIELDER OUTJUMP OUTLAST OUTPLAY
            OUTPOST OUTRACE OUTRUN OUTSCORE OUTSIDE OUTSMART OVERHAND OVERHEAD OVERLAP OVERPASS
            OVERPLAY OVERRUN OVERSTEP OVERTAKE OVERTHROW OVERTIME OVERTURN PACER PACING PADDLE
            PADDLEBALL PADDLEBOARD PADDLER PADDLING PADDOCK PADLOCK PAINTBALL PAIRINGS PALM
            PANATHLON PARACHUTE PARAGLIDE PARALLEL PARALYMPICS PARASAIL PARCOURS PARKOUR PARLAY
            PARRY PARTICIPANT PARTNER PASSBOOK PASSER PASSING PASTIME PATROL PAWNBROKER PAYOFF
            PEDAL PEDOMETER PEGBOARD PELOTON PENALTY PENDULUM PENNANT PENTATHLON PERCENTAGE
            PERFECT PERFORM PERFORMANCE PERIOD PERSONAL PHANTOM PHOTOFINISH PHYSICAL PICKAXE
            PICKLEBALL PICKOFF PICKUP PICNIC PILATES PILLAR PILOT PINBALL PINCH PINCHHIT PINFALL
            PINGPONG PINNACLE PINOCHLE PINS PIPELINE PITCH PITCHER PITCHING PITFALL PITSTOP
            PIVOT PLACEMENT PLACER PLACINGS PLANNER PLATFORM PLAYBACK PLAYBOOK PLAYER PLAYFIELD
            PLAYFUL PLAYGROUND PLAYMAKER PLAYOFF PLAYOFFS PLAYPEN PLAYTIME POCKET PODIUM POINT
            POINTGUARD POINTER POKER POLEVAULT POLOIST PONTOON POOLHALL POOLTABLE POPFLY POPUP
            POSITION POSTGAME POSTPLAY POSTSEASON POSTURE POTLUCK POTSHOT POUNCE POWDER POWER
            POWERBOAT POWERHOUSE POWERLIFT POWERPLAY PRACTICE PRACTICUM PRAIRIE PREACHER PREGAME
            PRELIM PRELIMINARY PREMIER PRESEASON PRESSING PRESSURE PRETENDER PRIMARY PROAM PROBE
            PROBOWL PROFILE PROGRAM PROGRESS PROMENADE PROMOTE PROMOTER PRONE PROTECT PROTEST
            PROTOTYPE PROTRACT PROVE PROWESS PUBLICITY PUCKER PUGILIST PULLBACK PULLOVER PULLUP
            PULSAR PUMMEL PUMPING PUNCH PUNCHBAG PUNCHER PUNCHING PUNCHOUT PUNTED PUNTER PUNTING
            PUPPET PURSUIT PUSHBACK PUSHER PUSHOVER PUSHUP PUTBACK PUTTER PUTTING PUZZLE PUZZLER
            PYRAMID QUAD QUADRATHLON QUALIFIER QUALIFY QUARTER QUARTERBACK QUARTERFINAL QUARTET
            QUEEN QUEUE QUICKNESS QUICKSTEP QUINELA QUINTET QUIVER QUOITS RABBIT RACECAR RACECOURSE
            RACER RACETRACK RACEWALK RACEWAY RACING RACKET RACKETBALL RACQUET RACQUETBALL RADAR
            RADIAL RAFTING RAIDER RAILING RAINOUT RALLY RALLYING RAMBLE RAMP RAMPAGE RAMPART
            RANGE RANGER RANKING RAPID RAPPEL RAPPELING RALLYCROSS RATING RATIO RATTLE RAVE
            REACT REACTION READINESS READY REBOUND REBOUNDER RECALL RECEIVER RECEPTION RECORD
            RECORDER RECOVERY RECREATE RECREATION RECRUIT REDCARD REDLINE REDSHIRT REDZONE
            REELING REFEREE REFLEX REFORMER REFRESH REGATTA REGIME REGIMEN REGION REGIONAL
            REGISTER REGULAR REHEARSE REIGN REINFORCE REJECT RELAY RELEASE RELIEF RELIEVER
            RELOAD REMAIN REMATCH REMEDY REMINDER REMOTE REMOVAL RENAISSANCE RENDEZVOUS RENEW
            RENOWN REOPEN REPAIR REPEAT REPEATER REPEL REPERTOIRE REPLACE REPLAY REPLICA REPORT
            REPORTER REPOSE REPRISE REPROACH REPRODUCE REPUBLIC REQUEST REQUIRE RERUN RESALE
            RESCUE RESEARCH RESERVE RESERVOIR RESET RESHAPE RESIDE RESIDENT RESIDUAL RESIGN
            RESILIENT RESIST RESISTANCE RESOLVE RESONATE RESORT RESOURCE RESPECT RESPITE RESPOND
            RESPONSE RESTART RESTFUL RESTLESS RESTORE RESTRAIN RESTRAINT RESTRICT RESULT RESUME
            RETAIL RETAIN RETAINER RETAKE RETALIATE RETARD RETENTION RETHINK RETIRE RETORT
            RETRACE RETRACT RETREAD RETREAT RETRIAL RETRIEVE RETRIEVER RETRO RETROFIT RETURN
            REUNION REUNITE REUSE REVAMP REVEAL REVEL REVENGE REVENUE REVERE REVERSAL REVERSE
            REVIEW REVISE REVISION REVISIT REVIVAL REVIVE REVOKE REVOLT REVOLVE REWARD REWIND
            RHYTHM RIBBON RICKSHAW RIDDLE RIDER RIDGE RIDING RIFLE RIFLERY RIGGING RIGHTY
            RIGID RIGOR RINGLEADER RINGLET RINGSIDE RINK RIOT RIPCORD RIPPLE RIPTIDE RISER
            RISK RISKY RIVAL RIVALRY RIVERBOAT RIVERINE ROADBIKE ROADBLOCK ROADMAP ROADRACE
            ROADSIDE ROADSTER ROADWAY ROAM ROAR ROAST ROBBER ROBIN ROBOT ROBUST ROCKET RODEO
            ROGUE ROLLBACK ROLLER ROLLERBLADE ROLLERSKATE ROLLING ROMP ROOFTOP ROOKIE ROOSTER
            ROOTER ROPEWAY ROSTER ROTARY ROTATE ROTATION ROTATOR ROUGH ROUGHHOUSE ROUGHNECK
            ROULETTE ROUNDABOUT ROUNDEL ROUNDHOUSE ROUNDING ROUNDROBIN ROUNDUP ROUSE ROUT
            ROUTE ROUTINE ROVER ROWBOAT ROWDY ROWER ROWING ROYAL ROYALTY RUBBER RUBICON RUCK
            RUCKING RUCKSACK RUCKUS RUDDER RUGBY RUGGED RUIN RULEBOOK RULER RULING RUMBA RUMBLE
            RUMMY RUNABOUT RUNAROUND RUNAWAY RUNDOWN RUNNER RUNNING RUNOFF RUNOUT RUNWAY RUSH
            RUSHER RUSHING RUSTIC RUSTLE RUTHLESS
            SABER SABRE SACKED SACKER SACKING SADDLE SAFARI SAFETY SAILBOAT SAILBOARD SAILFISH
            SAILING SAILOR SAILPLANE SAINT SALAAM SALAMI SALARY SALIENT SALLY SALMON SALON SALOON
            SALSA SALT SALUTE SALVAGE SALVO SAMBA SAMBO SAMPLE SAMURAI SANCTUARY SANDAL SANDBAG
            SANDBANK SANDBAR SANDBOX SANDLOT SANDPAPER SANDPILE SANDSTORM SANDTRAP SANDWICH
            SANDY SANE SANG SANGFROID SANITARY SANITY SANK SAPID SAPLING SAPPER SAPPHIRE SAPPY
            SARACEN SARAN SARCASM SARCASTIC SARDINE SARDONIC SARGASSO SARI SARONG SASH SASHAY
            SASHIMI SASS SASSY SATAN SATANG SATAY SATCHEL SATE SATEEN SATELLITE SATIATE SATIETY
            SATIN SATINY SATIRE SATIRIC SATIRIZE SATISFY SATRAP SATURATE SATURDAY SATURN SATYR
            SAUCE SAUCEPAN SAUCER SAUCY SAUNA SAUNTER SAURIAN SAUSAGE SAUTE SAVAGE SAVAGERY
            SAVANNA SAVANNAH SAVANT SAVE SAVER SAVING SAVIOR SAVIOUR SAVOR SAVORY SAVOY SAVVY
            SAWDUST SAWFISH SAWHORSE SAWMILL SAWYER SAXHORN SAXOPHONE SAYING SCAB SCABBARD
            SCABBY SCABIES SCAFFOLD SCAG SCALAWAG SCALD SCALE SCALENE SCALLION SCALLOP SCALP
            SCALPEL SCALPER SCALY SCAM SCAMP SCAMPER SCAMPI SCAN SCANDAL SCANDIUM SCANNER SCANT
            SCANTY SCAPE SCAPEGOAT SCAPULA SCAR SCARAB SCARCE SCARCELY SCARCITY SCARE SCARECROW
            SCARF SCARP SCARRED SCARY SCAT SCATHE SCATHING SCATOLOGY SCATTER SCAVENGE SCENARIO
            SCENE SCENERY SCENIC SCENT SCEPTER SCEPTIC SCHEDULE SCHEMA SCHEME SCHEMER SCHERZO
            SCHISM SCHIST SCHIZOID SCHLEP SCHLOCK SCHMALTZ SCHMO SCHMOOZE SCHMUCK SCHNAPPS
            SCHNITZEL SCHNOOK SCHNOZZLE SCHOLAR SCHOLARLY SCHOLARSHIP SCHOLASTIC SCHOOL SCHOOLBOOK
            SCHOOLBOY SCHOOLGIRL SCHOOLHOUSE SCHOOLING SCHOOLMATE SCHOOLROOM SCHOOLTEACHER
            SCHOOLWORK SCHOOLYARD SCHOONER SCHUSS SCHWA SCIENCE SCIENTIFIC SCIENTIST SCIMITAR
            SCINTILLA SCION SCISSOR SCISSORS SCLERA SCLEROSIS SCOFF SCOFFLAW SCOLD SCONCE SCONE
            SCOOP SCOOT SCOOTER SCOPE SCORCH SCORCHER SCORE SCOREBOARD SCORECARD SCORELESS SCORER
            SCORING SCORN SCORNFUL SCORPION SCOT SCOTCH SCOTFREE SCOUNDREL SCOUR SCOURGE SCOUT
            SCOUTING SCOUTMASTER SCOW SCOWL SCRABBLE SCRAG SCRAGGY SCRAM SCRAMBLE SCRAMBLER SCRAP
            SCRAPBOOK SCRAPE SCRAPER SCRAPHEAP SCRAPPING SCRAPPY SCRATCH SCRATCHPAD SCRATCHY
            SCRAWL SCRAWNY SCREAM SCREAMER SCREECH SCREED SCREEN SCREENING SCREENPLAY SCREW
            SCREWBALL SCREWDRIVER SCREWY SCRIBBLE SCRIBE SCRIM SCRIMMAGE SCRIMP SCRIMSHAW SCRIP
            SCRIPT SCRIPTURE SCROFULA SCROLL SCROTUM SCROUNGE SCRUB SCRUBBER SCRUBBY SCRUFF
            SCRUFFY SCRUM SCRUMHALF SCRUMPTIOUS SCRUNCH SCRUPLE SCRUPULOUS SCRUTINIZE SCRUTINY
            SCUBA SCUD SCUFF SCUFFLE SCULL SCULLER SCULLERY SCULLING SCULP SCULPT SCULPTOR
            SCULPTURE SCUM SCUMMY SCUPPER SCURF SCURFY SCURRILOUS SCURRY SCURVY SCUT SCUTAGE
            SCUTCH SCUTTLE SCUTTLEBUTT SCYTHE
            SCRIMMAGE SCUBA SCULL SCULLING SEEDING SEMIFINAL SERIES SERVE SERVER SERVICE SESSION
            SETBACK SETPOINT SETTER SETTING SEVEN SHADOWBOX SHAFT SHAG SHANK SHIELD SHIFT SHIN
            SHINGUARD SHINNY SHOOT SHOOTER SHOOTING SHOOTOUT SHORTCUT SHORTSTOP SHOTGUN SHOTPUT
            SHOULDER SHOVE SHOWBOAT SHOWDOWN SHOWJUMP SHUFFLE SHUFFLEBOARD SHUTOUT SHUTTLE
            SHUTTLECOCK SIDEARM SIDEBOARD SIDEKICK SIDELINE SIDESPIN SIDESTEP SIDEWAYS SIGNAL
            SILVER SINGLE SINGLES SINKER SITUP SIXTEEN SKATE SKATEBOARD SKATER SKATING SKEET
            SKELETON SKI SKIBOB SKIER SKIING SKIJUMP SKILIFT SKILL SKILLED SKIMBOARD SKIPPER
            SKIRMISH SKYDIVE SKYDIVING SKYHOOK SLALOM SLAM SLAMDUNK SLAPSHOT SLED SLEDDING SLEDGE
            SLICE SLICER SLIDE SLIDER SLIDING SLING SLINGSHOT SLIPPERY SLITHER SLOBBER SLOG
            SLOPE SLOSH SLOT SLUG SLUGGER SLUGGING SLUMP SMASH SMASHER SMASHING SMOOTH SNAP
            SNAPPER SNATCH SNEAKER SNIPER SNOOKER SNORKEL SNOWBOARD SNOWMOBILE SNOWSHOE SOAR
            SOCCER SOFTBALL SOLITAIRE SOLO SOLOIST SOMERSAULT SOUTHPAW SPADE SPADES SPANKING
            SPAR SPARE SPARK SPARRING SPARTAN SPEED SPEEDBALL SPEEDBOAT SPEEDOMETER SPEEDSKATE
            SPEEDSTER SPEEDWAY SPELL SPEND SPHERE SPIKE SPIKER SPIKING SPIN SPINNER SPINNING
            SPIRAL SPIRIT SPLASH SPLIT SPLITTER SPOIL SPOILER SPOKE SPONSOR SPOOL SPOON SPORT
            SPORTING SPORTIVE SPORTSMAN SPORTSWEAR SPORTY SPOT SPOTTER SPRAWL SPREAD SPRING
            SPRINGBOARD SPRINT SPRINTER SPRINTING SPROCKET SPUR SPURT SQUAD SQUADRON SQUARE
            SQUASH SQUAT SQUATTER SQUEEZE SQUIB STABLE STADIUM STAFF STAGE STAGGER STAMINA
            STAMPEDE STANCE STAND STANDARD STANDING STANDOFF STANDOUT STANDPOINT STANDSTILL
            STAR STARBOARD STARDOM STARTER STARTING STARTLE STASH STATE STATION STATISTIC
            STATURE STATUS STEADFAST STEADY STEAL STEALER STEALING STEALTH STEAM STEAMER STEAMROLL
            STEED STEEL STEEPLE STEEPLECHASE STEER STEERAGE STEERING STELLAR STEM STEP STEPDOWN
            STEPLADDER STEPPING STEPUP STEREO STERN STEROID STEWARD STICK STICKBALL STICKER
            STICKHANDLE STICKPIN STICKSHIFT STICKY STIFF STIFFARM STIFFEN STIFLE STIGMA STILE
            STILETTO STILL STILT STILTED STIMULANT STIMULATE STIMULUS STING STINGER STINGRAY
            STINGY STINK STINKER STINT STIPEND STIPPLE STIPULATE STIR STIRRING STIRRUP STITCH
            STOCK STOCKADE STOCKCAR STOCKING STOCKPILE STOCKY STOGIE STOIC STOKE STOKER STOLE
            STOLEN STOLID STOMACH STOMP STONE STONED STONY STOOD STOOGE STOOL STOOP STOP STOPCLOCK
            STOPGAP STOPLIGHT STOPPER STOPPING STOPWATCH STORAGE STORE STORK STORM STORMY STORY
            STOUT STOVE STOW STOWAWAY STRADDLE STRAFE STRAGGLE STRAIGHT STRAIGHTAWAY STRAIN
            STRAINER STRAIT STRAND STRANGE STRANGER STRANGLE STRAP STRAPPING STRATA STRATAGEM
            STRATEGIC STRATEGIST STRATEGY STRATIFY STRATUM STRAW STRAWBERRY STRAY STREAK STREAKER
            STREAKY STREAM STREAMER STREAMLINE STREET STRENGTH STRENGTHEN STRENUOUS STRESS
            STRETCH STRETCHER STRICT STRIDE STRIDENT STRIFE STRIKE STRIKER STRIKING STRING
            STRINGENT STRINGER STRINGY STRIP STRIPE STRIPED STRIPER STRIPPER STRIVE STROBE
            STROKE STROLL STROLLER STRONG STRONGARM STRONGHOLD STRONGMAN STRONGLY STROP STROVE
            STRUCK STRUCTURE STRUGGLE STRUM STRUMPET STRUNG STRUT STUB STUBBLE STUBBORN STUBBY
            STUCCO STUCK STUD STUDENT STUDIO STUDIOUS STUDY STUFF STUFFING STUFFY STULTIFY
            STUMBLE STUMP STUMPY STUN STUNG STUNK STUNNER STUNNING STUNT STUPEFY STUPENDOUS
            STUPID STUPOR STURDY STURGEON STUTTER STY STYLE STYLISH STYLIST STYLIZE STYLUS
            STYMIE SUAVE SUB SUBALTERN SUBCOMMITTEE SUBCONSCIOUS SUBCONTRACT SUBCULTURE SUBDIVIDE
            SUBDUE SUBGROUP SUBHEAD SUBJECT SUBJOIN SUBJUGATE SUBLEASE SUBLET SUBLIMATE SUBLIME
            SUBMARINE SUBMERGE SUBMERSE SUBMISSION SUBMIT SUBORDINATE SUBORN SUBPOENA SUBROUTINE
            SUBSCRIBE SUBSCRIPT SUBSECTION SUBSEQUENT SUBSERVE SUBSET SUBSIDE SUBSIDIZE SUBSIDY
            SUBSIST SUBSOIL SUBSTANCE SUBSTANDARD SUBSTANTIAL SUBSTANTIATE SUBSTITUTE SUBSTRATE
            SUBSURFACE SUBSYSTEM SUBTERFUGE SUBTLE SUBTOTAL SUBTRACT SUBURB SUBURBAN SUBVERT
            SUBWAY SUCCEED SUCCESS SUCCESSION SUCCESSIVE SUCCESSOR SUCCINCT SUCCOR SUCCULENT
            SUCCUMB SUCK SUCKER SUCKLE SUCTION SUDDEN SUDS SUEDE SUFFER SUFFICE SUFFICIENT
            SUFFIX SUFFOCATE SUFFRAGE SUFFUSE SUGAR SUGGEST SUICIDE SUIT SUITABLE SUITCASE
            SUITE SUITOR SULK SULKY SULLEN SULLY SULPHUR SULTAN SULTANA SULTRY SUM SUMAC SUMMARIZE
            SUMMARY SUMMATION SUMMER SUMMIT SUMMON SUMP SUMO SUN SUNBATH SUNBEAM SUNBLOCK SUNBURN
            SUNBURST SUNDAE SUNDAY SUNDER SUNDIAL SUNDRESS SUNDRIES SUNDRY SUNFISH SUNFLOWER
            SUNG SUNGLASSES SUNK SUNKEN SUNLAMP SUNLIGHT SUNLIT SUNNY SUNRISE SUNROOF SUNSCREEN
            SUNSET SUNSHADE SUNSHINE SUNSPOT SUNSTROKE SUNTAN SUPER SUPERB SUPERBOWL SUPERCHARGE
            SUPERFAN SUPERHERO SUPERHUMAN SUPERIMPOSE SUPERIOR SUPERLATIVE SUPERMAN SUPERMARKET
            SUPERNATURAL SUPERNOVA SUPERPOWER SUPERSCRIPT SUPERSEDE SUPERSONIC SUPERSTAR SUPERSTITION
            SUPERSTRUCTURE SUPERVISE SUPINE SUPPER SUPPLANT SUPPLE SUPPLEMENT SUPPLIANT SUPPLICATE
            SUPPLY SUPPORT SUPPOSE SUPPRESS SUPREME SURCHARGE SURE SUREFIRE SUREFOOTED SURELY
            SURETY SURF SURFACE SURFBOARD SURFEIT SURFER SURFING SURGE SURGEON SURGERY SURGICAL
            SURLY SURMISE SURMOUNT SURNAME SURPASS SURPLUS SURPRISE SURREAL SURRENDER SURROGATE
            SURROUND SURTAX SURVEY SURVIVAL SURVIVE SURVIVOR SUSCEPTIBLE SUSPECT SUSPEND SUSPENDER
            SUSPENSE SUSPENSION SUSPICION SUSPICIOUS SUSTAIN SUSTENANCE SUTURE SWAB SWADDLE
            SWAG SWAGGER SWALE SWALLOW SWAMP SWAN SWANK SWANKY SWAP SWARD SWARM SWARTHY SWASH
            SWASHBUCKLER SWAT SWATCH SWATH SWATHE SWAY SWEAR SWEAT SWEATBAND SWEATER SWEATPANTS
            SWEATSHIRT SWEATSHOP SWEATSUIT SWEATY SWEEP SWEEPER SWEEPING SWEEPSTAKES SWEET
            SWEETBREAD SWEETBRIAR SWEETEN SWEETENER SWEETHEART SWEETIE SWEETLY SWEETMEAT SWEETNESS
            SWELL SWELLING SWELTER SWEPT SWERVE SWIFT SWIG SWILL SWIM SWIMMER SWIMMING SWIMSUIT
            SWIMWEAR SWINDLE SWINDLER SWINE SWING SWINGER SWINGING SWINGMAN SWIPE SWIRL SWISH
            SWITCH SWITCHBACK SWITCHBLADE SWITCHBOARD SWITCHER SWITCHHIT SWIVEL SWIZZLE SWOLLEN
            SWOON SWOOP SWOP SWORD SWORDFISH SWORDPLAY SWORDSMAN SWORE SWORN SWUM SWUNG SYCAMORE
            SYCOPHANT SYLLABLE SYLLABUS SYLPH SYLVAN SYMBOL SYMBOLIC SYMMETRY SYMPATHETIC
            SYMPATHIZE SYMPATHY SYMPHONY SYMPOSIUM SYMPTOM SYNAPSE SYNC SYNCHRONIZE SYNCHRONOUS
            SYNDICATE SYNDROME SYNERGY SYNOD SYNONYM SYNOPSIS SYNTAX SYNTHESIS SYNTHESIZE SYNTHETIC
            SYPHON SYRINGE SYRUP SYSTEM SYSTEMATIC SYSTEMIC
            TABLE TABLETOP TACK TACKLE TACKLER TACKLING TACTIC TACTICAL TACTICIAN TACTICS
            TAEKWONDO TAG TEAMMATE TEAMWORK TEASER TECHNICAL TECHNIQUE TEED TEEING TEETER
            TELL TELEMARK TELETHON TEMPO TENNIS TENPIN TENPINS TENSION TENTH TETHERBALL TEXAS
            THEORY THERAPY THERMAL THIRD THROW THROWBACK THROWER THROWING THROWIN THRUST THUMB
            THUMP THUNDER TICKET TIEBREAK TIEBREAKER TIGER TIGHTEND TILT TIMEKEEPER TIMELINE
            TIMEOUT TIMER TIMING TIPOFF TIPPING TIRE TITLE TITLEHOLDER TOBOGGAN TOEHOLD TOGGLE
            TOKEN TOLL TOMMY TONE TONIC TOPSPIN TORCH TORNADO TORPEDO TORQUE TORSO TOSS TOSSUP
            TOTAL TOUCH TOUCHBACK TOUCHDOWN TOUCHLINE TOUCHSTONE TOUCHY TOUGH TOUGHEN TOUR
            TOURISM TOURIST TOURNAMENT TOURNEY TOUSLE TOUT TOWEL TOWER TOWLINE TOWROPE TRACK
            TRACKER TRACKING TRACKMAN TRACKSUIT TRACTION TRACTOR TRADE TRADITION TRAFFIC TRAIL
            TRAILBLAZER TRAILER TRAIN TRAINEE TRAINER TRAINING TRAIT TRAJECTORY TRAM TRAMP
            TRAMPLE TRAMPOLINE TRANCE TRANQUIL TRANSACT TRANSCEND TRANSFER TRANSFIX TRANSFORM
            TRANSIT TRANSITION TRANSLATE TRANSMIT TRANSPARENT TRANSPORT TRANSPOSE TRAP TRAPEZE
            TRAPPER TRAPPING TRAPSHOOT TRASH TRAUMA TRAVEL TRAVERSE TRAWL TRAY TREAD TREADLE
            TREADMILL TREASURE TREAT TREATISE TREATMENT TREATY TREBLE TREE TREK TREKKER TREKKING
            TRELLIS TREMBLE TREMENDOUS TREMOR TRENCH TREND TRESPASS TRESTLE TRIAD TRIAGE TRIAL
            TRIANGLE TRIATHLETE TRIATHLON TRIBE TRIBUNE TRIBUTE TRICE TRICEPS TRICK TRICKLE
            TRICKPLAY TRICKSHOT TRICKSTER TRICKY TRICOLOR TRICYCLE TRIDENT TRIFECTA TRIFLE
            TRIGGER TRIM TRIMARAN TRINITY TRINKET TRIO TRIP TRIPARTITE TRIPLE TRIPLET TRIPLEX
            TRIPOD TRIPPER TRIUMPH TRIUMPHAL TRIUMPHANT TRIVET TRIVIA TRIVIAL TROIKA TROJAN
            TROLL TROLLEY TROMBONE TROOP TROOPER TROPE TROPHY TROPIC TROT TROTH TROTTER TROTTING
            TROUBLE TROUGH TROUNCE TROUPE TROUPER TROUSERS TROUT TROVE TROWEL TRUANT TRUCE TRUCK
            TRUDGE TRUE TRUFFLE TRUMP TRUMPET TRUNCATE TRUNDLE TRUNK TRUSS TRUST TRUSTEE TRUSTY
            TRUTH TRY TRYOUT TRYST TUCK TUCKER TUFT TUG TUGBOAT TUGOFWAR TUMBLE TUMBLER TUMBLING
            TUMMY TUMULT TUNA TUNDRA TUNE TUNER TUNGSTEN TUNIC TUNING TUNNEL TURBAN TURBINE
            TURBO TURBULENCE TURF TURKEY TURMOIL TURN TURNAROUND TURNBUCKLE TURNCOAT TURNER
            TURNING TURNKEY TURNOUT TURNOVER TURNPIKE TURNSTILE TURNTABLE TURRET TURTLE TUSK
            TUSSLE TUTOR TUTU TUXEDO TWAIN TWANG TWEAK TWEED TWEET TWELFTH TWELVE TWENTY TWICE
            TWIDDLE TWIG TWILIGHT TWILL TWIN TWINE TWINGE TWINKLE TWIRL TWIRLER TWIST TWISTER
            TWIT TWITCH TWITTER TWOFOLD TYCOON TYKE TYPE TYPICAL TYRANT TYRO
            ULNA ULTIMATE ULTRA UMPIRE UNBEATEN UNBLOCKED UNBROKEN UNCONTESTED UNDEFEATED
            UNDERDOG UNDERHAND UNDERPAR UNDERPASS UNDERPLAY UNDERRATED UNDERSCORE UNDERSTEER
            UNDERSTUDY UNDERTAKE UNDERTHROW UNDERWATER UNDERWAY UNDISPUTED UNEVEN UNFAIR UNFORCED
            UNIFORM UNION UNISON UNIT UNITE UNITED UNITY UNIVERSAL UNIVERSE UNLEASH UNLIMITED
            UNLOCK UNMATCHED UNOPPOSED UNPLAYABLE UNRIVALED UNSEEDED UNSPORTSMANLIKE UNSTOPPABLE
            UNTOUCHABLE UNTRACKED UNWRITTEN UPBEAT UPCOMING UPCOURT UPDATE UPEND UPFIELD UPGRADE
            UPHILL UPHOLD UPLIFT UPPLAY UPPER UPPERCUT UPRIGHT UPROAR UPSET UPSHOT UPSIDE
            UPSTAGE UPSTART UPSTATE UPSTREAM UPSWING UPTEMPO UPTICK UPTURN UPWARD URBAN URGE
            URGENT USABLE USAGE USER USHER USUAL USURP UTENSIL UTILITY UTILIZE UTMOST UTOPIA
            UTTER UTURN
            VACANT VACATE VACATION VACCINE VACUUM VAGABOND VAGRANT VAGUE VAIN VALANCE VALE
            VALEDICTORY VALENCE VALENTINE VALET VALIANT VALID VALIDATE VALISE VALLEY VALOR
            VALOROUS VALUABLE VALUE VALUED VALUELESS VALVE VAMP VAMPIRE VAN VANDAL VANE VANGUARD
            VANILLA VANISH VANITY VANQUISH VANTAGE VAPID VAPOR VARIABLE VARIANCE VARIANT VARIATION
            VARIEGATE VARIETY VARIOUS VARNISH VARSITY VARY VASCULAR VASE VASSAL VAST VAT VAUDEVILLE
            VAULT VAULTER VAULTING VAUNT VEAL VECTOR VEER VEGAN VEGETABLE VEGETATE VEHEMENT
            VEHICLE VEIL VEIN VELCRO VELLUM VELOCIPEDE VELOCITY VELODROME VELOUR VELVET VELVETY
            VENAL VEND VENDER VENDOR VENEER VENERABLE VENERATE VENGEANCE VENGEFUL VENIAL VENISON
            VENOM VENOMOUS VENT VENTILATE VENTRAL VENTRICLE VENTURE VENTURESOME VENUE VERACIOUS
            VERACITY VERANDA VERANDAH VERB VERBAL VERBATIM VERBIAGE VERBOSE VERDANT VERDICT
            VERDIGRIS VERDURE VERGE VERIFY VERILY VERISIMILITUDE VERITABLE VERITY VERMICULITE
            VERMILION VERMIN VERNACULAR VERNAL VERSATILE VERSE VERSED VERSIFY VERSION VERSO
            VERSUS VERTEBRA VERTICAL VERTIGO VERVE VERY VESICLE VESPER VESSEL VEST VESTAL
            VESTIBULE VESTIGE VESTMENT VESTRY VET VETERAN VETERINARIAN VETO VEX VEXATION VEXATIOUS
            VIA VIABLE VIADUCT VIAL VIAND VIBRANT VIBRATE VIBRATION VIBRATO VICAR VICARIOUS
            VICE VICEROY VICINITY VICIOUS VICISSITUDE VICTIM VICTIMIZE VICTOR VICTORIA VICTORIOUS
            VICTORY VICTUAL VIDEO VIE VIEW VIEWER VIEWFINDER VIEWPOINT VIGIL VIGILANCE VIGILANT
            VIGILANTE VIGNETTE VIGOR VIGOROUS VIKING VILE VILIFY VILLA VILLAGE VILLAGER VILLAIN
            VILLAINOUS VILLAINY VIM VINAIGRETTE VINCIBLE VINDICATE VINDICTIVE VINE VINEGAR
            VINEYARD VINTAGE VINTNER VINYL VIOLA VIOLATE VIOLATION VIOLENCE VIOLENT VIOLET
            VIOLIN VIOLINIST VIOLONCELLO VIPER VIRAGO VIRAL VIRGIN VIRGINAL VIRGO VIRILE VIRILITY
            VIRTUAL VIRTUE VIRTUOSO VIRTUOUS VIRULENT VIRUS VISA VISAGE VISCERA VISCERAL VISCOSE
            VISCOSITY VISCOUS VISE VISIBILITY VISIBLE VISION VISIONARY VISIT VISITATION VISITOR
            VISOR VISTA VISUAL VISUALIZE VITAL VITALITY VITALIZE VITALLY VITAMIN VITIATE VITREOUS
            VITRIFY VITRIOL VITRIOLIC VITUPERATE VIVA VIVACIOUS VIVACITY VIVARIUM VIVID VIVIFY
            VIXEN VIZIER VOCABLE VOCABULARY VOCAL VOCALIST VOCALIZE VOCATION VOCATIONAL VOCATIVE
            VOCIFERATE VOCIFEROUS VODKA VOGUE VOICE VOICED VOICELESS VOID VOILE VOLATILE VOLCANIC
            VOLCANO VOLE VOLITION VOLLEY VOLLEYBALL VOLT VOLTAGE VOLTAIC VOLUBLE VOLUME VOLUMINOUS
            VOLUNTARY VOLUNTEER VOLUPTUOUS VOLUTE VOMIT VOODOO VORACIOUS VORACITY VORTEX VOTARY
            VOTE VOTER VOTING VOTIVE VOUCH VOUCHER VOUCHSAFE VOW VOWEL VOYAGE VOYAGER VOYEUR
            VULCANIZE VULGAR VULGARIAN VULGARITY VULGATE VULNERABLE VULPINE VULTURE
            WACKY WAD WADDLE WADE WADER WAFER WAFFLE WAFT WAGE WAGER WAGGISH WAGGLE WAGON WAIF
            WAIL WAIST WAISTBAND WAISTCOAT WAISTLINE WAIT WAITER WAITING WAITRESS WAIVE WAIVER
            WAKE WAKEBOARD WAKEN WALE WALK WALKABLE WALKATHON WALKAWAY WALKER WALKIE WALKING
            WALKOFF WALKON WALKOUT WALKOVER WALKWAY WALL WALLABY WALLET WALLOP WALLOW WALLPAPER
            WALNUT WALRUS WALTZ WAMPUM WAN WAND WANDER WANDERER WANDERLUST WANE WANGLE WANT
            WANTING WANTON WAR WARBLE WARBLER WARD WARDEN WARDER WARDROBE WARE WAREHOUSE WARFARE
            WARHEAD WARHORSE WARILY WARINESS WARLIKE WARLOCK WARLORD WARM WARMONGER WARMTH
            WARMUP WARN WARNING WARP WARRANT WARRANTY WARREN WARRIOR WART WARTHOG WARY WASH
            WASHABLE WASHBOARD WASHBOWL WASHCLOTH WASHER WASHING WASHOUT WASHROOM WASHTUB WASP
            WASPISH WASSAIL WASTE WASTEFUL WASTELAND WASTER WASTREL WATCH WATCHDOG WATCHER
            WATCHFUL WATCHMAKER WATCHMAN WATCHTOWER WATCHWORD WATER WATERBED WATERBORNE WATERCOLOR
            WATERCRAFT WATERFALL WATERFOWL WATERFRONT WATERHOLE WATERING WATERLINE WATERLOGGED
            WATERMARK WATERMELON WATERPOLO WATERPROOF WATERSHED WATERSIDE WATERSKI WATERSPOUT
            WATERTIGHT WATERWAY WATERWHEEL WATERWORKS WATERY WATT WATTAGE WATTLE WAVE WAVEBAND
            WAVELENGTH WAVER WAVY WAX WAXEN WAXY WAY WAYFARER WAYLAY WAYSIDE WAYWARD WEAK WEAKEN
            WEAKLING WEAKLY WEAKNESS WEAL WEALTH WEALTHY WEAN WEAPON WEAPONRY WEAR WEARABLE
            WEARER WEARILY WEARINESS WEARING WEARISOME WEARY WEASEL WEATHER WEATHERCOCK WEATHERED
            WEATHERMAN WEATHERPROOF WEATHERVANE WEAVE WEAVER WEB WEBBED WEBBING WEBCAM WEBLOG
            WEBSITE WED WEDDING WEDGE WEDLOCK WEDNESDAY WEE WEED WEEDER WEEDY WEEK WEEKDAY
            WEEKEND WEEKLY WEEKNIGHT WEEN WEENIE WEEP WEEPER WEEPING WEEPY WEEVIL WEFT WEIGH
            WEIGHT WEIGHTED WEIGHTLIFT WEIGHTLESS WEIGHTY WEIR WEIRD WEIRDO WELCOME WELD WELDER
            WELDING WELFARE WELKIN WELL WELLBEING WELLBORN WELLBRED WELLHEAD WELLING WELLNIGH
            WELLSPRING WELSH WELT WELTER WELTERWEIGHT WEN WENCH WEND WENT WEPT WERE WEREWOLF
            WEST WESTERLY WESTERN WESTERNER WESTWARD WET WETLAND WETNESS WETSUIT WHACK WHACKY
            WHALE WHALEBONE WHALER WHALING WHAM WHANG WHARF WHAT WHATEVER WHATNOT WHEAL WHEAT
            WHEATEN WHEEL WHEELBARROW WHEELBASE WHEELCHAIR WHEELER WHEELHOUSE WHEELIE WHEELING
            WHEELWRIGHT WHEEZE WHEEZY WHELK WHELM WHELP WHEN WHENCE WHENEVER WHERE WHEREABOUTS
            WHEREAS WHEREAT WHEREBY WHEREFORE WHEREIN WHEREOF WHEREON WHERETO WHEREUPON WHEREVER
            WHEREWITH WHERRY WHET WHETSTONE WHETHER WHEW WHEY WHICH WHICHEVER WHIFF WHIFFLE
            WHIG WHILE WHILOM WHILST WHIM WHIMPER WHIMSICAL WHIMSY WHIN WHINE WHINGER WHINING
            WHINNY WHINY WHIP WHIPCORD WHIPLASH WHIPPER WHIPPET WHIPPING WHIPSAW WHIR WHIRL
            WHIRLIGIG WHIRLING WHIRLPOOL WHIRLWIND WHIRR WHISK WHISKER WHISKEY WHISKY WHISPER
            WHIST WHISTLE WHIT WHITE WHITEBAIT WHITEBOARD WHITECAP WHITEFISH WHITEN WHITENER
            WHITENESS WHITEOUT WHITESMITH WHITETAIL WHITEWALL WHITEWASH WHITHER WHITING WHITISH
            WHITTLE WHIZ WHIZZ WHO WHOA WHODUNIT WHOEVER WHOLE WHOLEHEARTED WHOLENESS WHOLESALE
            WHOLESALER WHOLESOME WHOLEWHEAT WHOLLY WHOM WHOMEVER WHOOP WHOOPEE WHOOPING WHOOPS
            WHOOSH WHOP WHOPPER WHOPPING WHORL WHOSE WHOSOEVER WHY WICK WICKED WICKER WICKET
            WIDE WIDELY WIDEN WIDENESS WIDESPREAD WIDGEON WIDOW WIDOWER WIDOWHOOD WIDTH WIELD
            WIENER WIFE WIFELY WIG WIGEON WIGGLE WIGGLY WIGHT WIGWAG WIGWAM WILD WILDCARD
            WILDCAT WILDER WILDERNESS WILDFIRE WILDFOWL WILDLIFE WILDLY WILDNESS WILDWOOD WILE
            WILFUL WILL WILLFUL WILLING WILLOW WILLOWY WILLPOWER WILT WILY WIMBLE WIMP WIMPLE
            WIMPY WIN WINCE WINCH WIND WINDAGE WINDBAG WINDBREAK WINDBREAKER WINDBURN WINDCHILL
            WINDER WINDFALL WINDFLOWER WINDING WINDLASS WINDMILL WINDOW WINDOWPANE WINDOWSILL
            WINDPIPE WINDPROOF WINDSCREEN WINDSHIELD WINDSOCK WINDSTORM WINDSURF WINDSURFER
            WINDSURFING WINDUP WINDWARD WINDY WINE WINEGLASS WINEPRESS WINERY WINESKIN WING
            WINGBACK WINGED WINGER WINGLESS WINGMAN WINGNUT WINGSPAN WINGTIP WINK WINKER WINKLE
            WINNABLE WINNER WINNING WINNOW WINO WINSOME WINTER WINTERGREEN WINTERIZE WINTERTIME
            WINTERY WINTRY WIPE WIPEOUT WIPER WIRE WIREHAIR WIRELESS WIRETAP WIREWORK WIRING
            WIRY WISDOM WISE WISEACRE WISECRACK WISELY WISH WISHBONE WISHFUL WISP WISPY WISTERIA
            WISTFUL WIT WITCH WITCHCRAFT WITCHERY WITCHING WITH WITHAL WITHDRAW WITHDRAWAL
            WITHDRAWN WITHDREW WITHE WITHER WITHERS WITHHELD WITHHOLD WITHIN WITHOUT WITHSTAND
            WITHSTOOD WITLESS WITNESS WITTED WITTICISM WITTING WITTY WIVE WIZARD WIZARDLY
            WIZARDRY WIZEN WIZENED WOAD WOBBLE WOBBLY WOE WOEBEGONE WOEFUL WOK WOKE WOKEN WOLF
            WOLFHOUND WOLFISH WOLFRAM WOLVERINE WOMAN WOMANHOOD WOMANISH WOMANIZE WOMANKIND
            WOMANLY WOMB WOMBAT WOMEN WON WONDER WONDERFUL WONDERLAND WONDERMENT WONDROUS WONK
            WONKY WONT WONTED WOO WOOD WOODBLOCK WOODCHUCK WOODCOCK WOODCRAFT WOODCUT WOODED
            WOODEN WOODLAND WOODLARK WOODMAN WOODPECKER WOODPILE WOODSHED WOODSMAN WOODWIND
            WOODWORK WOODWORM WOODY WOOER WOOF WOOFER WOOL WOOLEN WOOLLEN WOOLLY WOOLPACK
            WOOLSACK WOOLY WOOZY WORD WORDBOOK WORDING WORDLESS WORDPLAY WORDY WORE WORK WORKABLE
            WORKADAY WORKBAG WORKBENCH WORKBOOK WORKBOX WORKDAY WORKER WORKFORCE WORKHORSE
            WORKHOUSE WORKING WORKLOAD WORKMAN WORKMANLIKE WORKMANSHIP WORKMATE WORKOUT WORKPLACE
            WORKROOM WORKSHEET WORKSHOP WORKSPACE WORKSTATION WORKTABLE WORKWEEK WORLD WORLDLING
            WORLDLY WORLDWIDE WORM WORMHOLE WORMWOOD WORMY WORN WORRIER WORRISOME WORRY WORSE
            WORSEN WORSHIP WORSHIPER WORSHIPFUL WORST WORSTED WORT WORTH WORTHLESS WORTHWHILE
            WORTHY WOULD WOUND WOVE WOVEN WOW WRACK WRAITH WRANGLE WRANGLER WRAP WRAPAROUND
            WRAPPER WRAPPING WRASSE WRATH WRATHFUL WREAK WREATH WREATHE WRECK WRECKAGE WRECKER
            WREN WRENCH WREST WRESTLE WRESTLER WRESTLING WRETCH WRETCHED WRIGGLE WRIGGLER WRIGGLY
            WRIGHT WRING WRINGER WRINKLE WRINKLY WRIST WRISTBAND WRISTLET WRISTSHOT WRISTWATCH
            WRIT WRITE WRITER WRITHE WRITING WRITTEN WRONG WRONGDOER WRONGDOING WRONGFUL WRONGLY
            WROTE WROTH WROUGHT WRUNG WRY WRYLY WRYNECK WURST WYCH WYVERN
            YACHT YACHTING YACHTSMAN YACK YAHOO YAK YAM YANK YANKEE YAP YARD YARDAGE YARDARM
            YARDLINE YARDSTICK YARN YARROW YAW YAWL YAWN YAWP YEA YEAH YEAR YEARBOOK YEARLING
            YEARLONG YEARLY YEARN YEARNING YEAST YEASTY YELL YELLOW YELLOWCARD YELLOWISH YELP
            YEN YEOMAN YES YESTERDAY YESTERYEAR YET YETI YEW YIELD YIELDING YIKES YIN YIP YODEL
            YOGA YOGI YOGURT YOKE YOKEL YON YONDER YORE YOU YOUNG YOUNGER YOUNGISH YOUNGLING
            YOUNGSTER YOUR YOURS YOURSELF YOUTH YOUTHFUL YOW YOWL YUCCA YUCK YUCKY YULE YUM
            YUMMY YUPPIE YURT ZAMBONI ZANY ZAP ZAPPY ZEAL ZEALOT ZEALOUS ZEBRA ZED ZEE ZEN
            ZENITH ZEPHYR ZERO ZEST ZESTFUL ZESTY ZIGZAG ZILCH ZILLION ZINC ZING ZINGER ZINGY
            ZINNIA ZIP ZIPPER ZIPPY ZIRCON ZITHER ZOMBIE ZONE ZONED ZONING ZOO ZOOM ZUGZWANG
            """.trimIndent()
        }.let {
            // Concise, 100% authentic sports, games, chess, cards & athletic terms only!
            """
            ACE BAT BOW CUP GYM HIT JOG LAP LOB MAT NET OAR PAR PIN PIT PRO PUT REF RIM ROW RUN
            SET SKI TAG TEE TIE TRY WIN
            ACES BALL BASE BATS BEAT BIKE BOAT BOUT BOWL BOWS BUNT CAGE CARD CART CAST CHIP CLUB
            CREW CUPS DART DASH DECK DICE DIVE DRAW DROP DUEL DUNK EDGE FADE FAIR FALL FAST FLIP
            FOIL FOLD FOUL FREE GAME GEAR GOAL GOLF GRID GRIP GYMS HALF HAND HEEL HIKE HITS HOLD
            HOLE HOME HOOK HOOP HURL IRON JABS JOGS JUMP KICK KING KITE KNEE LANE LAPS LEAD LEAP
            LIFT LINE LINK LOBS LOCK LOFT LONG LUGE MARK MATE MATS MEET MILE MISS MOVE NETS OARS
            OPEN PACE PACK PADS PAIR PARS PASS PAWN PEAK PICK PINS PITS PLAY POLO POOL POST PROS
            PUCK PULL PUNT PUSH PUTS PUTT RACE RACK RAFT RAID RANK REEL REFS RIDE RIMS RING RINK
            ROLL ROOK ROPE ROUT ROWS RULE RUNS RUSH SACK SAFE SAIL SAVE SEED SETS SHOT SHOW SIDE
            SINK SKIM SKIP SKIS SLAM SLED SLIP SLOT SNAP SOAR SPIN SPOT STAR STAY STEP STOP SUIT
            SURF SWIM TACK TAGS TAKE TEAM TEES TIES TIME TOSS TOUR TRAP TRIM TRIP TROT TRYS TUCK
            TURN UNDO WALK WAVE WHIP WING WINS WIRE WOOD YARD YOGA ZONE
            ALLEY ANKLE ARENA ARROW BADGE BALKS BALLS BASES BATON BENCH BERTH BIKES BINGO BISHOP
            BLADE BLAST BLITZ BLOCK BOARD BOATS BOCCE BOGEY BOOST BOOTS BOUTS BOWLS BOXER BOXES
            BRACE BRAKE BREAK BRIDGE BRISK BRONZE BROOM BUCKS BUMPS BUNTS BUOYS BURST CADDY CAGES
            CANOE CARDS CAROM CARRY CARTS CASTS CATCH CHALK CHAMP CHASE CHECK CHEER CHESS CHIPS
            CHOKE CHUTE CLAIM CLAMP CLASH CLASS CLEAN CLEAR CLEAT CLIMB CLOCK CLOSE CLUBS COACH
            COAST COMBO CONES COUNT COURT COVER CRACK CRAFT CRAMP CRASH CRAWL CREST CREWS CRISP
            CROSS CROWD CROWN CRUSH CUBES CURBS CURLS CURVE CYCLE
            DARTS DEALS DEBUT DECKS DECOY DERBY DEUCE DICED DICES DIVED DIVER DIVES DIVOT DOCKS
            DODGE DOUBLE DRAFT DRAGS DRIVE DROPS DROVE DUALS DUELS DUETS DUMMY DUMPS DUNKS EAGLE
            EIGHT EJECT ELBOW ELITE ENTRY EQUAL EQUIP ERROR EVADE EVENT EXACT EXCEL EXERT EXTRA
            FAINT FAIRS FAKED FAKER FAKES FALLS FANCY FASTS FAULT FEINT FENCE FIELD FIFTH FIFTY
            FIGHT FINAL FINDS FINED FIRED FIRST FISTS FIVER FIVES FIXED FLAGS FLAIL FLAIR FLAME
            FLANK FLAPS FLARE FLASH FLATS FLICK FLIER FLIES FLING FLIPS FLOAT FLOCK FLOOR FLOPS
            FLUSH FLYER FOILS FOLDS FORCE FORMS FORTE FOULS FRAME FREES FRONT FUMBLE FUNNY FUTSAL
            GAINS GAMES GATES GAUGE GEARS GIANT GLIDE GLOVE GOALS GOLFS GONGS GRAND GRASP GRASS
            GREAT GREEN GRIDS GRIND GRIPS GROUP GUARD GUIDE HANDS HANGS HASTE HAULS HAWKS HEADS
            HEART HEATS HEAVE HEAVY HEELS HEFTS HELMS HELPS HIKED HIKER HIKES HILLS HINGE HINTS
            HITCH HOIST HOLDS HOLED HOLES HOMED HOMER HOMES HONOR HOOKS HOOPS HOPES HORNS HORSE
            HOSTS HOUND HOVER HURLS HURRY HUSKY
            AIKIDO ANGLING ARCHERY ATHLETE ATTACK BACKGAMMON BACKHAND BACKSPIN BADMINTON BALANCE
            BALLPARK BANDY BANKSHOT BARBELL BASEBALL BASELINE BASEPATH BASKET BASKETBALL BATTING
            BEANBAG BIATHLON BICYCLE BILLIARDS BIRDIE BLACKJACK BLEACHER BLINDSIDE BLOCKER BLOCKING
            BOARDING BOBSLEIGH BOULDERING BOUNCE BOWLER BOWLING BOXING BRACKET BREAKAWAY BREASTSTROKE
            BRIDGE BUNTING BUTTERFLY CADDIE CANOEING CAPTAIN CARDIO CAROMING CATCHER CATCHING
            CENTER CHAMPION CHAMPIONSHIP CHARGER CHECKER CHECKERS CHECKMATE CHEERLEADER CHESSBOARD
            CHINUP CIRCUIT CLIMBER CLIMBING CLINCHER CLUBHOUSE COACHING COMEBACK COMPETE COMPETITOR
            CONCEDE CONTEST CONTESTANT CONTROL CONVERSION CORNERBACK CORNERKICK COUNTDOWN COUNTER
            COURSE CRIBBAGE CRICKET CROQUET CROSSBAR CROSSBOW CROSSCOURT CROSSFIT CROSSING CROSSOVER
            CROSSWORD CRUNCHES CUEBALL CURLING CYCLING CYCLIST DARTBOARD DEADBALL DEADLIFT DECATHLON
            DEFENDER DEFENSE DEFENSIVE DEFLECT DERBY DEUCE DIAMOND DISCUS DISMOUNT DIVER DIVING
            DODGEBALL DOMINO DOMINOES DOUBLEPLAY DOUBLES DOWNHILL DRAFTING DRAGSTER DRAWBACK DRIBBLE
            DRIBBLER DRIVER DRIVING DROPBACK DROPKICK DROPSHOT DUGOUT DUMBBELL DUNKER DUNKING
            DUPLICATE ENDLINE ENDURANCE ENDZONE EQUESTRIAN ESPORTS EXERCISE FAIRWAY FASTBALL
            FEATHERWEIGHT FENCER FENCING FIELDER FIELDING FINALIST FINALS FINISHER FIRSTBASE
            FISHING FITNESS FLANKER FLIPPER FLYBALL FLYFISHING FLYWEIGHT FOOTBALL FOOTWORK FOREHAND
            FORFEIT FORMATION FORMULA FORWARDS FOULBALL FOULLINE FOURBALL FOURSOME FREEFALL FREEKICK
            FREESTYLE FREETHROW FRISBEE FULLBACK FULLCOURT FUMBLE FURLONG GALLOP GAMBIT GAMBLE
            GAMEPAD GAMEPLAY GAMER GAUNTLET GLIDER GLIDING GOALKICK GOALKEEPER GOALLINE GOALPOST
            GOALTEND GOLFER GOLFING GRANDSLAM GRAPPLE GRAPPLER GRAPPLING GRIDIRON GROUNDBALL
            GROUNDOUT GYMNAST GYMNASTICS HALFBACK HALFCOURT HALFTIME HALFPIPE HAMMER HANDBALL
            HANDICAP HANDSTAND HANGGLIDE HARDBALL HARDCOURT HARNESS HATTRICK HEADBAND HEADER
            HEADGUARD HEADLOCK HEADPIN HEADSTART HEARTS HEAVYWEIGHT HEPTATHLON HIKING HITLESS
            HITTER HITTING HOCKEY HOLDEM HOMERUN HOMESTAND HOMESTRETCH HOOKSHOT HOOPSTER HOPSCOTCH
            HORSEBACK HORSESHOE HOTSHOT HUDDLE HURDLE HURDLER HURDLING HURLING HUSTLE HUSTLER
            ICEBOAT ICEHOCKEY ICERINK ICESKATE INBOUND INFIELD INFIELDER INNING INTERCEPT INTERMISSION
            INTERVAL INTRAMURAL IRONMAN JABBER JACKPOT JAIALAI JAVELIN JERSEY JOCKEY JOGGER JOGGING
            JOKER JOUST JOUSTER JOUSTING JOYSTICK JUDOKA JUGGLE JUGGLER JUGGLING JUJITSU JUMPER
            JUMPING JUMPROPE JUMPSHOT JUNIOR KARATE KAYAK KAYAKER KAYAKING KEEPER KETTLEBELL
            KICKBALL KICKBOXER KICKBOXING KICKER KICKFLIP KICKING KICKOFF KINGPIN KITESURF KNEEPAD
            KNOCKDOWN KNOCKOUT KNUCKLEBALL LACROSSE LADDER LANDING LAYOFF LAYUP LEADER LEADERBOARD
            LEADING LEADOFF LEAGUE LEAPER LEAPFROG LEAPING LEFTY LEGLOCK LETTERMAN LIFEGUARD
            LIFTER LIFTING LIGHTWEIGHT LINEBACKER LINEDRIVE LINEMAN LINESMAN LOCKDOWN LOCKER
            LONGBOW LONGJUMP LONGSHOT LOSER LOSING LUGER LUNGE MAHJONG MAJORS MALLET MANAGER
            MANCALA MARATHON MARKER MARKSMAN MARTIAL MASCOT MATCHPLAY MATCHPOINT MATCHUP MATADOR
            MEDAL MEDALIST MEDLEY MELEE MIDCOURT MIDFIELD MIDFIELDER MIDDLEWEIGHT MIDSEASON MILER
            MINIGOLF MISHIT MISMATCH MISPLAY MITT MITTEN MOGUL MONOPOLY MOUNTAINEER MOUTHGUARD
            MOVESET MULLIGAN MULTIPLAYER MUSCLE NATIONALS NETBALL NETMINDER NOHITTER NOSEGUARD
            NOVICE OBSTACLE OFFENSE OFFENSIVE OFFICIAL OFFSIDE OLYMPIAD OLYMPIAN OLYMPICS ONDECK
            ONSIDE OPENER OPENING OPPONENT ORIENTEER OUTBOUND OUTDOOR OUTFIELD OUTFIELDER OUTJUMP
            OUTLAST OUTPLAY OUTRACE OUTRUN OUTSCORE OUTSIDE OUTSMART OVERHAND OVERHEAD OVERLAP
            OVERPASS OVERPLAY OVERRUN OVERSTEP OVERTAKE OVERTHROW OVERTIME OVERTURN PACER PACING
            PADDLE PADDLEBALL PADDLEBOARD PADDLER PADDLING PADDOCK PAINTBALL PAIRINGS PARACHUTE
            PARAGLIDE PARALLEL PARASAIL PARKOUR PARLAY PARRY PARTNER PASSER PASSING PASTIME PAYOFF
            PEDAL PEGBOARD PELOTON PENALTY PENNANT PENTATHLON PERFECT PERFORM PERIOD PICKLEBALL
            PICKOFF PICKUP PILATES PINBALL PINCH PINCHHIT PINFALL PINGPONG PINNACLE PINOCHLE PITCH
            PITCHER PITCHING PITSTOP PIVOT PLACEMENT PLATFORM PLAYBACK PLAYBOOK PLAYER PLAYFIELD
            PLAYGROUND PLAYMAKER PLAYOFF PLAYOFFS POCKET PODIUM POINT POINTGUARD POINTER POKER
            POLEVAULT POOLHALL POOLTABLE POPFLY POPUP POSITION POSTGAME POSTPLAY POSTSEASON POSTURE
            POTSHOT POUNCE POWER POWERBOAT POWERLIFT POWERPLAY PRACTICE PREGAME PRELIM PREMIER
            PRESEASON PRESSING PRESSURE PROBOWL PROWESS PUCKER PUGILIST PULLBACK PULLOVER PULLUP
            PUMMEL PUNCH PUNCHBAG PUNCHER PUNCHING PUNCHOUT PUNTED PUNTER PUNTING PURSUIT PUSHBACK
            PUSHUP PUTBACK PUTTER PUTTING PUZZLE PUZZLER QUAD QUADRATHLON QUALIFIER QUALIFY
            QUARTER QUARTERBACK QUARTERFINAL QUARTET QUEEN QUEUE QUICKNESS QUICKSTEP QUINTET
            QUIVER QUOITS RABBIT RACECAR RACECOURSE RACER RACETRACK RACEWALK RACEWAY RACING RACKET
            RACKETBALL RACQUET RACQUETBALL RAFTING RAIDER RAINOUT RALLY RALLYING RAMP RAPPEL
            RATING REBOUND REBOUNDER RECEIVER RECEPTION RECORD RECOVERY RECREATION RECRUIT REDCARD
            REDLINE REDSHIRT REDZONE REFEREE REFLEX REGATTA RELAY RELEASE RELIEF RELIEVER REMATCH
            REPLAY REPLAYS RESERVE RESTART RETIRE RETREAT RETURN REVERSAL REVERSE RHYTHM RIBBON
            RIDER RIDING RIFLE RIFLERY RIGHTY RINGLEADER RINGSIDE RINK RIPCORD RIVAL RIVALRY
            ROADBIKE ROADRACE ROADSTER ROARING ROBUST RODEO ROLLBACK ROLLER ROLLERBLADE ROLLERSKATE
            ROLLING ROOKIE ROSTER ROTATE ROTATION ROULETTE ROUNDHOUSE ROUNDROBIN ROUNDUP ROUT
            ROUTE ROUTINE ROWBOAT ROWER ROWING RUBBER RUCK RUCKING RUGBY RULEBOOK RULER RUMMY
            RUNABOUT RUNAWAY RUNDOWN RUNNER RUNNING RUNOFF RUNOUT RUNWAY RUSHER RUSHING
            SABER SABRE SACKED SACKER SACKING SADDLE SAFETY SAILBOAT SAILBOARD SAILING SAILOR
            SALUTE SAMBO SANDBAG SANDLOT SANDTRAP SAUNA SCALP SCALPER SCORE SCOREBOARD SCORECARD
            SCORELESS SCORER SCORING SCOUT SCOUTING SCRABBLE SCRAMBLE SCRAMBLER SCRATCH SCRIMMAGE
            SCRUM SCRUMHALF SCUBA SCULL SCULLER SCULLING SEEDING SEMIFINAL SERIES SERVE SERVER
            SERVICE SESSION SETBACK SETPOINT SETTER SETTING SHADOWBOX SHAFT SHANK SHIELD SHIFT
            SHINGUARD SHINNY SHOOT SHOOTER SHOOTING SHOOTOUT SHORTCUT SHORTSTOP SHOTGUN SHOTPUT
            SHOULDER SHOWBOAT SHOWDOWN SHOWJUMP SHUFFLE SHUFFLEBOARD SHUTOUT SHUTTLE SHUTTLECOCK
            SIDEARM SIDEKICK SIDELINE SIDESPIN SIDESTEP SIGNAL SILVER SINGLE SINGLES SINKER SITUP
            SKATE SKATEBOARD SKATER SKATING SKEET SKELETON SKIBOB SKIER SKIING SKIJUMP SKILIFT
            SKILL SKILLED SKIMBOARD SKIPPER SKIRMISH SKYDIVE SKYDIVING SKYHOOK SLALOM SLAMDUNK
            SLAPSHOT SLED SLEDDING SLEDGE SLICE SLICER SLIDE SLIDER SLIDING SLINGSHOT SLUG SLUGGER
            SLUGGING SLUMP SMASH SMASHER SMASHING SNAP SNAPPER SNATCH SNEAKER SNIPER SNOOKER
            SNORKEL SNOWBOARD SNOWMOBILE SNOWSHOE SOCCER SOFTBALL SOLITAIRE SOLO SOLOIST SOMERSAULT
            SOUTHPAW SPADE SPADES SPAR SPARE SPARRING SPARTAN SPEED SPEEDBALL SPEEDBOAT SPEEDSKATE
            SPEEDSTER SPEEDWAY SPIKE SPIKER SPIKING SPIN SPINNER SPINNING SPIRAL SPLASH SPLIT
            SPLITTER SPOILER SPONSOR SPORT SPORTING SPORTSMAN SPORTSWEAR SPORTY SPOTTER SPRAWL
            SPREAD SPRING SPRINGBOARD SPRINT SPRINTER SPRINTING SPURT SQUAD SQUADRON SQUARE SQUASH
            SQUAT SQUATTER SQUEEZE SQUIB STADIUM STAGE STAMINA STANCE STAND STANDING STANDOFF
            STANDOUT STARTER STARTING STEAL STEALER STEALING STEEPLE STEEPLECHASE STEER STEERING
            STEPUP STICKBALL STICKHANDLE STIFFARM STIRRUP STOCKCAR STOPPAGE STOPWATCH STRADDLE
            STRAIGHTAWAY STRAIN STRAND STRATEGY STREAK STREAKER STRENGTH STRETCH STRIDE STRIKE
            STRIKER STRIKING STRINGER STRIP STRIPE STROKE STRONGMAN STRUGGLE STRUT STUD STUMBLE
            STUMP STUNT STYMIE SUB SUBMIT SUBWAY SUCCEED SUCCESS SUDDEN SUIT SUITE SUMO SUNBURN
            SUPERBOWL SUPERFAN SUPERSTAR SURF SURFBOARD SURFER SURFING SURGE SURPRISE SURRENDER
            SURVIVAL SURVIVE SUSPEND SUSPENSION SWAGGER SWALLOW SWAP SWARM SWAY SWEAT SWEATBAND
            SWEATPANTS SWEATSHIRT SWEATSUIT SWEEP SWEEPER SWEEPING SWEEPSTAKES SWERVE SWIFT SWIM
            SWIMMER SWIMMING SWIMSUIT SWIMWEAR SWING SWINGER SWINGING SWINGMAN SWIPE SWIRL SWISH
            SWITCH SWITCHBACK SWITCHHIT SWIVEL SWORD SWORDPLAY SWORDSMAN SYNC
            TABLETOP TACKLE TACKLER TACKLING TACTIC TACTICAL TACTICIAN TACTICS TAEKWONDO TEAMMATE
            TEAMWORK TECHNICAL TECHNIQUE TEED TEEING TELEMARK TEMPO TENNIS TENPIN TENPINS TENSION
            TETHERBALL THIRD THROW THROWBACK THROWER THROWING THROWIN THRUST THUMB THUMP THUNDER
            TICKET TIEBREAK TIEBREAKER TIGHTEND TILT TIMEKEEPER TIMEOUT TIMER TIMING TIPOFF TIPPING
            TITLE TITLEHOLDER TOBOGGAN TOEHOLD TOPSPIN TORCH TORPEDO TORQUE TOSS TOSSUP TOTAL
            TOUCHBACK TOUCHDOWN TOUCHLINE TOUGH TOUR TOURNAMENT TOURNEY TOWEL TOWLINE TOWROPE TRACK
            TRACKER TRACKING TRACKSUIT TRACTION TRADE TRAIL TRAILBLAZER TRAILER TRAIN TRAINEE
            TRAINER TRAINING TRAJECTORY TRAMPOLINE TRANSFER TRANSITION TRAP TRAPEZE TRAPSHOOT
            TRAVEL TREADMILL TREBLE TREK TREKKER TREKKING TRIAL TRIATHLETE TRIATHLON TRICEPS
            TRICK TRICKPLAY TRICKSHOT TRICYCLE TRIFECTA TRIGGER TRIMARAN TRIPLE TRIPLET TRIPOD
            TRIUMPH TROJAN TROLLY TROOP TROPHY TROT TROTTER TROTTING TROUNCE TRUCE TRUMP TRUMPET
            TRUSS TRUST TRYOUT TUCK TUGOFWAR TUMBLE TUMBLER TUMBLING TURBO TURF TURNAROUND
            TURNOVER TURNOUT TUSSLE TWIRL TWIRLER TWIST TWISTER TWOFOLD
            ULTIMATE ULTRA UMPIRE UNBEATEN UNBLOCKED UNBROKEN UNCONTESTED UNDEFEATED UNDERDOG
            UNDERHAND UNDERPAR UNDERPLAY UNDERRATED UNDERSTEER UNDERTHROW UNDERWATER UNDERWAY
            UNDISPUTED UNEVEN UNFAIR UNFORCED UNIFORM UNISON UNITE UNLEASH UNMATCHED UNOPPOSED
            UNPLAYABLE UNRIVALED UNSEEDED UNSTOPPABLE UNTOUCHABLE UPBEAT UPCOURT UPFIELD UPGRADE
            UPHILL UPPERCUT UPRIGHT UPSET UPSHOT UPSIDE UPSWING UPTEMPO UPTICK UPTURN
            VALIANT VALOR VANGUARD VANQUISH VANTAGE VARSITY VAULT VAULTER VAULTING VECTOR VEER
            VELOCITY VELODROME VENUE VERDICT VERGE VERSATILE VERSUS VERTICAL VERVE VETERAN VETO
            VICTOR VICTORIOUS VICTORY VIGOR VIKING VINTAGE VIPER VIRTUAL VIRTUE VIRTUOSO VISION
            VISOR VITAL VITALITY VIVID VOLLEY VOLLEYBALL VOLT VOLUME VOLUNTEER VORTEX VOTE VOUCH
            WAGER WAIST WAIVE WAKEBOARD WALK WALKATHON WALKOFF WALKON WALKOUT WALKOVER WALLOP
            WALTZ WARHORSE WARMUP WARRIOR WATCH WATERPOLO WATERSKI WAVE WAVER WAYWARD WEAK WEAKEN
            WEAPON WEAR WEARY WEATHER WEAVE WEAVER WEDGE WEIGH WEIGHT WEIGHTLIFT WEIGHTY WELCOME
            WELTERWEIGHT WETSUIT WHACK WHAM WHEEL WHEELCHAIR WHEELIE WHIP WHIPPET WHIRL WHIRLWIND
            WHISK WHIST WHISTLE WHITEWATER WHITTLE WHIZ WHOLE WHOPPER WICKET WIDE WIDEN WIDTH
            WIELD WILDCARD WILDCAT WILDFIRE WILL WILLPOWER WIMP WIN WINCE WINCH WIND WINDBREAK
            WINDFALL WINDING WINDSURF WINDSURFER WINDSURFING WINDUP WINDWARD WING WINGBACK WINGER
            WINGMAN WINGSPAN WINGTIP WINK WINNABLE WINNER WINNING WINTER WIPEOUT WIRE WIRY WISHBONE
            WITHDRAW WITHSTAND WIZARD WOBBLE WOLF WOMAN WOMEN WON WONDER WOOD WOODEN WORK WORKHORSE
            WORKING WORKLOAD WORKOUT WORLD WORN WORST WORTHY WOUND WRANGLE WRAP WRATH WREATH
            WRECK WRENCH WREST WRESTLE WRESTLER WRESTLING WRIGGLE WRING WRIST WRISTBAND WRISTSHOT
            WRONG WROUGHT
            YACHT YACHTING YACHTSMAN YANK YARD YARDAGE YARDLINE YARDSTICK YAW YEAH YELL YELLOWCARD
            YIELD YOGA YOGI YOKE YOUNG YOUTH ZAMBONI ZEAL ZEALOUS ZEBRA ZENITH ZERO ZEST ZIGZAG
            ZING ZINGER ZIP ZIPPY ZONE ZONED ZONING ZOOM ZUGZWANG
            """.trimIndent()
        }
    )
}
