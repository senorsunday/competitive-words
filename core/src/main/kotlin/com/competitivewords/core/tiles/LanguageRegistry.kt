package com.competitivewords.core.tiles

import com.competitivewords.core.model.Ruleset
import com.competitivewords.core.model.TileDistribution
import com.competitivewords.core.model.TileSpec
import java.text.Normalizer
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Language-specific classic crossword Tile Distributions, diacritic normalization rules,
 * digraph tokenization, multi-language merging, and Board-area auto-scaling.
 */
data class LanguageProfile(
    val code: String,
    val displayName: String,
    val stripVowelAccents: Boolean,
    val preservedDiacritics: Set<Char> = emptySet(),
    val digraphs: List<String> = emptyList(),
    val distribution: TileDistribution,
    val uiLanguageCode: String = code
) {
    /**
     * Normalizes a raw word according to this language's crossword conventions.
     * Example: Spanish strips acute accents (Á->A) while preserving Ñ.
     * German preserves Ä, Ö, Ü; French strips all accents to A-Z.
     * Mandarin Pinyin strips tone marks (ĀÁǍÀ->A, ǕǗǙǛ->Ü) while preserving Ü.
     */
    fun normalizeWord(raw: String): String {
        val upper = Normalizer.normalize(raw.trim(), Normalizer.Form.NFC).uppercase()
        if (!stripVowelAccents) return upper
        val preserveUmlautU = 'Ü' in preservedDiacritics
        val sb = StringBuilder(upper.length)
        for (ch in upper) {
            if (preserveUmlautU && ch in PINYIN_TONED_U_UMLAUT) {
                sb.append('Ü')
            } else if (ch in preservedDiacritics) {
                sb.append(ch)
            } else {
                val decomposed = Normalizer.normalize(ch.toString(), Normalizer.Form.NFD)
                for (dc in decomposed) {
                    if (Character.getType(dc) != Character.NON_SPACING_MARK.toInt()) {
                        sb.append(dc)
                    }
                }
            }
        }
        return sb.toString()
    }

    companion object {
        private val PINYIN_TONED_U_UMLAUT = setOf('Ǖ', 'Ǘ', 'Ǚ', 'Ǜ')
    }

    /**
     * Tokenizes a normalized word into Tile Symbols, respecting digraphs if enabled.
     */
    fun tokenize(normalizedWord: String, useDigraphs: Boolean): List<String> {
        if (!useDigraphs || digraphs.isEmpty()) {
            return normalizedWord.map { it.toString() }
        }
        val sortedDigraphs = digraphs.sortedByDescending { it.length }
        val tokens = mutableListOf<String>()
        var i = 0
        while (i < normalizedWord.length) {
            val match = sortedDigraphs.firstOrNull { dg -> normalizedWord.startsWith(dg, i) }
            if (match != null) {
                tokens.add(match)
                i += match.length
            } else {
                tokens.add(normalizedWord[i].toString())
                i++
            }
        }
        return tokens
    }
}

object LanguageRegistry {

    private fun spec(symbol: String, count: Int, points: Int) = TileSpec(symbol, count, points, isBlank = false)
    private fun blank(count: Int) = TileSpec("", count, 0, isBlank = true)

    // Original balanced 102-tile Competitive Words English distribution
    val ENGLISH = LanguageProfile(
        code = "en",
        displayName = "English",
        stripVowelAccents = true,
        distribution = TileDistribution(
            listOf(
                blank(2),
                spec("A", 9, 1), spec("B", 2, 3), spec("C", 3, 3), spec("D", 4, 2),
                spec("E", 12, 1), spec("F", 2, 4), spec("G", 3, 2), spec("H", 2, 4),
                spec("I", 9, 1), spec("J", 1, 9), spec("K", 1, 6), spec("L", 4, 1),
                spec("M", 2, 3), spec("N", 6, 1), spec("O", 8, 1), spec("P", 2, 3),
                spec("Q", 1, 10), spec("R", 6, 1), spec("S", 5, 1), spec("T", 6, 1),
                spec("U", 4, 1), spec("V", 2, 5), spec("W", 2, 4), spec("X", 1, 8),
                spec("Y", 2, 3), spec("Z", 1, 10)
            )
        )
    )

    val SPANISH = LanguageProfile(
        code = "es",
        displayName = "Español (Spanish)",
        stripVowelAccents = true,
        preservedDiacritics = setOf('Ñ'),
        digraphs = listOf("CH", "LL", "RR"),
        distribution = TileDistribution(
            listOf(
                blank(2),
                spec("A", 12, 1), spec("B", 2, 3), spec("C", 4, 3), spec("CH", 1, 5),
                spec("D", 5, 2), spec("E", 12, 1), spec("F", 1, 4), spec("G", 2, 2),
                spec("H", 2, 4), spec("I", 6, 1), spec("J", 1, 8), spec("L", 4, 1),
                spec("LL", 1, 8), spec("M", 2, 3), spec("N", 5, 1), spec("Ñ", 1, 8),
                spec("O", 9, 1), spec("P", 2, 3), spec("Q", 1, 5), spec("R", 5, 1),
                spec("RR", 1, 8), spec("S", 6, 1), spec("T", 4, 1), spec("U", 5, 1),
                spec("V", 1, 4), spec("X", 1, 8), spec("Y", 1, 4), spec("Z", 1, 10)
            )
        )
    )

    val FRENCH = LanguageProfile(
        code = "fr",
        displayName = "Français (French)",
        stripVowelAccents = true,
        distribution = TileDistribution(
            listOf(
                blank(2),
                spec("A", 9, 1), spec("B", 2, 3), spec("C", 2, 3), spec("D", 3, 2),
                spec("E", 15, 1), spec("F", 2, 4), spec("G", 2, 2), spec("H", 2, 4),
                spec("I", 8, 1), spec("J", 1, 8), spec("K", 1, 10), spec("L", 5, 1),
                spec("M", 3, 2), spec("N", 6, 1), spec("O", 6, 1), spec("P", 2, 3),
                spec("Q", 1, 8), spec("R", 6, 1), spec("S", 6, 1), spec("T", 6, 1),
                spec("U", 6, 1), spec("V", 2, 4), spec("W", 1, 10), spec("X", 1, 10),
                spec("Y", 1, 10), spec("Z", 1, 10)
            )
        )
    )

    val GERMAN = LanguageProfile(
        code = "de",
        displayName = "Deutsch (German)",
        stripVowelAccents = true,
        preservedDiacritics = setOf('Ä', 'Ö', 'Ü'),
        distribution = TileDistribution(
            listOf(
                blank(2),
                spec("A", 5, 1), spec("Ä", 1, 6), spec("B", 2, 3), spec("C", 2, 4),
                spec("D", 4, 1), spec("E", 15, 1), spec("F", 2, 4), spec("G", 3, 2),
                spec("H", 4, 2), spec("I", 6, 1), spec("J", 1, 6), spec("K", 2, 4),
                spec("L", 3, 2), spec("M", 4, 3), spec("N", 9, 1), spec("O", 3, 2),
                spec("Ö", 1, 8), spec("P", 1, 4), spec("Q", 1, 10), spec("R", 6, 1),
                spec("S", 7, 1), spec("T", 6, 1), spec("U", 6, 1), spec("Ü", 1, 6),
                spec("V", 1, 6), spec("W", 1, 3), spec("X", 1, 8), spec("Y", 1, 10),
                spec("Z", 1, 3)
            )
        )
    )

    val ITALIAN = LanguageProfile(
        code = "it",
        displayName = "Italiano (Italian)",
        stripVowelAccents = true,
        distribution = TileDistribution(
            listOf(
                blank(2),
                spec("A", 14, 1), spec("B", 3, 5), spec("C", 6, 2), spec("D", 3, 5),
                spec("E", 11, 1), spec("F", 3, 5), spec("G", 2, 8), spec("H", 2, 8),
                spec("I", 12, 1), spec("L", 5, 3), spec("M", 5, 3), spec("N", 5, 3),
                spec("O", 15, 1), spec("P", 3, 5), spec("Q", 1, 10), spec("R", 6, 2),
                spec("S", 6, 2), spec("T", 6, 2), spec("U", 5, 3), spec("V", 3, 5),
                spec("Z", 2, 8)
            )
        )
    )

    val PORTUGUESE = LanguageProfile(
        code = "pt",
        displayName = "Português (Portuguese)",
        stripVowelAccents = true,
        preservedDiacritics = setOf('Ç'),
        distribution = TileDistribution(
            listOf(
                blank(3),
                spec("A", 14, 1), spec("B", 3, 3), spec("C", 4, 2), spec("Ç", 2, 3),
                spec("D", 5, 2), spec("E", 11, 1), spec("F", 2, 4), spec("G", 2, 4),
                spec("H", 2, 4), spec("I", 10, 1), spec("J", 2, 5), spec("L", 5, 2),
                spec("M", 6, 1), spec("N", 4, 3), spec("O", 10, 1), spec("P", 4, 2),
                spec("Q", 1, 6), spec("R", 6, 1), spec("S", 8, 1), spec("T", 5, 1),
                spec("U", 7, 1), spec("V", 2, 4), spec("X", 1, 8), spec("Z", 1, 8)
            )
        )
    )

    val DUTCH = LanguageProfile(
        code = "nl",
        displayName = "Nederlands (Dutch)",
        stripVowelAccents = true,
        distribution = TileDistribution(
            listOf(
                blank(2),
                spec("A", 6, 1), spec("B", 2, 3), spec("C", 2, 5), spec("D", 5, 2),
                spec("E", 18, 1), spec("F", 2, 4), spec("G", 3, 3), spec("H", 2, 4),
                spec("I", 4, 1), spec("J", 2, 4), spec("K", 3, 3), spec("L", 3, 3),
                spec("M", 3, 3), spec("N", 10, 1), spec("O", 6, 1), spec("P", 2, 3),
                spec("Q", 1, 10), spec("R", 5, 2), spec("S", 5, 2), spec("T", 5, 2),
                spec("U", 3, 4), spec("V", 2, 4), spec("W", 2, 5), spec("X", 1, 8),
                spec("Y", 1, 8), spec("Z", 2, 4)
            )
        )
    )

    val POLISH = LanguageProfile(
        code = "pl",
        displayName = "Polski (Polish)",
        stripVowelAccents = false,
        distribution = TileDistribution(
            listOf(
                blank(2),
                spec("A", 9, 1), spec("Ą", 1, 5), spec("B", 2, 3), spec("C", 3, 2),
                spec("Ć", 1, 6), spec("D", 3, 2), spec("E", 7, 1), spec("Ę", 1, 5),
                spec("F", 1, 5), spec("G", 2, 3), spec("H", 2, 3), spec("I", 8, 1),
                spec("J", 2, 3), spec("K", 3, 2), spec("L", 3, 2), spec("Ł", 2, 3),
                spec("M", 3, 2), spec("N", 5, 1), spec("Ń", 1, 7), spec("O", 6, 1),
                spec("Ó", 1, 5), spec("P", 3, 2), spec("R", 4, 1), spec("S", 4, 1),
                spec("Ś", 1, 5), spec("T", 3, 2), spec("U", 2, 3), spec("W", 4, 1),
                spec("Y", 4, 2), spec("Z", 5, 1), spec("Ź", 1, 9), spec("Ż", 1, 5)
            )
        )
    )

    val SWEDISH = LanguageProfile(
        code = "sv",
        displayName = "Svenska (Swedish)",
        stripVowelAccents = true,
        preservedDiacritics = setOf('Å', 'Ä', 'Ö'),
        distribution = TileDistribution(
            listOf(
                blank(2),
                spec("A", 8, 1), spec("Å", 2, 4), spec("Ä", 2, 3), spec("B", 2, 4),
                spec("C", 1, 8), spec("D", 5, 1), spec("E", 7, 1), spec("F", 2, 3),
                spec("G", 3, 2), spec("H", 2, 2), spec("I", 5, 1), spec("J", 1, 7),
                spec("K", 3, 2), spec("L", 5, 1), spec("M", 3, 2), spec("N", 6, 1),
                spec("O", 5, 2), spec("Ö", 2, 4), spec("P", 2, 4), spec("R", 8, 1),
                spec("S", 8, 1), spec("T", 8, 1), spec("U", 3, 4), spec("V", 2, 3),
                spec("X", 1, 8), spec("Y", 1, 7), spec("Z", 1, 10)
            )
        )
    )

    val RUSSIAN = LanguageProfile(
        code = "ru",
        displayName = "Русский (Russian)",
        stripVowelAccents = false,
        distribution = TileDistribution(
            listOf(
                blank(2),
                spec("А", 8, 1), spec("Б", 2, 3), spec("В", 4, 1), spec("Г", 2, 3),
                spec("Д", 4, 2), spec("Е", 8, 1), spec("Ё", 1, 3), spec("Ж", 1, 5),
                spec("З", 2, 5), spec("И", 5, 1), spec("Й", 1, 4), spec("К", 4, 2),
                spec("Л", 4, 2), spec("М", 3, 2), spec("Н", 5, 1), spec("О", 10, 1),
                spec("П", 4, 2), spec("Р", 5, 1), spec("С", 5, 1), spec("Т", 5, 1),
                spec("У", 4, 2), spec("Ф", 1, 10), spec("Х", 1, 5), spec("Ц", 1, 5),
                spec("Ч", 1, 5), spec("Ш", 1, 8), spec("Щ", 1, 10), spec("Ъ", 1, 10),
                spec("Ы", 2, 4), spec("Ь", 2, 3), spec("Э", 1, 8), spec("Ю", 1, 8),
                spec("Я", 2, 3)
            )
        )
    )

    val GREEK = LanguageProfile(
        code = "el",
        displayName = "Ελληνικά (Greek)",
        stripVowelAccents = true,
        distribution = TileDistribution(
            listOf(
                blank(2),
                spec("Α", 12, 1), spec("Β", 1, 8), spec("Γ", 2, 4), spec("Δ", 2, 4),
                spec("Ε", 8, 1), spec("Ζ", 1, 10), spec("Η", 7, 1), spec("Θ", 1, 10),
                spec("Ι", 8, 1), spec("Κ", 4, 2), spec("Λ", 3, 3), spec("Μ", 3, 3),
                spec("Ν", 6, 1), spec("Ξ", 1, 10), spec("Ο", 9, 1), spec("Π", 4, 2),
                spec("Ρ", 5, 2), spec("Σ", 7, 1), spec("Τ", 8, 1), spec("Υ", 4, 2),
                spec("Φ", 1, 8), spec("Χ", 1, 8), spec("Ψ", 1, 10), spec("Ω", 3, 3)
            )
        )
    )

    val UKRAINIAN = LanguageProfile(
        code = "uk",
        displayName = "Українська (Ukrainian)",
        stripVowelAccents = false,
        distribution = TileDistribution(
            listOf(
                blank(2),
                spec("А", 8, 1), spec("Б", 2, 3), spec("В", 4, 1), spec("Г", 2, 3),
                spec("Ґ", 1, 10), spec("Д", 3, 2), spec("Е", 5, 1), spec("Є", 1, 8),
                spec("Ж", 1, 4), spec("З", 2, 3), spec("И", 7, 1), spec("І", 6, 1),
                spec("Ї", 1, 8), spec("Й", 1, 4), spec("К", 4, 1), spec("Л", 3, 2),
                spec("М", 4, 2), spec("Н", 7, 1), spec("О", 10, 1), spec("П", 3, 2),
                spec("Р", 5, 1), spec("С", 4, 1), spec("Т", 5, 1), spec("У", 3, 2),
                spec("Ф", 1, 8), spec("Х", 1, 4), spec("Ц", 1, 5), spec("Ч", 1, 4),
                spec("Ш", 1, 5), spec("Щ", 1, 8), spec("Ь", 1, 3), spec("Ю", 1, 5),
                spec("Я", 2, 3)
            )
        )
    )

    val MANDARIN_PINYIN = LanguageProfile(
        code = "zh-pinyin",
        displayName = "普通话 · 拼音 (Mandarin Pinyin)",
        stripVowelAccents = true,
        preservedDiacritics = setOf('Ü'),
        uiLanguageCode = "zh",
        distribution = TileDistribution(
            listOf(
                blank(2),
                spec("A", 10, 1), spec("B", 2, 3), spec("C", 2, 3), spec("D", 3, 2),
                spec("E", 8, 1), spec("F", 1, 4), spec("G", 6, 1), spec("H", 6, 1),
                spec("I", 10, 1), spec("J", 3, 2), spec("K", 1, 4), spec("L", 2, 3),
                spec("M", 2, 3), spec("N", 9, 1), spec("O", 5, 1), spec("P", 1, 4),
                spec("Q", 1, 4), spec("R", 1, 4), spec("S", 4, 2), spec("T", 2, 3),
                spec("U", 7, 1), spec("Ü", 1, 8), spec("W", 2, 3), spec("X", 2, 3),
                spec("Y", 3, 2), spec("Z", 4, 2)
            )
        )
    )

    val MANDARIN_HANZI = LanguageProfile(
        code = "zh-hanzi",
        displayName = "普通话 · 汉字 (Mandarin Hanzi)",
        stripVowelAccents = false,
        uiLanguageCode = "zh",
        distribution = TileDistribution(
            listOf(
                blank(6),
                // 1 pt: ultra-productive everyday root morphemes (10 × 3 = 30)
                spec("人", 3, 1), spec("大", 3, 1), spec("小", 3, 1), spec("天", 3, 1),
                spec("水", 3, 1), spec("心", 3, 1), spec("手", 3, 1), spec("日", 3, 1),
                spec("山", 3, 1), spec("风", 3, 1),
                // 2 pts: high-combinability Simplified compound characters (24 × 2 = 48)
                spec("一", 2, 2), spec("中", 2, 2), spec("国", 2, 2), spec("家", 2, 2),
                spec("学", 2, 2), spec("生", 2, 2), spec("工", 2, 2), spec("好", 2, 2),
                spec("上", 2, 2), spec("下", 2, 2), spec("来", 2, 2), spec("去", 2, 2),
                spec("出", 2, 2), spec("开", 2, 2), spec("门", 2, 2), spec("电", 2, 2),
                spec("车", 2, 2), spec("机", 2, 2), spec("明", 2, 2), spec("新", 2, 2),
                spec("老", 2, 2), spec("长", 2, 2), spec("高", 2, 2), spec("白", 2, 2),
                // 3 pts: versatile nature/time characters (8 × 2 = 16)
                spec("月", 2, 3), spec("火", 2, 3), spec("地", 2, 3), spec("年", 2, 3),
                spec("时", 2, 3), spec("口", 2, 3), spec("花", 2, 3), spec("海", 2, 3),
                // 4 pts: rich thematic combiners (12 × 1 = 12)
                spec("木", 1, 4), spec("雨", 1, 4), spec("云", 1, 4), spec("光", 1, 4),
                spec("红", 1, 4), spec("黑", 1, 4), spec("金", 1, 4), spec("书", 1, 4),
                spec("文", 1, 4), spec("话", 1, 4), spec("路", 1, 4), spec("茶", 1, 4),
                // 5 pts: expressive words (5 × 1 = 5)
                spec("爱", 1, 5), spec("友", 1, 5), spec("乐", 1, 5), spec("飞", 1, 5),
                spec("饭", 1, 5),
                // 8 pts: high-value showcase characters (3 × 1 = 3)
                spec("龙", 1, 8), spec("玉", 1, 8), spec("香", 1, 8)
            )
        )
    )

    val CANTONESE_JYUTPING = LanguageProfile(
        code = "yue-jyutping",
        displayName = "粵語 · 粵拼 (Cantonese Jyutping)",
        stripVowelAccents = true,
        uiLanguageCode = "yue",
        distribution = TileDistribution(
            listOf(
                blank(2),
                spec("A", 12, 1), spec("B", 1, 4), spec("C", 2, 3), spec("D", 2, 3),
                spec("E", 6, 1), spec("F", 1, 5), spec("G", 8, 1), spec("H", 4, 2),
                spec("I", 9, 1), spec("J", 3, 2), spec("K", 4, 2), spec("L", 3, 3),
                spec("M", 3, 2), spec("N", 8, 1), spec("O", 9, 1), spec("P", 2, 4),
                spec("S", 4, 2), spec("T", 4, 2), spec("U", 7, 1), spec("W", 2, 3),
                spec("Y", 1, 5), spec("Z", 3, 3)
            )
        )
    )

    val CANTONESE_HANZI = LanguageProfile(
        code = "yue-hanzi",
        displayName = "粵語 · 漢字 (Cantonese Hanzi)",
        stripVowelAccents = false,
        uiLanguageCode = "yue",
        distribution = TileDistribution(
            listOf(
                blank(6),
                // 1 pt: ultra-productive everyday Cantonese roots (10 × 3 = 30)
                spec("人", 3, 1), spec("大", 3, 1), spec("細", 3, 1), spec("好", 3, 1),
                spec("心", 3, 1), spec("水", 3, 1), spec("天", 3, 1), spec("日", 3, 1),
                spec("手", 3, 1), spec("開", 3, 1),
                // 2 pts: high-combinability Traditional Cantonese compounds (24 × 2 = 48)
                spec("一", 2, 2), spec("中", 2, 2), spec("國", 2, 2), spec("家", 2, 2),
                spec("學", 2, 2), spec("生", 2, 2), spec("工", 2, 2), spec("上", 2, 2),
                spec("落", 2, 2), spec("來", 2, 2), spec("去", 2, 2), spec("出", 2, 2),
                spec("返", 2, 2), spec("門", 2, 2), spec("電", 2, 2), spec("車", 2, 2),
                spec("機", 2, 2), spec("明", 2, 2), spec("新", 2, 2), spec("老", 2, 2),
                spec("長", 2, 2), spec("高", 2, 2), spec("食", 2, 2), spec("飲", 2, 2),
                // 3 pts: classic Cantonese & everyday nouns (8 × 2 = 16)
                spec("月", 2, 3), spec("火", 2, 3), spec("風", 2, 3), spec("山", 2, 3),
                spec("年", 2, 3), spec("時", 2, 3), spec("茶", 2, 3), spec("飯", 2, 3),
                // 4 pts: Traditional & Hong Kong lifestyle characters (12 × 1 = 12)
                spec("花", 1, 4), spec("雨", 1, 4), spec("海", 1, 4), spec("白", 1, 4),
                spec("紅", 1, 4), spec("金", 1, 4), spec("書", 1, 4), spec("話", 1, 4),
                spec("語", 1, 4), spec("街", 1, 4), spec("屋", 1, 4), spec("企", 1, 4),
                // 5 pts: signature Cantonese characters (5 × 1 = 5)
                spec("睇", 1, 5), spec("講", 1, 5), spec("靚", 1, 5), spec("嘢", 1, 5),
                spec("仔", 1, 5),
                // 8 pts: high-value Cantonese showcase characters (3 × 1 = 3)
                spec("粵", 1, 8), spec("港", 1, 8), spec("香", 1, 8)
            )
        )
    )

    val ALL_LANGUAGES: Map<String, LanguageProfile> = listOf(
        ENGLISH, SPANISH, FRENCH, GERMAN, ITALIAN, PORTUGUESE, DUTCH, POLISH, SWEDISH, RUSSIAN, GREEK,
        UKRAINIAN, MANDARIN_PINYIN, MANDARIN_HANZI, CANTONESE_JYUTPING, CANTONESE_HANZI
    ).associateBy { it.code }

    /** Unique UI / commentary / web localization codes backed by [ALL_LANGUAGES]. */
    val UI_LANGUAGE_CODES: Set<String> =
        ALL_LANGUAGES.values.mapTo(LinkedHashSet()) { it.uiLanguageCode }

    fun get(code: String): LanguageProfile {
        val clean = code.trim().lowercase().replace('_', '-')
        ALL_LANGUAGES[clean]?.let { return it }
        return when {
            clean == "uk" || clean.startsWith("uk-") -> UKRAINIAN
            clean == "zh-hanzi" || clean == "zh-hans" -> MANDARIN_HANZI
            clean == "zh-hk" || clean == "zh-mo" || clean == "yue-hanzi" || clean == "yue-hant" -> CANTONESE_HANZI
            clean == "yue" || clean.startsWith("yue-") -> CANTONESE_JYUTPING
            clean == "zh" || clean.startsWith("zh-") -> MANDARIN_PINYIN
            else -> ALL_LANGUAGES[clean.substringBefore('-')] ?: ENGLISH
        }
    }

    /**
     * Resolves the effective TileDistribution for a Ruleset:
     * - Uses customTileDistribution if explicitly specified,
     * - Otherwise merges all selected languages (splitting digraphs in mixed-language Matches when configured),
     * - And scales proportionally to targetTileBagSize (or Board-area auto-scale if enabled).
     */
    fun resolveTileDistribution(ruleset: Ruleset): TileDistribution {
        val custom = ruleset.customTileDistribution
            ?.let { dist -> TileDistribution(dist.specs.filter { it.count > 0 }) }
            ?.takeIf { it.totalTiles > 0 && it.nonBlankSymbols.isNotEmpty() }
        val base = custom ?: mergeLanguages(
            languageCodes = ruleset.languageCodes,
            splitDigraphs = ruleset.splitDigraphsInMixedLanguage && ruleset.languageCodes.size > 1
        )
        val desiredTotal = ruleset.targetTileBagSize
            ?: if (ruleset.autoScaleTileBag && (ruleset.boardWidth != 15 || ruleset.boardHeight != 15)) {
                Ruleset.autoScaledBagSize(ruleset.boardWidth, ruleset.boardHeight)
            } else {
                base.totalTiles
            }
        return if (desiredTotal == base.totalTiles) base else scaleDistribution(base, desiredTotal)
    }

    fun mergeLanguages(languageCodes: List<String>, splitDigraphs: Boolean): TileDistribution {
        val profiles = languageCodes.distinct().map { get(it) }
        require(profiles.isNotEmpty()) { "At least one language is required" }
        if (profiles.size == 1 && !splitDigraphs) {
            return profiles.first().distribution
        }

        // Accumulate normalized frequency weights and point sums per symbol across selected languages
        val freqSum = LinkedHashMap<String, Double>()
        val pointSum = LinkedHashMap<String, Double>()
        val pointLangCount = LinkedHashMap<String, Int>()
        var blankFreqSum = 0.0

        for (profile in profiles) {
            val total = profile.distribution.totalTiles.toDouble().coerceAtLeast(1.0)
            for (spec in profile.distribution.specs) {
                if (spec.isBlank) {
                    blankFreqSum += spec.count / total
                    continue
                }
                if (splitDigraphs && spec.symbol.length > 1) {
                    // Split digraph counts evenly into their constituent single-letter symbols
                    val perCharWeight = (spec.count / total)
                    for (ch in spec.symbol) {
                        val sym = ch.toString()
                        freqSum[sym] = (freqSum[sym] ?: 0.0) + perCharWeight
                        pointSum[sym] = (pointSum[sym] ?: 0.0) + max(1, spec.points / spec.symbol.length)
                        pointLangCount[sym] = (pointLangCount[sym] ?: 0) + 1
                    }
                } else {
                    freqSum[spec.symbol] = (freqSum[spec.symbol] ?: 0.0) + (spec.count / total)
                    pointSum[spec.symbol] = (pointSum[spec.symbol] ?: 0.0) + spec.points
                    pointLangCount[spec.symbol] = (pointLangCount[spec.symbol] ?: 0) + 1
                }
            }
        }

        val targetBaseTotal = max(100, profiles.map { it.distribution.totalTiles }.average().roundToInt())
        val specs = mutableListOf<TileSpec>()
        val blankCount = max(1, ((blankFreqSum / profiles.size) * targetBaseTotal).roundToInt())
        specs.add(blank(blankCount))

        val nonBlankBudget = (targetBaseTotal - blankCount).coerceAtLeast(freqSum.size)
        val totalWeight = freqSum.values.sum().coerceAtLeast(1e-9)
        for ((sym, weight) in freqSum) {
            val count = max(1, ((weight / totalWeight) * nonBlankBudget).roundToInt())
            val avgPoints = max(1, ((pointSum[sym] ?: 1.0) / (pointLangCount[sym] ?: 1)).roundToInt())
            specs.add(TileSpec(sym, count, avgPoints, isBlank = false))
        }
        return scaleDistribution(TileDistribution(specs), targetBaseTotal)
    }

    fun scaleDistribution(source: TileDistribution, targetTotal: Int): TileDistribution {
        if (source.specs.none { it.count > 0 }) {
            require(targetTotal >= 12) { "Target Tile Bag size must be at least 12" }
            return source
        }
        return TileDistribution(scaleRowCounts(source, targetTotal).filter { it.count > 0 })
    }

    /**
     * Scaled counts for each row of [source] with a positive count, in order and including rows that
     * scale to zero, so callers can map results back to their source rows.
     */
    fun scaleRowCounts(source: TileDistribution, targetTotal: Int): List<TileSpec> {
        require(targetTotal >= 12) { "Target Tile Bag size must be at least 12" }
        val nonZero = source.specs.filter { it.count > 0 }
        if (nonZero.isEmpty()) return emptyList()
        val srcTotal = nonZero.sumOf { it.count }.toDouble().coerceAtLeast(1.0)
        val scaled = nonZero.map { spec ->
            val exact = (spec.count / srcTotal) * targetTotal
            val baseCount = if (targetTotal >= nonZero.size) max(1, exact.toInt()) else exact.toInt()
            Triple(spec, baseCount, exact - exact.toInt())
        }.toMutableList()

        var currentTotal = scaled.sumOf { it.second }
        // Largest-remainder adjustment to hit exact targetTotal
        if (currentTotal < targetTotal) {
            val order = scaled.indices.sortedByDescending { scaled[it].third }
            var idx = 0
            while (currentTotal < targetTotal) {
                val i = order[idx % order.size]
                scaled[i] = scaled[i].copy(second = scaled[i].second + 1)
                currentTotal++
                idx++
            }
        } else if (currentTotal > targetTotal) {
            val minPerSymbol = if (targetTotal >= nonZero.size) 1 else 0
            // Remove from the smallest remainders first, visiting only rows that can still lose a tile,
            // until the exact target is reached.
            while (currentTotal > targetTotal) {
                val i = scaled.indices
                    .filter { scaled[it].second > minPerSymbol }
                    .minWithOrNull(compareBy<Int> { scaled[it].third }.thenByDescending { scaled[it].second })
                    ?: break
                scaled[i] = scaled[i].copy(second = scaled[i].second - 1, third = scaled[i].third + 1.0)
                currentTotal--
            }
        }

        // Scaling must never leave a bag with only blanks when the source had letters.
        if (nonZero.any { !it.isBlank } && scaled.none { !it.first.isBlank && it.second > 0 }) {
            val letter = scaled.indices.filter { !scaled[it].first.isBlank }.maxBy { scaled[it].first.count }
            val donor = scaled.indices.filter { scaled[it].second > 0 }.maxBy { scaled[it].second }
            scaled[donor] = scaled[donor].copy(second = scaled[donor].second - 1)
            scaled[letter] = scaled[letter].copy(second = scaled[letter].second + 1)
        }

        return scaled.map { (spec, count, _) -> spec.copy(count = count) }
    }
}
