package com.competitivewords.core.ai

import com.competitivewords.core.model.BonusSquareType

internal data class CommentaryTemplate(
    val id: String,
    val category: CommentaryCategory,
    val render: (CommentaryVars) -> String
)

internal data class CommentaryVars(
    val primaryWord: String,
    val scoreDelta: Int,
    val hookWord: String?,
    val hookBonusLabel: String?,
    val rareLetter: String?,
    val wordCount: Int,
    val swapCount: Int,
    val mirrorWord: String? = null,
    val reverseWord: String? = null,
    val bidirectionalWord: String? = null
) {
    /**
     * A play can hold a palindrome and a different two-way word. Each house-rule template names the
     * word from its own category, so a bidirectional line never pairs the palindrome with another word's reversal.
     */
    fun forCategory(category: CommentaryCategory): CommentaryVars = when (category) {
        CommentaryCategory.BIDIRECTIONAL_DOUBLE -> if (bidirectionalWord != null) copy(mirrorWord = bidirectionalWord) else this
        CommentaryCategory.PALINDROME_TRIPLE -> copy(reverseWord = null)
        else -> this
    }
}

/**
 * Natural, varied, rack-private AI commentary templates for all 13 non-English supported languages
 * (Spanish, French, German, Italian, Portuguese, Dutch, Polish, Swedish, Russian, Greek,
 * Ukrainian, Mandarin Chinese, and Cantonese).
 */
internal object AiCommentaryLocalizations {

    val SUPPORTED_CODES: Set<String> = setOf(
        "en", "es", "fr", "de", "it", "pt", "nl", "pl", "sv", "ru", "el", "uk", "zh", "yue"
    )

    fun normalizeLanguage(code: String): String {
        val clean = code.trim().lowercase().replace('_', '-')
        if (clean == "yue" || clean.startsWith("yue-") || clean == "zh-hk" || clean == "zh-mo" || clean.startsWith("zh-hant-hk") || clean.startsWith("zh-hant-mo")) {
            return "yue"
        }
        val base = clean.substringBefore('-')
        return if (base in SUPPORTED_CODES) base else "en"
    }

    fun fallbackWordLabel(lang: String): String = when (lang) {
        "es" -> "esa palabra"
        "fr" -> "ce mot"
        "de" -> "dieses Wort"
        "it" -> "quella parola"
        "pt" -> "essa palavra"
        "nl" -> "dat woord"
        "pl" -> "to słowo"
        "sv" -> "det ordet"
        "ru" -> "это слово"
        "el" -> "αυτή η λέξη"
        "uk" -> "це слово"
        "zh" -> "这个词"
        "yue" -> "呢個字"
        else -> "that word"
    }

    fun bonusFriendlyName(bonus: BonusSquareType, lang: String): String? = when (bonus) {
        BonusSquareType.NONE, BonusSquareType.BLOCKED -> null
        BonusSquareType.TRIPLE_WORD -> when (lang) {
            "es" -> "Palabra Triple"
            "fr" -> "Mot Compte Triple"
            "de" -> "Dreifacher Wortwert"
            "it" -> "Tripla Parola"
            "pt" -> "Palavra Tripla"
            "nl" -> "Driedubbele Woordwaarde"
            "pl" -> "Potrójna Premia Słowna"
            "sv" -> "Trippel Ordpoäng"
            "ru" -> "Тройное слово"
            "el" -> "Τριπλή Λέξη"
            "uk" -> "Потрійне слово"
            "zh" -> "三倍词分"
            "yue" -> "三倍字分"
            else -> "Triple Word"
        }
        BonusSquareType.DOUBLE_WORD -> when (lang) {
            "es" -> "Palabra Doble"
            "fr" -> "Mot Compte Double"
            "de" -> "Doppelter Wortwert"
            "it" -> "Doppia Parola"
            "pt" -> "Palavra Dupla"
            "nl" -> "Dubbele Woordwaarde"
            "pl" -> "Podwójna Premia Słowna"
            "sv" -> "Dubbel Ordpoäng"
            "ru" -> "Двойное слово"
            "el" -> "Διπλή Λέξη"
            "uk" -> "Подвійне слово"
            "zh" -> "双倍词分"
            "yue" -> "雙倍字分"
            else -> "Double Word"
        }
        BonusSquareType.QUADRUPLE_LETTER -> when (lang) {
            "es" -> "Letra Cuádruple"
            "fr" -> "Lettre Compte Quadruple"
            "de" -> "Vierfacher Buchstabenwert"
            "it" -> "Quadrupla Lettera"
            "pt" -> "Letra Quádrupla"
            "nl" -> "Vierdubbele Letterwaarde"
            "pl" -> "Poczwórna Premia Literowa"
            "sv" -> "Fyrdubbel Bokstavspoäng"
            "ru" -> "Четверная буква"
            "el" -> "Τετραπλό Γράμμα"
            "uk" -> "Четверна літера"
            "zh" -> "四倍字母"
            "yue" -> "四倍字母"
            else -> "Quadruple Letter"
        }
        BonusSquareType.TRIPLE_LETTER -> when (lang) {
            "es" -> "Letra Triple"
            "fr" -> "Lettre Compte Triple"
            "de" -> "Dreifacher Buchstabenwert"
            "it" -> "Tripla Lettera"
            "pt" -> "Letra Tripla"
            "nl" -> "Driedubbele Letterwaarde"
            "pl" -> "Potrójna Premia Literowa"
            "sv" -> "Trippel Bokstavspoäng"
            "ru" -> "Тройная буква"
            "el" -> "Τριπλό Γράμμα"
            "uk" -> "Потрійна літера"
            "zh" -> "三倍字母"
            "yue" -> "三倍字母"
            else -> "Triple Letter"
        }
        BonusSquareType.DOUBLE_LETTER -> when (lang) {
            "es" -> "Letra Doble"
            "fr" -> "Lettre Compte Double"
            "de" -> "Doppelter Buchstabenwert"
            "it" -> "Doppia Lettera"
            "pt" -> "Letra Dupla"
            "nl" -> "Dubbele Letterwaarde"
            "pl" -> "Podwójna Premia Literowa"
            "sv" -> "Dubbel Bokstavspoäng"
            "ru" -> "Двойная буква"
            "el" -> "Διπλό Γράμμα"
            "uk" -> "Подвійна літера"
            "zh" -> "双倍字母"
            "yue" -> "雙倍字母"
            else -> "Double Letter"
        }
    }

    private fun t(id: String, cat: CommentaryCategory, render: (CommentaryVars) -> String) =
        CommentaryTemplate(id, cat, render)

    private val spanish: List<CommentaryTemplate> = listOf(
        t("es_pal_1", CommentaryCategory.PALINDROME_TRIPLE) { v ->
            val w = v.mirrorWord ?: v.primaryWord
            "¡Un palíndromo triple con «$w»! Igual del derecho que del revés: ¡pura magia!"
        },
        t("es_pal_2", CommentaryCategory.PALINDROME_TRIPLE) { v ->
            val w = v.mirrorWord ?: v.primaryWord
            "¡«$w» ×3! Un palíndromo de puntos triples (+${v.scoreDelta} pts) es difícil de superar."
        },
        t("es_pal_3", CommentaryCategory.PALINDROME_TRIPLE) { v ->
            val w = v.mirrorWord ?: v.primaryWord
            "¡Simetría perfecta! «$w» se lleva el bono triple de palíndromo."
        },
        t("es_bidir_1", CommentaryCategory.BIDIRECTIONAL_DOUBLE) { v ->
            val w = v.mirrorWord ?: v.primaryWord
            val pair = v.reverseWord?.let { "$w / $it" } ?: w
            "¡Dos palabras en una! «$pair» vale el doble (+${v.scoreDelta} pts)."
        },
        t("es_bidir_2", CommentaryCategory.BIDIRECTIONAL_DOUBLE) { v ->
            val w = v.mirrorWord ?: v.primaryWord
            val pair = v.reverseWord?.let { "«$w» y «$it»" } ?: "«$w»"
            "¡Jugada espejo! Leer $pair en ambos sentidos duplica la puntuación."
        },
        t("es_bidir_3", CommentaryCategory.BIDIRECTIONAL_DOUBLE) { v ->
            val w = v.mirrorWord ?: v.primaryWord
            "¡Combo bidireccional ×2 con «$w»! Muy buen ojo para las inversiones."
        },
        t("es_bingo_1", CommentaryCategory.FULL_RACK_BINGO) { "¡Vaya jugada completa con «${it.primaryWord}» por ${it.scoreDelta} puntos! ¡Me quito el sombrero!" },
        t("es_bingo_2", CommentaryCategory.FULL_RACK_BINGO) { "¿Vaciar todo el atril con «${it.primaryWord}»? ¡Qué espectáculo!" },
        t("es_bingo_3", CommentaryCategory.FULL_RACK_BINGO) { "${it.scoreDelta} puntos de un solo golpe — «${it.primaryWord}» sacudió el tablero." },
        t("es_bingo_4", CommentaryCategory.FULL_RACK_BINGO) { "¡Todas las fichas a la vez con «${it.primaryWord}»! Qué jugada tan brillante." },

        t("es_block_tw_1", CommentaryCategory.BLOCKED_TRIPLE_WORD) { "¡Ey! ¡Yo tenía el ojo puesto en esa casilla de Palabra Triple!" },
        t("es_block_tw_2", CommentaryCategory.BLOCKED_TRIPLE_WORD) { "Buena defensa — cerraste esa Palabra Triple antes de que pudiera llegar." },
        t("es_block_tw_3", CommentaryCategory.BLOCKED_TRIPLE_WORD) { "Jugada astuta con «${it.primaryWord}», justo sobre mi Palabra Triple favorita." },
        t("es_block_tw_4", CommentaryCategory.BLOCKED_TRIPLE_WORD) { "¡Adiós a esa Palabra Triple! Toca pensar en un plan B." },

        t("es_open_tw_1", CommentaryCategory.OPENED_TRIPLE_WORD) { "¡Uy, dejar abierta una casilla de Palabra Triple es jugar al límite!" },
        t("es_open_tw_2", CommentaryCategory.OPENED_TRIPLE_WORD) { "«${it.primaryWord}» abre la puerta justo al lado de una Palabra Triple." },
        t("es_open_tw_3", CommentaryCategory.OPENED_TRIPLE_WORD) { "Qué generosidad dejar libre esa Palabra Triple — ¡veamos qué pasa!" },
        t("es_open_tw_4", CommentaryCategory.OPENED_TRIPLE_WORD) { "Esa Palabra Triple abierta brilla como un faro en el tablero." },

        t("es_hook_1", CommentaryCategory.SETUP_EASY_PLURAL_OR_HOOK) { v ->
            val w = v.hookWord ?: v.primaryWord
            val b = v.hookBonusLabel?.let { " justo en $it" } ?: ""
            "Dejar un enganche fácil en «$w»$b — ¡jugada atrevida!"
        },
        t("es_hook_2", CommentaryCategory.SETUP_EASY_PLURAL_OR_HOOK) { "«${it.hookWord ?: it.primaryWord}» queda muy tentadora para alargarla." },
        t("es_hook_3", CommentaryCategory.SETUP_EASY_PLURAL_OR_HOOK) { "Buena palabra «${it.hookWord ?: it.primaryWord}», ¡aunque deja espacio para sumarle letras!" },
        t("es_hook_4", CommentaryCategory.SETUP_EASY_PLURAL_OR_HOOK) { "Ese hueco junto a «${it.hookWord ?: it.primaryWord}» me está saludando." },

        t("es_huge_1", CommentaryCategory.HUGE_SCORE) { "¡${it.scoreDelta} puntos por «${it.primaryWord}»! Eso sí que pega fuerte." },
        t("es_huge_2", CommentaryCategory.HUGE_SCORE) { "¡Impresionante! «${it.primaryWord}» (+${it.scoreDelta} pts) me mete presión." },
        t("es_huge_3", CommentaryCategory.HUGE_SCORE) { "¿Viste ese salto en el marcador? +${it.scoreDelta} con «${it.primaryWord}»." },
        t("es_huge_4", CommentaryCategory.HUGE_SCORE) { "¡Bravo! ${it.scoreDelta} puntos en un solo turno son difíciles de superar." },

        t("es_rare_1", CommentaryCategory.RARE_HIGH_VALUE_TILE) { "Colocar esa «${it.rareLetter}» en «${it.primaryWord}» fue una jugada muy fina." },
        t("es_rare_2", CommentaryCategory.RARE_HIGH_VALUE_TILE) { "¡Aprovechando esa gran «${it.rareLetter}» al máximo! Bien visto." },
        t("es_rare_3", CommentaryCategory.RARE_HIGH_VALUE_TILE) { "Esa «${it.rareLetter}» da un buen golpe en «${it.primaryWord}»." },
        t("es_rare_4", CommentaryCategory.RARE_HIGH_VALUE_TILE) { "Gran hueco para esa «${it.rareLetter}» — «${it.primaryWord}» encaja de maravilla." },

        t("es_lead_1", CommentaryCategory.TOOK_THE_LEAD) { "¡Y con «${it.primaryWord}» te pones por delante!" },
        t("es_lead_2", CommentaryCategory.TOOK_THE_LEAD) { "¡Ey, tomaste la delantera! Toca concentrarse." },
        t("es_lead_3", CommentaryCategory.TOOK_THE_LEAD) { "«${it.primaryWord}» da la vuelta al marcador. ¡Acepto el reto!" },
        t("es_lead_4", CommentaryCategory.TOOK_THE_LEAD) { "¡Ahí se fue mi ventaja! Muy buen empuje." },

        t("es_multi_1", CommentaryCategory.MULTI_WORD_COMBO) { "¡${it.wordCount} palabras en un solo turno — trabajo de precisión!" },
        t("es_multi_2", CommentaryCategory.MULTI_WORD_COMBO) { "Gran cruce con «${it.primaryWord}» para sumar ${it.wordCount} palabras a la vez." },
        t("es_multi_3", CommentaryCategory.MULTI_WORD_COMBO) { "Buena jugada en paralelo: ${it.wordCount} palabras por ${it.scoreDelta} puntos." },
        t("es_multi_4", CommentaryCategory.MULTI_WORD_COMBO) { "¡Exprimiendo cada ficha con ese combo de ${it.wordCount} palabras!" },

        t("es_dw_1", CommentaryCategory.DOUBLE_WORD_PLAY) { "Duplicando «${it.primaryWord}» por ${it.scoreDelta} puntos — ¡muy buena colocación!" },
        t("es_dw_2", CommentaryCategory.DOUBLE_WORD_PLAY) { "Atrapaste esa Palabra Doble antes que yo — bien hecho." },
        t("es_dw_3", CommentaryCategory.DOUBLE_WORD_PLAY) { "Buen ojo aterrizando «${it.primaryWord}» justo en la Palabra Doble." },
        t("es_dw_4", CommentaryCategory.DOUBLE_WORD_PLAY) { "Ese impulso de Palabra Doble hizo brillar a «${it.primaryWord}»." },

        t("es_open_1", CommentaryCategory.OPENING_MOVE) { "«${it.primaryWord}» para romper el hielo. ¡Buena partida!" },
        t("es_open_2", CommentaryCategory.OPENING_MOVE) { "¡Arrancamos! Muy buena apertura con «${it.primaryWord}»." },
        t("es_open_3", CommentaryCategory.OPENING_MOVE) { "Empezando con fuerza con «${it.primaryWord}» (+${it.scoreDelta}). ¡Vamos!" },
        t("es_open_4", CommentaryCategory.OPENING_MOVE) { "Primera palabra en el centro: «${it.primaryWord}». ¡Allá vamos!" },

        t("es_close_1", CommentaryCategory.CLOSE_GAME) { "¡Codo a codo! Ahora cuenta cada punto." },
        t("es_close_2", CommentaryCategory.CLOSE_GAME) { "Qué partida tan reñida — ¡puede ganar cualquiera!" },
        t("es_close_3", CommentaryCategory.CLOSE_GAME) { "«${it.primaryWord}» mantiene el marcador al rojo vivo." },
        t("es_close_4", CommentaryCategory.CLOSE_GAME) { "No hay respiro en este marcador — ¡qué gran duelo!" },

        t("es_swap_1", CommentaryCategory.HUMAN_SWAPPED) { "¿Buscando letras nuevas? A veces cambiar fichas es la jugada más sabia." },
        t("es_swap_2", CommentaryCategory.HUMAN_SWAPPED) { "Agitando la bolsa en busca de mejor suerte — ¡te entiendo!" },
        t("es_swap_3", CommentaryCategory.HUMAN_SWAPPED) { v ->
            val cnt = if (v.swapCount == 1) "una ficha" else "${v.swapCount} fichas"
            "Cambiando $cnt — seguro que preparas algo grande para el siguiente turno."
        },
        t("es_swap_4", CommentaryCategory.HUMAN_SWAPPED) { "¡Letras frescas en camino! A ver qué puedo hacer mientras tanto." },

        t("es_pass_1", CommentaryCategory.HUMAN_PASSED) { "¿Pasas turno? Sin problema, intentaré abrir algo de espacio." },
        t("es_pass_2", CommentaryCategory.HUMAN_PASSED) { "El tablero está apretado ahora mismo. A ver si puedo moverlo un poco." },
        t("es_pass_3", CommentaryCategory.HUMAN_PASSED) { "Un pequeño respiro — ¡me toca a mí intentarlo!" },
        t("es_pass_4", CommentaryCategory.HUMAN_PASSED) { "A veces la paciencia da frutos. Veamos qué puedo jugar." },

        t("es_gen_1", CommentaryCategory.GENERAL_PLAY) { "Buena palabra — «${it.primaryWord}» por ${it.scoreDelta} puntos." },
        t("es_gen_2", CommentaryCategory.GENERAL_PLAY) { "Buen hallazgo con «${it.primaryWord}». Déjame pensar una respuesta." },
        t("es_gen_3", CommentaryCategory.GENERAL_PLAY) { "«${it.primaryWord}» encaja a la perfección ahí." },
        t("es_gen_4", CommentaryCategory.GENERAL_PLAY) { "Jugada sólida: +${it.scoreDelta} puntos con «${it.primaryWord}». ¡Mi turno!" },
        t("es_gen_5", CommentaryCategory.GENERAL_PLAY) { "Colocación muy limpia con «${it.primaryWord}»." }
    )

    private val french: List<CommentaryTemplate> = listOf(
        t("fr_pal_1", CommentaryCategory.PALINDROME_TRIPLE) { v ->
            val w = v.mirrorWord ?: v.primaryWord
            "Un palindrome triple avec « $w » ! Identique dans les deux sens — quel art !"
        },
        t("fr_pal_2", CommentaryCategory.PALINDROME_TRIPLE) { v ->
            val w = v.mirrorWord ?: v.primaryWord
            "« $w » ×3 ! Décrocher un palindrome pour triple score (+${v.scoreDelta} pts), chapeau !"
        },
        t("fr_pal_3", CommentaryCategory.PALINDROME_TRIPLE) { v ->
            val w = v.mirrorWord ?: v.primaryWord
            "Symétrie parfaite ! « $w » empoche le bonus palindrome ×3."
        },
        t("fr_bidir_1", CommentaryCategory.BIDIRECTIONAL_DOUBLE) { v ->
            val w = v.mirrorWord ?: v.primaryWord
            val pair = v.reverseWord?.let { "$w / $it" } ?: w
            "Deux mots en un ! « $pair » compte double (+${v.scoreDelta} pts) !"
        },
        t("fr_bidir_2", CommentaryCategory.BIDIRECTIONAL_DOUBLE) { v ->
            val w = v.mirrorWord ?: v.primaryWord
            val pair = v.reverseWord?.let { "« $w » et « $it »" } ?: "« $w »"
            "Joli coup miroir ! Lire $pair dans les deux sens double les points."
        },
        t("fr_bidir_3", CommentaryCategory.BIDIRECTIONAL_DOUBLE) { v ->
            val w = v.mirrorWord ?: v.primaryWord
            "Bonus bidirectionnel ×2 avec « $w » — quel coup d'œil !"
        },
        t("fr_bingo_1", CommentaryCategory.FULL_RACK_BINGO) { "Wouah, un bonus complet avec « ${it.primaryWord} » pour ${it.scoreDelta} points ! Chapeau bas !" },
        t("fr_bingo_2", CommentaryCategory.FULL_RACK_BINGO) { "Vider tout le chevalet avec « ${it.primaryWord} » ? Quel coup d'éclat !" },
        t("fr_bingo_3", CommentaryCategory.FULL_RACK_BINGO) { "${it.scoreDelta} points d'un seul coup — « ${it.primaryWord} » bouleverse le plateau !" },
        t("fr_bingo_4", CommentaryCategory.FULL_RACK_BINGO) { "Toutes les lettres posées d'un coup avec « ${it.primaryWord} » ! Magnifique !" },

        t("fr_block_tw_1", CommentaryCategory.BLOCKED_TRIPLE_WORD) { "Hé ! Je lorgnais sur cette case Mot Compte Triple !" },
        t("fr_block_tw_2", CommentaryCategory.BLOCKED_TRIPLE_WORD) { "Belle défense — tu as verrouillé ce Mot Compte Triple avant moi." },
        t("fr_block_tw_3", CommentaryCategory.BLOCKED_TRIPLE_WORD) { "Bien joué avec « ${it.primaryWord} », pile sur mon Mot Compte Triple !" },
        t("fr_block_tw_4", CommentaryCategory.BLOCKED_TRIPLE_WORD) { "Adieu le Mot Compte Triple ! Il va me falloir un plan B." },

        t("fr_open_tw_1", CommentaryCategory.OPENED_TRIPLE_WORD) { "Oh, laisser un Mot Compte Triple grand ouvert ? Quel audace !" },
        t("fr_open_tw_2", CommentaryCategory.OPENED_TRIPLE_WORD) { "« ${it.primaryWord} » ouvre la porte juste à côté d'un Mot Compte Triple !" },
        t("fr_open_tw_3", CommentaryCategory.OPENED_TRIPLE_WORD) { "C'est très généreux de laisser cette case Mot Compte Triple libre !" },
        t("fr_open_tw_4", CommentaryCategory.OPENED_TRIPLE_WORD) { "Cette case Mot Compte Triple clignote comme un néon maintenant !" },

        t("fr_hook_1", CommentaryCategory.SETUP_EASY_PLURAL_OR_HOOK) { v ->
            val w = v.hookWord ?: v.primaryWord
            val b = v.hookBonusLabel?.let { " juste sur $it" } ?: ""
            "Laisser un raccord facile sur « $w »$b — coup audacieux !"
        },
        t("fr_hook_2", CommentaryCategory.SETUP_EASY_PLURAL_OR_HOOK) { "« ${it.hookWord ?: it.primaryWord} » donne très envie d'y ajouter une lettre !" },
        t("fr_hook_3", CommentaryCategory.SETUP_EASY_PLURAL_OR_HOOK) { "Joli mot « ${it.hookWord ?: it.primaryWord} », mais cet espace libre est tentant !" },
        t("fr_hook_4", CommentaryCategory.SETUP_EASY_PLURAL_OR_HOOK) { "Cette place à côté de « ${it.hookWord ?: it.primaryWord} » me fait signe !" },

        t("fr_huge_1", CommentaryCategory.HUGE_SCORE) { "${it.scoreDelta} points pour « ${it.primaryWord} » ! Ça frappe fort !" },
        t("fr_huge_2", CommentaryCategory.HUGE_SCORE) { "Impressionnant ! « ${it.primaryWord} » (+${it.scoreDelta} pts) me met la pression." },
        t("fr_huge_3", CommentaryCategory.HUGE_SCORE) { "Quel bond au score ! +${it.scoreDelta} grâce à « ${it.primaryWord} » !" },
        t("fr_huge_4", CommentaryCategory.HUGE_SCORE) { "Bravo ! ${it.scoreDelta} points en un tour, difficile de faire mieux." },

        t("fr_rare_1", CommentaryCategory.RARE_HIGH_VALUE_TILE) { "Placer ce « ${it.rareLetter} » dans « ${it.primaryWord} » — très élégant !" },
        t("fr_rare_2", CommentaryCategory.RARE_HIGH_VALUE_TILE) { "Mettre ce précieux « ${it.rareLetter} » au travail tout de suite, bien vu !" },
        t("fr_rare_3", CommentaryCategory.RARE_HIGH_VALUE_TILE) { "Ce « ${it.rareLetter} » fait vraiment la différence dans « ${it.primaryWord} » !" },
        t("fr_rare_4", CommentaryCategory.RARE_HIGH_VALUE_TILE) { "Superbe emplacement pour « ${it.rareLetter} » — « ${it.primaryWord} » tombe pile !" },

        t("fr_lead_1", CommentaryCategory.TOOK_THE_LEAD) { "Et hop, « ${it.primaryWord} » te fait passer en tête !" },
        t("fr_lead_2", CommentaryCategory.TOOK_THE_LEAD) { "Hé, tu viens de prendre l'avantage ! Je dois me concentrer." },
        t("fr_lead_3", CommentaryCategory.TOOK_THE_LEAD) { "« ${it.primaryWord} » renverse le tableau ! Défi relevé." },
        t("fr_lead_4", CommentaryCategory.TOOK_THE_LEAD) { "Voilà mon avance envolée ! Beau retour." },

        t("fr_multi_1", CommentaryCategory.MULTI_WORD_COMBO) { "${it.wordCount} mots en un seul tour — quel savoir-faire !" },
        t("fr_multi_2", CommentaryCategory.MULTI_WORD_COMBO) { "Joli combo de ${it.wordCount} mots autour de « ${it.primaryWord} » !" },
        t("fr_multi_3", CommentaryCategory.MULTI_WORD_COMBO) { "Beau jeu parallèle : ${it.wordCount} mots pour ${it.scoreDelta} points !" },
        t("fr_multi_4", CommentaryCategory.MULTI_WORD_COMBO) { "Chaque lettre travaille double avec ces ${it.wordCount} mots !" },

        t("fr_dw_1", CommentaryCategory.DOUBLE_WORD_PLAY) { "Doubler « ${it.primaryWord} » pour ${it.scoreDelta} points — bien placé !" },
        t("fr_dw_2", CommentaryCategory.DOUBLE_WORD_PLAY) { "Tu as pris ce Mot Compte Double avant moi — bien joué." },
        t("fr_dw_3", CommentaryCategory.DOUBLE_WORD_PLAY) { "Bon coup d'œil en posant « ${it.primaryWord} » sur le Mot Compte Double !" },
        t("fr_dw_4", CommentaryCategory.DOUBLE_WORD_PLAY) { "Ce bonus Mot Compte Double rend « ${it.primaryWord} » très rentable !" },

        t("fr_open_1", CommentaryCategory.OPENING_MOVE) { "« ${it.primaryWord} » pour lancer la partie ! Bon jeu !" },
        t("fr_open_2", CommentaryCategory.OPENING_MOVE) { "C'est parti ! Belle ouverture avec « ${it.primaryWord} »." },
        t("fr_open_3", CommentaryCategory.OPENING_MOVE) { "Bon départ avec « ${it.primaryWord} » (+${it.scoreDelta}) — à nous deux !" },
        t("fr_open_4", CommentaryCategory.OPENING_MOVE) { "Premier mot sur la zone de départ centrale : « ${it.primaryWord} » !" },

        t("fr_close_1", CommentaryCategory.CLOSE_GAME) { "Au coude-à-coude ! Chaque point compte maintenant." },
        t("fr_close_2", CommentaryCategory.CLOSE_GAME) { "Quelle partie serrée — tout reste possible !" },
        t("fr_close_3", CommentaryCategory.CLOSE_GAME) { "« ${it.primaryWord} » garde ce duel sur le fil du rasoir !" },
        t("fr_close_4", CommentaryCategory.CLOSE_GAME) { "Quel beau chassé-croisé au score !" },

        t("fr_swap_1", CommentaryCategory.HUMAN_SWAPPED) { "De nouvelles lettres ? Parfois, échanger est la meilleure stratégie." },
        t("fr_swap_2", CommentaryCategory.HUMAN_SWAPPED) { "Un peu de pêche dans le sac — ça m'arrive aussi !" },
        t("fr_swap_3", CommentaryCategory.HUMAN_SWAPPED) { v ->
            val cnt = if (v.swapCount == 1) "une lettre" else "${v.swapCount} lettres"
            "Échanger $cnt — je parie que tu prépares un gros coup !"
        },
        t("fr_swap_4", CommentaryCategory.HUMAN_SWAPPED) { "Tirage tout neuf ! Voyons ce que je peux jouer en attendant." },

        t("fr_pass_1", CommentaryCategory.HUMAN_PASSED) { "Tu passes ton tour ? Pas de souci, je vais essayer d'ouvrir le jeu." },
        t("fr_pass_2", CommentaryCategory.HUMAN_PASSED) { "Plateau un peu fermé en ce moment — voyons si je peux le débloquer." },
        t("fr_pass_3", CommentaryCategory.HUMAN_PASSED) { "Petite pause sur ce tour — à moi de jouer !" },
        t("fr_pass_4", CommentaryCategory.HUMAN_PASSED) { "La patience paie parfois. Voyons ce que je trouve !" },

        t("fr_gen_1", CommentaryCategory.GENERAL_PLAY) { "Joli mot — « ${it.primaryWord} » pour ${it.scoreDelta} points !" },
        t("fr_gen_2", CommentaryCategory.GENERAL_PLAY) { "Belle trouvaille avec « ${it.primaryWord} » ! Je cherche ma réponse." },
        t("fr_gen_3", CommentaryCategory.GENERAL_PLAY) { "« ${it.primaryWord} » s'intègre parfaitement ici." },
        t("fr_gen_4", CommentaryCategory.GENERAL_PLAY) { "Coup solide : +${it.scoreDelta} points avec « ${it.primaryWord} ». À moi !" },
        t("fr_gen_5", CommentaryCategory.GENERAL_PLAY) { "Placement très propre avec « ${it.primaryWord} » !" }
    )

    private val german: List<CommentaryTemplate> = listOf(
        t("de_pal_1", CommentaryCategory.PALINDROME_TRIPLE) { v ->
            val w = v.mirrorWord ?: v.primaryWord
            "Ein dreifaches Palindrom mit „$w“! Vorwärts wie rückwärts — reine Wortkunst!"
        },
        t("de_pal_2", CommentaryCategory.PALINDROME_TRIPLE) { v ->
            val w = v.mirrorWord ?: v.primaryWord
            "„$w“ ×3! Ein Palindrom für dreifache Punkte (+${v.scoreDelta} Pkt.) — stark!"
        },
        t("de_pal_3", CommentaryCategory.PALINDROME_TRIPLE) { v ->
            val w = v.mirrorWord ?: v.primaryWord
            "Perfekte Symmetrie! „$w“ schnappt sich den ×3-Palindrom-Bonus."
        },
        t("de_bidir_1", CommentaryCategory.BIDIRECTIONAL_DOUBLE) { v ->
            val w = v.mirrorWord ?: v.primaryWord
            val pair = v.reverseWord?.let { "$w / $it" } ?: w
            "Zwei Wörter in einem! „$pair“ zählt doppelt (+${v.scoreDelta} Pkt.)!"
        },
        t("de_bidir_2", CommentaryCategory.BIDIRECTIONAL_DOUBLE) { v ->
            val w = v.mirrorWord ?: v.primaryWord
            val pair = v.reverseWord?.let { "„$w“ und „$it“" } ?: "„$w“"
            "Cleverer Spiegelzug! $pair in beiden Richtungen verdoppelt die Punkte."
        },
        t("de_bidir_3", CommentaryCategory.BIDIRECTIONAL_DOUBLE) { v ->
            val w = v.mirrorWord ?: v.primaryWord
            "Doppelter Wert für „$w“ dank Beidrichtungs-Bonus ×2 — scharfes Auge!"
        },
        t("de_bingo_1", CommentaryCategory.FULL_RACK_BINGO) { "Wow, alle Steine auf einmal mit „${it.primaryWord}“ für ${it.scoreDelta} Punkte! Hut ab!" },
        t("de_bingo_2", CommentaryCategory.FULL_RACK_BINGO) { "Die ganze Bank mit „${it.primaryWord}“ geleert? Was für ein Zug!" },
        t("de_bingo_3", CommentaryCategory.FULL_RACK_BINGO) { "${it.scoreDelta} Punkte auf einen Schlag — „${it.primaryWord}“ wirbelt das Brett auf!" },
        t("de_bingo_4", CommentaryCategory.FULL_RACK_BINGO) { "Ein echter Volltreffer mit „${it.primaryWord}“! Stark gespielt." },

        t("de_block_tw_1", CommentaryCategory.BLOCKED_TRIPLE_WORD) { "Hey! Auf das dreifache Wortfeld hatte ich ein Auge geworfen!" },
        t("de_block_tw_2", CommentaryCategory.BLOCKED_TRIPLE_WORD) { "Clevere Verteidigung — das dreifache Wortfeld direkt vor mir gesichert." },
        t("de_block_tw_3", CommentaryCategory.BLOCKED_TRIPLE_WORD) { "Schlauer Zug mit „${it.primaryWord}“ — genau über mein Lieblingsfeld!" },
        t("de_block_tw_4", CommentaryCategory.BLOCKED_TRIPLE_WORD) { "Weg ist der dreifache Wortwert! Zeit für Plan B." },

        t("de_open_tw_1", CommentaryCategory.OPENED_TRIPLE_WORD) { "Oh, ein dreifaches Wortfeld offen lassen? Mutige Strategie!" },
        t("de_open_tw_2", CommentaryCategory.OPENED_TRIPLE_WORD) { "„${it.primaryWord}“ öffnet die Tür direkt neben dem dreifachen Wortwert!" },
        t("de_open_tw_3", CommentaryCategory.OPENED_TRIPLE_WORD) { "Sehr großzügig, dieses dreifache Wortfeld freizugeben!" },
        t("de_open_tw_4", CommentaryCategory.OPENED_TRIPLE_WORD) { "Dieses freie dreifache Wortfeld leuchtet förmlich auf dem Brett!" },

        t("de_hook_1", CommentaryCategory.SETUP_EASY_PLURAL_OR_HOOK) { v ->
            val w = v.hookWord ?: v.primaryWord
            val b = v.hookBonusLabel?.let { " direkt auf $it" } ?: ""
            "Eine offene Verlängerung bei „$w“$b — mutiger Zug!"
        },
        t("de_hook_2", CommentaryCategory.SETUP_EASY_PLURAL_OR_HOOK) { "„${it.hookWord ?: it.primaryWord}“ lädt förmlich zum Anhängen ein!" },
        t("de_hook_3", CommentaryCategory.SETUP_EASY_PLURAL_OR_HOOK) { "Schönes Wort „${it.hookWord ?: it.primaryWord}“, auch wenn daneben ein verlockendes Feld frei bleibt!" },
        t("de_hook_4", CommentaryCategory.SETUP_EASY_PLURAL_OR_HOOK) { "Der freie Platz neben „${it.hookWord ?: it.primaryWord}“ winkt mir quasi zu!" },

        t("de_huge_1", CommentaryCategory.HUGE_SCORE) { "${it.scoreDelta} Punkte für „${it.primaryWord}“! Ein echtes Schwergewicht." },
        t("de_huge_2", CommentaryCategory.HUGE_SCORE) { "Beeindruckend! „${it.primaryWord}“ (+${it.scoreDelta} Pkt.) setzt mich unter Druck." },
        t("de_huge_3", CommentaryCategory.HUGE_SCORE) { "Was für ein Punktesprung! +${it.scoreDelta} durch „${it.primaryWord}“!" },
        t("de_huge_4", CommentaryCategory.HUGE_SCORE) { "Stark! ${it.scoreDelta} Punkte in einem Zug sind schwer zu toppen." },

        t("de_rare_1", CommentaryCategory.RARE_HIGH_VALUE_TILE) { "Das „${it.rareLetter}“ in „${it.primaryWord}“ unterzubringen — richtig stark!" },
        t("de_rare_2", CommentaryCategory.RARE_HIGH_VALUE_TILE) { "Das wertvolle „${it.rareLetter}“ sofort genutzt — gutes Auge!" },
        t("de_rare_3", CommentaryCategory.RARE_HIGH_VALUE_TILE) { "Dieser „${it.rareLetter}“-Stein hat in „${it.primaryWord}“ ordentlich Wumms!" },
        t("de_rare_4", CommentaryCategory.RARE_HIGH_VALUE_TILE) { "Toller Platz für „${it.rareLetter}“ — „${it.primaryWord}“ passt wie angegossen." },

        t("de_lead_1", CommentaryCategory.TOOK_THE_LEAD) { "Und zack — mit „${it.primaryWord}“ übernimmst du die Führung!" },
        t("de_lead_2", CommentaryCategory.TOOK_THE_LEAD) { "Hey, du bist vorbeigezogen! Jetzt muss ich mich konzentrieren." },
        t("de_lead_3", CommentaryCategory.TOOK_THE_LEAD) { "„${it.primaryWord}“ dreht den Spielstand! Herausforderung angenommen." },
        t("de_lead_4", CommentaryCategory.TOOK_THE_LEAD) { "Da ist meine Führung dahin! Guter Vorstoß." },

        t("de_multi_1", CommentaryCategory.MULTI_WORD_COMBO) { "${it.wordCount} Wörter in einem Zug — feine Kreuzwort-Kunst!" },
        t("de_multi_2", CommentaryCategory.MULTI_WORD_COMBO) { "Eine ${it.wordCount}-Wort-Kombi rund um „${it.primaryWord}“ — sehr geschickt!" },
        t("de_multi_3", CommentaryCategory.MULTI_WORD_COMBO) { "Starkes Parallelspiel: ${it.wordCount} Wörter für ${it.scoreDelta} Punkte!" },
        t("de_multi_4", CommentaryCategory.MULTI_WORD_COMBO) { "Jeden Stein doppelt genutzt mit diesen ${it.wordCount} Wörtern!" },

        t("de_dw_1", CommentaryCategory.DOUBLE_WORD_PLAY) { "„${it.primaryWord}“ auf dem doppelten Wortwert für ${it.scoreDelta} Punkte — clever!" },
        t("de_dw_2", CommentaryCategory.DOUBLE_WORD_PLAY) { "Das doppelte Wortfeld vor mir geschnappt — gut gemacht." },
        t("de_dw_3", CommentaryCategory.DOUBLE_WORD_PLAY) { "Gutes Auge, „${it.primaryWord}“ genau auf dem Bonusfeld zu landen!" },
        t("de_dw_4", CommentaryCategory.DOUBLE_WORD_PLAY) { "Doppelter Wortwert macht „${it.primaryWord}“ richtig lohnend!" },

        t("de_open_1", CommentaryCategory.OPENING_MOVE) { "„${it.primaryWord}“ zum Auftakt! Viel Spaß beim Spiel!" },
        t("de_open_2", CommentaryCategory.OPENING_MOVE) { "Los geht's! Solide Eröffnung mit „${it.primaryWord}“." },
        t("de_open_3", CommentaryCategory.OPENING_MOVE) { "Starker Start mit „${it.primaryWord}“ (+${it.scoreDelta}) — legen wir los!" },
        t("de_open_4", CommentaryCategory.OPENING_MOVE) { "Erstes Wort auf dem Startfeld: „${it.primaryWord}“! Mein Zug folgt." },

        t("de_close_1", CommentaryCategory.CLOSE_GAME) { "Kopf an Kopf! Jetzt zählt jeder einzelne Punkt." },
        t("de_close_2", CommentaryCategory.CLOSE_GAME) { "Was für ein enges Match — das kann in beide Richtungen gehen!" },
        t("de_close_3", CommentaryCategory.CLOSE_GAME) { "„${it.primaryWord}“ hält das Spiel hauchdünn spannend!" },
        t("de_close_4", CommentaryCategory.CLOSE_GAME) { "Kaum ein Punkt Unterschied — ein echtes Duell auf Augenhöhe!" },

        t("de_swap_1", CommentaryCategory.HUMAN_SWAPPED) { "Frische Buchstaben holen? Manchmal ist Tauschen der klügste Zug." },
        t("de_swap_2", CommentaryCategory.HUMAN_SWAPPED) { "Auf Glücksjagd im Beutel — das kenne ich gut!" },
        t("de_swap_3", CommentaryCategory.HUMAN_SWAPPED) { v ->
            val cnt = if (v.swapCount == 1) "einen Stein" else "${v.swapCount} Steine"
            "Du tauschst $cnt — bestimmt planst du schon den nächsten großen Zug!"
        },
        t("de_swap_4", CommentaryCategory.HUMAN_SWAPPED) { "Neue Steine im Anflug! Mal sehen, was ich inzwischen spielen kann." },

        t("de_pass_1", CommentaryCategory.HUMAN_PASSED) { "Du passt? Kein Problem — ich versuche, das Brett etwas zu öffnen." },
        t("de_pass_2", CommentaryCategory.HUMAN_PASSED) { "Knifflige Lage gerade! Mal sehen, ob ich Schwung reinbringe." },
        t("de_pass_3", CommentaryCategory.HUMAN_PASSED) { "Eine kurze Verschnaufpause — dann bin ich wieder dran!" },
        t("de_pass_4", CommentaryCategory.HUMAN_PASSED) { "Geduld zahlt sich manchmal aus. Schauen wir, was ich finde!" },

        t("de_gen_1", CommentaryCategory.GENERAL_PLAY) { "Schönes Wort — „${it.primaryWord}“ für ${it.scoreDelta} Punkte!" },
        t("de_gen_2", CommentaryCategory.GENERAL_PLAY) { "Gut gefunden mit „${it.primaryWord}“! Ich überlege mir eine Antwort." },
        t("de_gen_3", CommentaryCategory.GENERAL_PLAY) { "„${it.primaryWord}“ passt dort wunderbar hinein." },
        t("de_gen_4", CommentaryCategory.GENERAL_PLAY) { "Solider Zug: +${it.scoreDelta} Punkte mit „${it.primaryWord}“. Ich bin dran!" },
        t("de_gen_5", CommentaryCategory.GENERAL_PLAY) { "Sauber gelegt mit „${it.primaryWord}“!" }
    )

    private val italian: List<CommentaryTemplate> = listOf(
        t("it_pal_1", CommentaryCategory.PALINDROME_TRIPLE) { v ->
            val w = v.mirrorWord ?: v.primaryWord
            "Un palindromo triplo con «$w»! Identico avanti e indietro — pura arte!"
        },
        t("it_pal_2", CommentaryCategory.PALINDROME_TRIPLE) { v ->
            val w = v.mirrorWord ?: v.primaryWord
            "«$w» ×3! Piazzare un palindromo da triplo punteggio (+${v.scoreDelta} pt) è magistrale."
        },
        t("it_pal_3", CommentaryCategory.PALINDROME_TRIPLE) { v ->
            val w = v.mirrorWord ?: v.primaryWord
            "Simmetria perfetta! «$w» incassa il bonus palindromo ×3."
        },
        t("it_bidir_1", CommentaryCategory.BIDIRECTIONAL_DOUBLE) { v ->
            val w = v.mirrorWord ?: v.primaryWord
            val pair = v.reverseWord?.let { "$w / $it" } ?: w
            "Due parole in una! «$pair» raddoppia il punteggio (+${v.scoreDelta} pt)!"
        },
        t("it_bidir_2", CommentaryCategory.BIDIRECTIONAL_DOUBLE) { v ->
            val w = v.mirrorWord ?: v.primaryWord
            val pair = v.reverseWord?.let { "«$w» e «$it»" } ?: "«$w»"
            "Mossa a specchio! Leggere $pair in entrambi i versi vale doppio."
        },
        t("it_bidir_3", CommentaryCategory.BIDIRECTIONAL_DOUBLE) { v ->
            val w = v.mirrorWord ?: v.primaryWord
            "Bonus bidirezionale ×2 con «$w» — che colpo d'occhio!"
        },
        t("it_bingo_1", CommentaryCategory.FULL_RACK_BINGO) { "Wow, leggio svuotato con «${it.primaryWord}» per ${it.scoreDelta} punti! Tanto di cappello!" },
        t("it_bingo_2", CommentaryCategory.FULL_RACK_BINGO) { "Tutte le lettere in una volta con «${it.primaryWord}»? Che spettacolo!" },
        t("it_bingo_3", CommentaryCategory.FULL_RACK_BINGO) { "${it.scoreDelta} punti in un colpo solo — «${it.primaryWord}» ha scosso la plancia!" },
        t("it_bingo_4", CommentaryCategory.FULL_RACK_BINGO) { "Un bonus leggio completo da manuale con «${it.primaryWord}»! Bravissimo!" },

        t("it_block_tw_1", CommentaryCategory.BLOCKED_TRIPLE_WORD) { "Ehi! Avevo puntato proprio quella casella Tripla Parola!" },
        t("it_block_tw_2", CommentaryCategory.BLOCKED_TRIPLE_WORD) { "Difesa astuta — hai chiuso quella Tripla Parola prima di me." },
        t("it_block_tw_3", CommentaryCategory.BLOCKED_TRIPLE_WORD) { "Mossa furba con «${it.primaryWord}», proprio sulla mia Tripla Parola!" },
        t("it_block_tw_4", CommentaryCategory.BLOCKED_TRIPLE_WORD) { "Addio Tripla Parola! Tocca passare al piano B." },

        t("it_open_tw_1", CommentaryCategory.OPENED_TRIPLE_WORD) { "Ooh, lasciare aperta una Tripla Parola? Che mossa coraggiosa!" },
        t("it_open_tw_2", CommentaryCategory.OPENED_TRIPLE_WORD) { "«${it.primaryWord}» apre la strada proprio accanto a una Tripla Parola!" },
        t("it_open_tw_3", CommentaryCategory.OPENED_TRIPLE_WORD) { "Molto generoso lasciare libera quella Tripla Parola!" },
        t("it_open_tw_4", CommentaryCategory.OPENED_TRIPLE_WORD) { "Quella Tripla Parola brilla come un'insegna al neon ora!" },

        t("it_hook_1", CommentaryCategory.SETUP_EASY_PLURAL_OR_HOOK) { v ->
            val w = v.hookWord ?: v.primaryWord
            val b = v.hookBonusLabel?.let { " proprio su $it" } ?: ""
            "Lasciare un aggancio aperto su «$w»$b — mossa audace!"
        },
        t("it_hook_2", CommentaryCategory.SETUP_EASY_PLURAL_OR_HOOK) { "«${it.hookWord ?: it.primaryWord}» sembra davvero invitante per un'estensione!" },
        t("it_hook_3", CommentaryCategory.SETUP_EASY_PLURAL_OR_HOOK) { "Bella parola «${it.hookWord ?: it.primaryWord}», ma quello spazio libero fa gola!" },
        t("it_hook_4", CommentaryCategory.SETUP_EASY_PLURAL_OR_HOOK) { "Quel quadratino accanto a «${it.hookWord ?: it.primaryWord}» mi sta chiamando!" },

        t("it_huge_1", CommentaryCategory.HUGE_SCORE) { "${it.scoreDelta} punti con «${it.primaryWord}»! Che gran colpo!" },
        t("it_huge_2", CommentaryCategory.HUGE_SCORE) { "Impressionante! «${it.primaryWord}» (+${it.scoreDelta} pt) mi mette pressione." },
        t("it_huge_3", CommentaryCategory.HUGE_SCORE) { "Che balzo nel punteggio! +${it.scoreDelta} con «${it.primaryWord}»!" },
        t("it_huge_4", CommentaryCategory.HUGE_SCORE) { "Bravo! ${it.scoreDelta} punti in un turno sono duri da battere." },

        t("it_rare_1", CommentaryCategory.RARE_HIGH_VALUE_TILE) { "Piazzare quella «${it.rareLetter}» in «${it.primaryWord}» — gran classe!" },
        t("it_rare_2", CommentaryCategory.RARE_HIGH_VALUE_TILE) { "Subito al lavoro quella preziosa «${it.rareLetter}»! Bel colpo d'occhio." },
        t("it_rare_3", CommentaryCategory.RARE_HIGH_VALUE_TILE) { "Quella «${it.rareLetter}» pesa eccome in «${it.primaryWord}»!" },
        t("it_rare_4", CommentaryCategory.RARE_HIGH_VALUE_TILE) { "Posto perfetto per la «${it.rareLetter}» — «${it.primaryWord}» ci sta a pennello." },

        t("it_lead_1", CommentaryCategory.TOOK_THE_LEAD) { "E così «${it.primaryWord}» ti porta in testa!" },
        t("it_lead_2", CommentaryCategory.TOOK_THE_LEAD) { "Ehi, mi hai superato! Ora devo concentrarmi." },
        t("it_lead_3", CommentaryCategory.TOOK_THE_LEAD) { "«${it.primaryWord}» ribalta la classifica! Sfida accettata." },
        t("it_lead_4", CommentaryCategory.TOOK_THE_LEAD) { "Addio al mio vantaggio! Bella spinta." },

        t("it_multi_1", CommentaryCategory.MULTI_WORD_COMBO) { "${it.wordCount} parole in un solo turno — lavoro da maestro!" },
        t("it_multi_2", CommentaryCategory.MULTI_WORD_COMBO) { "Combo da ${it.wordCount} parole con «${it.primaryWord}» — davvero elegante!" },
        t("it_multi_3", CommentaryCategory.MULTI_WORD_COMBO) { "Ottimo incrocio: ${it.wordCount} parole per ${it.scoreDelta} punti!" },
        t("it_multi_4", CommentaryCategory.MULTI_WORD_COMBO) { "Hai spremuto ogni lettera con quelle ${it.wordCount} parole!" },

        t("it_dw_1", CommentaryCategory.DOUBLE_WORD_PLAY) { "Raddoppiare «${it.primaryWord}» per ${it.scoreDelta} punti — ottima scelta!" },
        t("it_dw_2", CommentaryCategory.DOUBLE_WORD_PLAY) { "Hai preso quella Doppia Parola prima di me — ben fatto." },
        t("it_dw_3", CommentaryCategory.DOUBLE_WORD_PLAY) { "Bel colpo d'occhio con «${it.primaryWord}» sulla Doppia Parola!" },
        t("it_dw_4", CommentaryCategory.DOUBLE_WORD_PLAY) { "La Doppia Parola ha fatto brillare «${it.primaryWord}»!" },

        t("it_open_1", CommentaryCategory.OPENING_MOVE) { "«${it.primaryWord}» per iniziare! Buona partita!" },
        t("it_open_2", CommentaryCategory.OPENING_MOVE) { "Si parte! Ottima apertura con «${it.primaryWord}»." },
        t("it_open_3", CommentaryCategory.OPENING_MOVE) { "Partenza forte con «${it.primaryWord}» (+${it.scoreDelta}) — giochiamo!" },
        t("it_open_4", CommentaryCategory.OPENING_MOVE) { "Prima parola sulla casella centrale di partenza: «${it.primaryWord}»!" },

        t("it_close_1", CommentaryCategory.CLOSE_GAME) { "Testa a testa! Adesso ogni singolo punto conta." },
        t("it_close_2", CommentaryCategory.CLOSE_GAME) { "Che partita combattuta — può vincere chiunque!" },
        t("it_close_3", CommentaryCategory.CLOSE_GAME) { "«${it.primaryWord}» tiene il punteggio sul filo del rasoio!" },
        t("it_close_4", CommentaryCategory.CLOSE_GAME) { "Pochissimo margine tra noi — splendido botta e risposta!" },

        t("it_swap_1", CommentaryCategory.HUMAN_SWAPPED) { "Nuove lettere? A volte cambiare è la mossa più intelligente." },
        t("it_swap_2", CommentaryCategory.HUMAN_SWAPPED) { "A caccia di fortuna nel sacchetto — ci sono passato anch'io!" },
        t("it_swap_3", CommentaryCategory.HUMAN_SWAPPED) { v ->
            val cnt = if (v.swapCount == 1) "una tessera" else "${v.swapCount} tessere"
            "Cambiare $cnt — scommetto che prepari una grande mossa!"
        },
        t("it_swap_4", CommentaryCategory.HUMAN_SWAPPED) { "Lettere fresche in arrivo! Vediamo cosa posso fare intanto." },

        t("it_pass_1", CommentaryCategory.HUMAN_PASSED) { "Passi il turno? Nessun problema, provo ad aprire uno spazio." },
        t("it_pass_2", CommentaryCategory.HUMAN_PASSED) { "Plancia un po' bloccata adesso — vediamo se riesco a sbloccarla." },
        t("it_pass_3", CommentaryCategory.HUMAN_PASSED) { "Un attimo di respiro — tocca a me!" },
        t("it_pass_4", CommentaryCategory.HUMAN_PASSED) { "A volte la pazienza premia. Vediamo cosa riesco a giocare!" },

        t("it_gen_1", CommentaryCategory.GENERAL_PLAY) { "Bella parola — «${it.primaryWord}» per ${it.scoreDelta} punti!" },
        t("it_gen_2", CommentaryCategory.GENERAL_PLAY) { "Bella trovata con «${it.primaryWord}»! Cerco una risposta." },
        t("it_gen_3", CommentaryCategory.GENERAL_PLAY) { "«${it.primaryWord}» si incastra proprio bene lì." },
        t("it_gen_4", CommentaryCategory.GENERAL_PLAY) { "Mossa solida: +${it.scoreDelta} punti con «${it.primaryWord}». Tocca a me!" },
        t("it_gen_5", CommentaryCategory.GENERAL_PLAY) { "Piazzamento pulito con «${it.primaryWord}»!" }
    )

    private val portuguese: List<CommentaryTemplate> = listOf(
        t("pt_pal_1", CommentaryCategory.PALINDROME_TRIPLE) { v ->
            val w = v.mirrorWord ?: v.primaryWord
            "Um palíndromo triplo com «$w»! Igual de frente e de trás — pura arte!"
        },
        t("pt_pal_2", CommentaryCategory.PALINDROME_TRIPLE) { v ->
            val w = v.mirrorWord ?: v.primaryWord
            "«$w» ×3! Encaixar um palíndromo valendo o triplo (+${v.scoreDelta} pts) é genial."
        },
        t("pt_pal_3", CommentaryCategory.PALINDROME_TRIPLE) { v ->
            val w = v.mirrorWord ?: v.primaryWord
            "Simetria perfeita! «$w» levou o bônus triplo de palíndromo."
        },
        t("pt_bidir_1", CommentaryCategory.BIDIRECTIONAL_DOUBLE) { v ->
            val w = v.mirrorWord ?: v.primaryWord
            val pair = v.reverseWord?.let { "$w / $it" } ?: w
            "Duas palavras em uma! «$pair» conta em dobro (+${v.scoreDelta} pts)!"
        },
        t("pt_bidir_2", CommentaryCategory.BIDIRECTIONAL_DOUBLE) { v ->
            val w = v.mirrorWord ?: v.primaryWord
            val pair = v.reverseWord?.let { "«$w» e «$it»" } ?: "«$w»"
            "Jogada espelhada! Ler $pair nos dois sentidos dobra os pontos."
        },
        t("pt_bidir_3", CommentaryCategory.BIDIRECTIONAL_DOUBLE) { v ->
            val w = v.mirrorWord ?: v.primaryWord
            "Combo bidirecional ×2 com «$w» — ótimo olho para inversões!"
        },
        t("pt_bingo_1", CommentaryCategory.FULL_RACK_BINGO) { "Uau, todas as peças de uma vez com «${it.primaryWord}» por ${it.scoreDelta} pontos! Tirou onda!" },
        t("pt_bingo_2", CommentaryCategory.FULL_RACK_BINGO) { "Esvaziar toda a bandeja com «${it.primaryWord}»? Que espetáculo!" },
        t("pt_bingo_3", CommentaryCategory.FULL_RACK_BINGO) { "${it.scoreDelta} pontos numa só jogada — «${it.primaryWord}» sacudiu o tabuleiro!" },
        t("pt_bingo_4", CommentaryCategory.FULL_RACK_BINGO) { "Jogada completa com «${it.primaryWord}»! Brilhante!" },

        t("pt_block_tw_1", CommentaryCategory.BLOCKED_TRIPLE_WORD) { "Ei! Eu estava de olho nessa casa de Palavra Tripla!" },
        t("pt_block_tw_2", CommentaryCategory.BLOCKED_TRIPLE_WORD) { "Boa defesa — fechou essa Palavra Tripla antes de mim." },
        t("pt_block_tw_3", CommentaryCategory.BLOCKED_TRIPLE_WORD) { "Jogada esperta com «${it.primaryWord}», bem na minha Palavra Tripla!" },
        t("pt_block_tw_4", CommentaryCategory.BLOCKED_TRIPLE_WORD) { "Lá se foi a Palavra Tripla! Hora do plano B." },

        t("pt_open_tw_1", CommentaryCategory.OPENED_TRIPLE_WORD) { "Opa, deixar uma Palavra Tripla aberta? Estratégia ousada!" },
        t("pt_open_tw_2", CommentaryCategory.OPENED_TRIPLE_WORD) { "«${it.primaryWord}» abre caminho bem ao lado de uma Palavra Tripla!" },
        t("pt_open_tw_3", CommentaryCategory.OPENED_TRIPLE_WORD) { "Muito generoso deixar essa Palavra Tripla livre!" },
        t("pt_open_tw_4", CommentaryCategory.OPENED_TRIPLE_WORD) { "Essa Palavra Tripla aberta está brilhando no tabuleiro!" },

        t("pt_hook_1", CommentaryCategory.SETUP_EASY_PLURAL_OR_HOOK) { v ->
            val w = v.hookWord ?: v.primaryWord
            val b = v.hookBonusLabel?.let { " bem em $it" } ?: ""
            "Deixar um gancho fácil em «$w»$b — jogada corajosa!"
        },
        t("pt_hook_2", CommentaryCategory.SETUP_EASY_PLURAL_OR_HOOK) { "«${it.hookWord ?: it.primaryWord}» ficou bem convidativa para estender!" },
        t("pt_hook_3", CommentaryCategory.SETUP_EASY_PLURAL_OR_HOOK) { "Boa palavra «${it.hookWord ?: it.primaryWord}», mas aquele espaço livre dá ideias!" },
        t("pt_hook_4", CommentaryCategory.SETUP_EASY_PLURAL_OR_HOOK) { "Esse espaço ao lado de «${it.hookWord ?: it.primaryWord}» está me chamando!" },

        t("pt_huge_1", CommentaryCategory.HUGE_SCORE) { "${it.scoreDelta} pontos por «${it.primaryWord}»! Que pancada!" },
        t("pt_huge_2", CommentaryCategory.HUGE_SCORE) { "Impressionante! «${it.primaryWord}» (+${it.scoreDelta} pts) aumentou a pressão." },
        t("pt_huge_3", CommentaryCategory.HUGE_SCORE) { "Que salto no placar! +${it.scoreDelta} com «${it.primaryWord}»!" },
        t("pt_huge_4", CommentaryCategory.HUGE_SCORE) { "Mandou bem! ${it.scoreDelta} pontos num só turno é difícil de bater." },

        t("pt_rare_1", CommentaryCategory.RARE_HIGH_VALUE_TILE) { "Encaixar esse «${it.rareLetter}» em «${it.primaryWord}» foi muito elegante!" },
        t("pt_rare_2", CommentaryCategory.RARE_HIGH_VALUE_TILE) { "Colocando o grande «${it.rareLetter}» para trabalhar logo — bem visto!" },
        t("pt_rare_3", CommentaryCategory.RARE_HIGH_VALUE_TILE) { "Essa peça «${it.rareLetter}» deu um peso enorme em «${it.primaryWord}»!" },
        t("pt_rare_4", CommentaryCategory.RARE_HIGH_VALUE_TILE) { "Ótimo lugar para «${it.rareLetter}» — «${it.primaryWord}» serviu como luva." },

        t("pt_lead_1", CommentaryCategory.TOOK_THE_LEAD) { "E assim, «${it.primaryWord}» coloca você na liderança!" },
        t("pt_lead_2", CommentaryCategory.TOOK_THE_LEAD) { "Ei, você passou na frente! Hora de me concentrar." },
        t("pt_lead_3", CommentaryCategory.TOOK_THE_LEAD) { "«${it.primaryWord}» virou o placar! Desafio aceito." },
        t("pt_lead_4", CommentaryCategory.TOOK_THE_LEAD) { "Lá se foi a minha vantagem! Boa arrancada." },

        t("pt_multi_1", CommentaryCategory.MULTI_WORD_COMBO) { "${it.wordCount} palavras numa só jogada — trabalho de mestre!" },
        t("pt_multi_2", CommentaryCategory.MULTI_WORD_COMBO) { "Combo de ${it.wordCount} palavras com «${it.primaryWord}» — muito esperto!" },
        t("pt_multi_3", CommentaryCategory.MULTI_WORD_COMBO) { "Belo cruzamento: ${it.wordCount} palavras por ${it.scoreDelta} pontos!" },
        t("pt_multi_4", CommentaryCategory.MULTI_WORD_COMBO) { "Aproveitando cada letra ao máximo com ${it.wordCount} palavras!" },

        t("pt_dw_1", CommentaryCategory.DOUBLE_WORD_PLAY) { "Dobrando «${it.primaryWord}» por ${it.scoreDelta} pontos — ótima jogada!" },
        t("pt_dw_2", CommentaryCategory.DOUBLE_WORD_PLAY) { "Pegou essa Palavra Dupla antes de mim — bem jogado." },
        t("pt_dw_3", CommentaryCategory.DOUBLE_WORD_PLAY) { "Bom olho acertando «${it.primaryWord}» bem na Palavra Dupla!" },
        t("pt_dw_4", CommentaryCategory.DOUBLE_WORD_PLAY) { "Esse bônus de Palavra Dupla fez «${it.primaryWord}» valer ouro!" },

        t("pt_open_1", CommentaryCategory.OPENING_MOVE) { "«${it.primaryWord}» para começar! Bom jogo!" },
        t("pt_open_2", CommentaryCategory.OPENING_MOVE) { "Começamos! Ótima abertura com «${it.primaryWord}»." },
        t("pt_open_3", CommentaryCategory.OPENING_MOVE) { "Largada forte com «${it.primaryWord}» (+${it.scoreDelta}) — vamos lá!" },
        t("pt_open_4", CommentaryCategory.OPENING_MOVE) { "Primeira palavra na zona inicial central: «${it.primaryWord}»!" },

        t("pt_close_1", CommentaryCategory.CLOSE_GAME) { "Ponto a ponto! Agora cada detalhe faz diferença." },
        t("pt_close_2", CommentaryCategory.CLOSE_GAME) { "Que partida equilibrada — qualquer um pode levar!" },
        t("pt_close_3", CommentaryCategory.CLOSE_GAME) { "«${it.primaryWord}» mantém o jogo super apertado!" },
        t("pt_close_4", CommentaryCategory.CLOSE_GAME) { "Placar colado — que bela disputa!" },

        t("pt_swap_1", CommentaryCategory.HUMAN_SWAPPED) { "Trocando por letras novas? Às vezes renovar é a melhor escolha." },
        t("pt_swap_2", CommentaryCategory.HUMAN_SWAPPED) { "Buscando mais sorte no saco — já estive aí!" },
        t("pt_swap_3", CommentaryCategory.HUMAN_SWAPPED) { v ->
            val cnt = if (v.swapCount == 1) "uma peça" else "${v.swapCount} peças"
            "Trocando $cnt — aposto que vem uma grande jogada no próximo turno!"
        },
        t("pt_swap_4", CommentaryCategory.HUMAN_SWAPPED) { "Letras fresquinhas a caminho! Vou ver o que consigo jogar agora." },

        t("pt_pass_1", CommentaryCategory.HUMAN_PASSED) { "Passando a vez? Tudo bem — vou tentar abrir algum espaço." },
        t("pt_pass_2", CommentaryCategory.HUMAN_PASSED) { "Tabuleiro apertado agora! Vamos ver se consigo destravar." },
        t("pt_pass_3", CommentaryCategory.HUMAN_PASSED) { "Uma pausa neste turno — minha vez de tentar!" },
        t("pt_pass_4", CommentaryCategory.HUMAN_PASSED) { "Às vezes a paciência compensa. Vamos ver o que jogo!" },

        t("pt_gen_1", CommentaryCategory.GENERAL_PLAY) { "Boa palavra — «${it.primaryWord}» por ${it.scoreDelta} pontos!" },
        t("pt_gen_2", CommentaryCategory.GENERAL_PLAY) { "Bom achado com «${it.primaryWord}»! Deixe-me pensar numa resposta." },
        t("pt_gen_3", CommentaryCategory.GENERAL_PLAY) { "«${it.primaryWord}» encaixou direitinho ali." },
        t("pt_gen_4", CommentaryCategory.GENERAL_PLAY) { "Jogada firme: +${it.scoreDelta} pontos com «${it.primaryWord}». Minha vez!" },
        t("pt_gen_5", CommentaryCategory.GENERAL_PLAY) { "Colocação bem limpa com «${it.primaryWord}»!" }
    )

    private val dutch: List<CommentaryTemplate> = listOf(
        t("nl_pal_1", CommentaryCategory.PALINDROME_TRIPLE) { v ->
            val w = v.mirrorWord ?: v.primaryWord
            "Een driedubbel palindroom met „$w”! Vooruit en achteruit hetzelfde — pure klasse!"
        },
        t("nl_pal_2", CommentaryCategory.PALINDROME_TRIPLE) { v ->
            val w = v.mirrorWord ?: v.primaryWord
            "„$w” ×3! Een palindroom voor driedubbele punten (+${v.scoreDelta} pt) is meesterlijk."
        },
        t("nl_pal_3", CommentaryCategory.PALINDROME_TRIPLE) { v ->
            val w = v.mirrorWord ?: v.primaryWord
            "Spiegelsymmetrie! „$w” pakt de ×3-palindroombonus."
        },
        t("nl_bidir_1", CommentaryCategory.BIDIRECTIONAL_DOUBLE) { v ->
            val w = v.mirrorWord ?: v.primaryWord
            val pair = v.reverseWord?.let { "$w / $it" } ?: w
            "Twee woorden in één! „$pair” telt dubbel (+${v.scoreDelta} pt)!"
        },
        t("nl_bidir_2", CommentaryCategory.BIDIRECTIONAL_DOUBLE) { v ->
            val w = v.mirrorWord ?: v.primaryWord
            val pair = v.reverseWord?.let { "„$w” en „$it”" } ?: "„$w”"
            "Slimme spiegelzet! $pair in beide richtingen verdubbelt de score."
        },
        t("nl_bidir_3", CommentaryCategory.BIDIRECTIONAL_DOUBLE) { v ->
            val w = v.mirrorWord ?: v.primaryWord
            "Tweerichtingsbonus ×2 met „$w” — scherp gezien!"
        },
        t("nl_bingo_1", CommentaryCategory.FULL_RACK_BINGO) { "Wauw, het hele rekje leeg met „${it.primaryWord}” voor ${it.scoreDelta} punten! Petje af!" },
        t("nl_bingo_2", CommentaryCategory.FULL_RACK_BINGO) { "Alle letters in één keer met „${it.primaryWord}”? Wat een topzet!" },
        t("nl_bingo_3", CommentaryCategory.FULL_RACK_BINGO) { "${it.scoreDelta} punten in één beurt — „${it.primaryWord}” zet het bord op scherp!" },
        t("nl_bingo_4", CommentaryCategory.FULL_RACK_BINGO) { "Een volledige rekbonus met „${it.primaryWord}”! Prachtig gevonden." },

        t("nl_block_tw_1", CommentaryCategory.BLOCKED_TRIPLE_WORD) { "Hé! Ik had mijn oog laten vallen op die Driedubbele Woordwaarde!" },
        t("nl_block_tw_2", CommentaryCategory.BLOCKED_TRIPLE_WORD) { "Slimme verdediging — dat 3W-vakje net voor mijn neus dichtgezet." },
        t("nl_block_tw_3", CommentaryCategory.BLOCKED_TRIPLE_WORD) { "Sluwe zet met „${it.primaryWord}”, precies op mijn favoriete 3W-vak!" },
        t("nl_block_tw_4", CommentaryCategory.BLOCKED_TRIPLE_WORD) { "Daar gaat mijn kans op 3W! Tijd voor plan B." },

        t("nl_open_tw_1", CommentaryCategory.OPENED_TRIPLE_WORD) { "Oeh, een Driedubbele Woordwaarde openlaten? Gedurfd spel!" },
        t("nl_open_tw_2", CommentaryCategory.OPENED_TRIPLE_WORD) { "„${it.primaryWord}” zet de deur naast een 3W-vak wagenwijd open!" },
        t("nl_open_tw_3", CommentaryCategory.OPENED_TRIPLE_WORD) { "Heel gul om dat 3W-vakje vrij te laten!" },
        t("nl_open_tw_4", CommentaryCategory.OPENED_TRIPLE_WORD) { "Dat open 3W-vak straalt me nu recht tegemoet!" },

        t("nl_hook_1", CommentaryCategory.SETUP_EASY_PLURAL_OR_HOOK) { v ->
            val w = v.hookWord ?: v.primaryWord
            val b = v.hookBonusLabel?.let { " direct op $it" } ?: ""
            "Een makkelijke verlenging bij „$w”$b — gedurfde zet!"
        },
        t("nl_hook_2", CommentaryCategory.SETUP_EASY_PLURAL_OR_HOOK) { "„${it.hookWord ?: it.primaryWord}” ziet er erg uitnodigend uit om aan te plakken!" },
        t("nl_hook_3", CommentaryCategory.SETUP_EASY_PLURAL_OR_HOOK) { "Mooi woord „${it.hookWord ?: it.primaryWord}”, al blijft er een verleidelijk vakje naast open!" },
        t("nl_hook_4", CommentaryCategory.SETUP_EASY_PLURAL_OR_HOOK) { "Dat lege vakje naast „${it.hookWord ?: it.primaryWord}” zwaait bijna naar me!" },

        t("nl_huge_1", CommentaryCategory.HUGE_SCORE) { "${it.scoreDelta} punten voor „${it.primaryWord}”! Dat tikt lekker aan." },
        t("nl_huge_2", CommentaryCategory.HUGE_SCORE) { "Indrukwekkend! „${it.primaryWord}” (+${it.scoreDelta} ptn) zet me onder druk." },
        t("nl_huge_3", CommentaryCategory.HUGE_SCORE) { "Wat een sprong op het scorebord! +${it.scoreDelta} met „${it.primaryWord}”!" },
        t("nl_huge_4", CommentaryCategory.HUGE_SCORE) { "Knap! ${it.scoreDelta} punten in één beurt is lastig te evenaren." },

        t("nl_rare_1", CommentaryCategory.RARE_HIGH_VALUE_TILE) { "Die „${it.rareLetter}” in „${it.primaryWord}” kwijtraken — soepele zet!" },
        t("nl_rare_2", CommentaryCategory.RARE_HIGH_VALUE_TILE) { "Die kostbare „${it.rareLetter}” meteen aan het werk gezet — goed gezien!" },
        t("nl_rare_3", CommentaryCategory.RARE_HIGH_VALUE_TILE) { "Die „${it.rareLetter}” geeft „${it.primaryWord}” flink wat kracht!" },
        t("nl_rare_4", CommentaryCategory.RARE_HIGH_VALUE_TILE) { "Mooie plek voor „${it.rareLetter}” — „${it.primaryWord}” past precies." },

        t("nl_lead_1", CommentaryCategory.TOOK_THE_LEAD) { "En zomaar zet „${it.primaryWord}” jou op kop!" },
        t("nl_lead_2", CommentaryCategory.TOOK_THE_LEAD) { "Hé, je bent me voorbij! Tijd om scherp te blijven." },
        t("nl_lead_3", CommentaryCategory.TOOK_THE_LEAD) { "„${it.primaryWord}” draait de stand om! Uitdaging aangenomen." },
        t("nl_lead_4", CommentaryCategory.TOOK_THE_LEAD) { "Daar gaat mijn voorsprong! Goede inhaalrace." },

        t("nl_multi_1", CommentaryCategory.MULTI_WORD_COMBO) { "${it.wordCount} woorden in één beurt — knap vakwerk!" },
        t("nl_multi_2", CommentaryCategory.MULTI_WORD_COMBO) { "Een ${it.wordCount}-woordencombo rond „${it.primaryWord}” — heel slim!" },
        t("nl_multi_3", CommentaryCategory.MULTI_WORD_COMBO) { "Mooi parallel spel: ${it.wordCount} woorden voor ${it.scoreDelta} punten!" },
        t("nl_multi_4", CommentaryCategory.MULTI_WORD_COMBO) { "Elke steen dubbel benut met die ${it.wordCount} woorden!" },

        t("nl_dw_1", CommentaryCategory.DOUBLE_WORD_PLAY) { "„${it.primaryWord}” verdubbelen voor ${it.scoreDelta} punten — slim geplaatst!" },
        t("nl_dw_2", CommentaryCategory.DOUBLE_WORD_PLAY) { "Dat 2W-vakje net voor mijn neus weggekaapt — netjes." },
        t("nl_dw_3", CommentaryCategory.DOUBLE_WORD_PLAY) { "Goed gezien om „${it.primaryWord}” op de Dubbele Woordwaarde te leggen!" },
        t("nl_dw_4", CommentaryCategory.DOUBLE_WORD_PLAY) { "Die Dubbele Woordwaarde laat „${it.primaryWord}” extra tellen!" },

        t("nl_open_1", CommentaryCategory.OPENING_MOVE) { "„${it.primaryWord}” als aftrap! Veel speelplezier!" },
        t("nl_open_2", CommentaryCategory.OPENING_MOVE) { "We zijn begonnen! Sterke opening met „${it.primaryWord}”." },
        t("nl_open_3", CommentaryCategory.OPENING_MOVE) { "Goed begin met „${it.primaryWord}” (+${it.scoreDelta}) — laat het spel beginnen!" },
        t("nl_open_4", CommentaryCategory.OPENING_MOVE) { "Eerste woord op het centrale startvak: „${it.primaryWord}”!" },

        t("nl_close_1", CommentaryCategory.CLOSE_GAME) { "Nek aan nek! Elk puntje telt nu." },
        t("nl_close_2", CommentaryCategory.CLOSE_GAME) { "Wat een spannende partij — het kan alle kanten op!" },
        t("nl_close_3", CommentaryCategory.CLOSE_GAME) { "„${it.primaryWord}” houdt het verschil flinterdun!" },
        t("nl_close_4", CommentaryCategory.CLOSE_GAME) { "We geven elkaar geen duimbreed toe — heerlijk duel!" },

        t("nl_swap_1", CommentaryCategory.HUMAN_SWAPPED) { "Verse letters pakken? Soms is ruilen de slimste zet." },
        t("nl_swap_2", CommentaryCategory.HUMAN_SWAPPED) { "Even vissen in de zak naar beter geluk — heel herkenbaar!" },
        t("nl_swap_3", CommentaryCategory.HUMAN_SWAPPED) { v ->
            val cnt = if (v.swapCount == 1) "één steen" else "${v.swapCount} stenen"
            "Je ruilt $cnt — vast bezig met een groot plan voor de volgende beurt!"
        },
        t("nl_swap_4", CommentaryCategory.HUMAN_SWAPPED) { "Nieuwe letters onderweg! Eens kijken wat ik ondertussen kan leggen." },

        t("nl_pass_1", CommentaryCategory.HUMAN_PASSED) { "Een beurt passen? Geen probleem — ik kijk of ik ruimte kan maken." },
        t("nl_pass_2", CommentaryCategory.HUMAN_PASSED) { "Lastig bord op dit moment! Eens zien of ik het los krijg." },
        t("nl_pass_3", CommentaryCategory.HUMAN_PASSED) { "Even op adem komen — dan ben ik weer!" },
        t("nl_pass_4", CommentaryCategory.HUMAN_PASSED) { "Geduld loont soms. Ik kijk wat ik kan spelen!" },

        t("nl_gen_1", CommentaryCategory.GENERAL_PLAY) { "Mooi woord — „${it.primaryWord}” voor ${it.scoreDelta} punten!" },
        t("nl_gen_2", CommentaryCategory.GENERAL_PLAY) { "Goed gevonden met „${it.primaryWord}”! Even een antwoord bedenken." },
        t("nl_gen_3", CommentaryCategory.GENERAL_PLAY) { "„${it.primaryWord}” past daar keurig tussen." },
        t("nl_gen_4", CommentaryCategory.GENERAL_PLAY) { "Degelijke zet: +${it.scoreDelta} punten met „${it.primaryWord}”. Mijn beurt!" },
        t("nl_gen_5", CommentaryCategory.GENERAL_PLAY) { "Strak neergelegd met „${it.primaryWord}”!" }
    )

    private val polish: List<CommentaryTemplate> = listOf(
        t("pl_pal_1", CommentaryCategory.PALINDROME_TRIPLE) { v ->
            val w = v.mirrorWord ?: v.primaryWord
            "Potrójny palindrom „$w”! Tak samo od przodu i od tyłu — mistrzostwo!"
        },
        t("pl_pal_2", CommentaryCategory.PALINDROME_TRIPLE) { v ->
            val w = v.mirrorWord ?: v.primaryWord
            "„$w” ×3! Palindrom za potrójne punkty (+${v.scoreDelta} pkt) robi wrażenie."
        },
        t("pl_pal_3", CommentaryCategory.PALINDROME_TRIPLE) { v ->
            val w = v.mirrorWord ?: v.primaryWord
            "Idealna symetria! „$w” zgarnia premię palindromową ×3."
        },
        t("pl_bidir_1", CommentaryCategory.BIDIRECTIONAL_DOUBLE) { v ->
            val w = v.mirrorWord ?: v.primaryWord
            val pair = v.reverseWord?.let { "$w / $it" } ?: w
            "Dwa słowa w jednym! „$pair” liczy się podwójnie (+${v.scoreDelta} pkt)!"
        },
        t("pl_bidir_2", CommentaryCategory.BIDIRECTIONAL_DOUBLE) { v ->
            val w = v.mirrorWord ?: v.primaryWord
            val pair = v.reverseWord?.let { "„$w” i „$it”" } ?: "„$w”"
            "Sprytne lustrzane zagranie! $pair w obie strony podwaja wynik."
        },
        t("pl_bidir_3", CommentaryCategory.BIDIRECTIONAL_DOUBLE) { v ->
            val w = v.mirrorWord ?: v.primaryWord
            "Dwukierunkowa premia ×2 ze słowem „$w” — świetne oko!"
        },
        t("pl_bingo_1", CommentaryCategory.FULL_RACK_BINGO) { "Wow, cały stojak w jednym ruchu ze słowem „${it.primaryWord}” za ${it.scoreDelta} pkt! Czapki z głów!" },
        t("pl_bingo_2", CommentaryCategory.FULL_RACK_BINGO) { "Wszystkie litery naraz z „${it.primaryWord}”? Co za popis!" },
        t("pl_bingo_3", CommentaryCategory.FULL_RACK_BINGO) { "${it.scoreDelta} punktów w jednym ruchu — „${it.primaryWord}” wstrząsnęło planszą!" },
        t("pl_bingo_4", CommentaryCategory.FULL_RACK_BINGO) { "Klasyczna premia za pełny stojak z „${it.primaryWord}”! Świetny ruch." },

        t("pl_block_tw_1", CommentaryCategory.BLOCKED_TRIPLE_WORD) { "Hej! Miałem oko na tę Potrójną Premię Słowną!" },
        t("pl_block_tw_2", CommentaryCategory.BLOCKED_TRIPLE_WORD) { "Sprytna obrona — zablokowałeś pole 3W tuż przede mną." },
        t("pl_block_tw_3", CommentaryCategory.BLOCKED_TRIPLE_WORD) { "Przebiegły ruch z „${it.primaryWord}” prosto przez moje ulubione 3W!" },
        t("pl_block_tw_4", CommentaryCategory.BLOCKED_TRIPLE_WORD) { "Po premii 3W! Pora na plan B." },

        t("pl_open_tw_1", CommentaryCategory.OPENED_TRIPLE_WORD) { "Oho, zostawić otwarte pole 3W? Odważna strategia!" },
        t("pl_open_tw_2", CommentaryCategory.OPENED_TRIPLE_WORD) { "„${it.primaryWord}” otwiera drogę tuż obok Potrójnej Premii Słownej!" },
        t("pl_open_tw_3", CommentaryCategory.OPENED_TRIPLE_WORD) { "Bardzo hojnie z Twojej strony zostawić to 3W wolne!" },
        t("pl_open_tw_4", CommentaryCategory.OPENED_TRIPLE_WORD) { "To wolne pole 3W świeci teraz jak neon!" },

        t("pl_hook_1", CommentaryCategory.SETUP_EASY_PLURAL_OR_HOOK) { v ->
            val w = v.hookWord ?: v.primaryWord
            val b = v.hookBonusLabel?.let { " prosto na $it" } ?: ""
            "Zostawić łatwe przedłużenie przy „$w”$b — odważny ruch!"
        },
        t("pl_hook_2", CommentaryCategory.SETUP_EASY_PLURAL_OR_HOOK) { "„${it.hookWord ?: it.primaryWord}” aż się prosi o dołożenie litery!" },
        t("pl_hook_3", CommentaryCategory.SETUP_EASY_PLURAL_OR_HOOK) { "Fajne słowo „${it.hookWord ?: it.primaryWord}”, choć wolne pole obok bardzo kusi!" },
        t("pl_hook_4", CommentaryCategory.SETUP_EASY_PLURAL_OR_HOOK) { "To miejsce obok „${it.hookWord ?: it.primaryWord}” wręcz do mnie macha!" },

        t("pl_huge_1", CommentaryCategory.HUGE_SCORE) { "${it.scoreDelta} punktów za „${it.primaryWord}”! Mocne uderzenie." },
        t("pl_huge_2", CommentaryCategory.HUGE_SCORE) { "Imponujące! „${it.primaryWord}” (+${it.scoreDelta} pkt) podkręca tempo." },
        t("pl_huge_3", CommentaryCategory.HUGE_SCORE) { "Ale skok na tablicy wyników! +${it.scoreDelta} za „${it.primaryWord}”!" },
        t("pl_huge_4", CommentaryCategory.HUGE_SCORE) { "Brawo! ${it.scoreDelta} punktów w jednej turze trudno przebić." },

        t("pl_rare_1", CommentaryCategory.RARE_HIGH_VALUE_TILE) { "Świetnie użyta litera „${it.rareLetter}” w słowie „${it.primaryWord}”!" },
        t("pl_rare_2", CommentaryCategory.RARE_HIGH_VALUE_TILE) { "Cenna płytka „${it.rareLetter}” od razu w akcji — dobre oko!" },
        t("pl_rare_3", CommentaryCategory.RARE_HIGH_VALUE_TILE) { "Ta litera „${it.rareLetter}” ma sporą moc w „${it.primaryWord}”!" },
        t("pl_rare_4", CommentaryCategory.RARE_HIGH_VALUE_TILE) { "Idealne miejsce na „${it.rareLetter}” — „${it.primaryWord}” pasuje jak ulał." },

        t("pl_lead_1", CommentaryCategory.TOOK_THE_LEAD) { "I proszę — „${it.primaryWord}” daje Ci prowadzenie!" },
        t("pl_lead_2", CommentaryCategory.TOOK_THE_LEAD) { "Hej, wysunąłeś się na prowadzenie! Czas się skupić." },
        t("pl_lead_3", CommentaryCategory.TOOK_THE_LEAD) { "„${it.primaryWord}” odwraca wynik! Podejmuję wyzwanie." },
        t("pl_lead_4", CommentaryCategory.TOOK_THE_LEAD) { "Moja przewaga zniknęła! Dobry zryw." },

        t("pl_multi_1", CommentaryCategory.MULTI_WORD_COMBO) { "${it.wordCount} słowa w jednej turze — kunsztowna robota!" },
        t("pl_multi_2", CommentaryCategory.MULTI_WORD_COMBO) { "Kombinacja ${it.wordCount} słów wokół „${it.primaryWord}” — sprytnie!" },
        t("pl_multi_3", CommentaryCategory.MULTI_WORD_COMBO) { "Świetne ułożenie równoległe: ${it.wordCount} słowa za ${it.scoreDelta} pkt!" },
        t("pl_multi_4", CommentaryCategory.MULTI_WORD_COMBO) { "Każda litera pracuje podwójnie przy tych ${it.wordCount} słowach!" },

        t("pl_dw_1", CommentaryCategory.DOUBLE_WORD_PLAY) { "Podwojenie „${it.primaryWord}” za ${it.scoreDelta} pkt — sprytne zagranie!" },
        t("pl_dw_2", CommentaryCategory.DOUBLE_WORD_PLAY) { "Zająłeś Podwójną Premię Słowną przede mną — nieźle." },
        t("pl_dw_3", CommentaryCategory.DOUBLE_WORD_PLAY) { "Dobre oko, żeby trafić z „${it.primaryWord}” prosto w 2W!" },
        t("pl_dw_4", CommentaryCategory.DOUBLE_WORD_PLAY) { "Ta premia 2W sprawiła, że „${it.primaryWord}” naprawdę zabłysło!" },

        t("pl_open_1", CommentaryCategory.OPENING_MOVE) { "„${it.primaryWord}” na początek! Powodzenia w grze!" },
        t("pl_open_2", CommentaryCategory.OPENING_MOVE) { "Zaczynamy! Solidne otwarcie ze słowem „${it.primaryWord}”." },
        t("pl_open_3", CommentaryCategory.OPENING_MOVE) { "Mocny start z „${it.primaryWord}” (+${it.scoreDelta} pkt) — gramy!" },
        t("pl_open_4", CommentaryCategory.OPENING_MOVE) { "Pierwsze słowo na polu startowym: „${it.primaryWord}”! Zaczynamy." },

        t("pl_close_1", CommentaryCategory.CLOSE_GAME) { "Łeb w łeb! Teraz liczy się każdy punkt." },
        t("pl_close_2", CommentaryCategory.CLOSE_GAME) { "Ale zacięty mecz — wszystko może się zdarzyć!" },
        t("pl_close_3", CommentaryCategory.CLOSE_GAME) { "„${it.primaryWord}” utrzymuje minimalną różnicę!" },
        t("pl_close_4", CommentaryCategory.CLOSE_GAME) { "Idziemy punkt za punkt — świetna walka!" },

        t("pl_swap_1", CommentaryCategory.HUMAN_SWAPPED) { "Wymiana po świeże litery? Czasem to najmądrzejszy ruch." },
        t("pl_swap_2", CommentaryCategory.HUMAN_SWAPPED) { "Szukasz lepszego losu w worku — znam to!" },
        t("pl_swap_3", CommentaryCategory.HUMAN_SWAPPED) { v ->
            val cnt = if (v.swapCount == 1) "jedną płytkę" else "${v.swapCount} płytek"
            "Wymieniasz $cnt — pewnie szykujesz coś dużego na następną turę!"
        },
        t("pl_swap_4", CommentaryCategory.HUMAN_SWAPPED) { "Świeże litery w drodze! Zobaczmy, co zagram w międzyczasie." },

        t("pl_pass_1", CommentaryCategory.HUMAN_PASSED) { "Pasujesz? Żaden problem — spróbuję trochę otworzyć planszę." },
        t("pl_pass_2", CommentaryCategory.HUMAN_PASSED) { "Ciasno teraz na planszy! Zobaczmy, czy uda się coś ruszyć." },
        t("pl_pass_3", CommentaryCategory.HUMAN_PASSED) { "Chwila oddechu — teraz moja kolej!" },
        t("pl_pass_4", CommentaryCategory.HUMAN_PASSED) { "Czasem cierpliwość popłaca. Zobaczmy, co uda mi się ułożyć!" },

        t("pl_gen_1", CommentaryCategory.GENERAL_PLAY) { "Ładne słowo — „${it.primaryWord}” za ${it.scoreDelta} punktów!" },
        t("pl_gen_2", CommentaryCategory.GENERAL_PLAY) { "Dobry ruch z „${it.primaryWord}”! Poszukam odpowiedzi." },
        t("pl_gen_3", CommentaryCategory.GENERAL_PLAY) { "„${it.primaryWord}” pasuje tu znakomicie." },
        t("pl_gen_4", CommentaryCategory.GENERAL_PLAY) { "Solidne +${it.scoreDelta} pkt za „${it.primaryWord}”. Moja kolej!" },
        t("pl_gen_5", CommentaryCategory.GENERAL_PLAY) { "Czyste ułożenie ze słowem „${it.primaryWord}”!" }
    )

    private val swedish: List<CommentaryTemplate> = listOf(
        t("sv_pal_1", CommentaryCategory.PALINDROME_TRIPLE) { v ->
            val w = v.mirrorWord ?: v.primaryWord
            "En trippelpalindrom med ”$w”! Samma framlänges och baklänges — ren konst!"
        },
        t("sv_pal_2", CommentaryCategory.PALINDROME_TRIPLE) { v ->
            val w = v.mirrorWord ?: v.primaryWord
            "”$w” ×3! Att sätta en palindrom för trippelpoäng (+${v.scoreDelta} p) är vasst."
        },
        t("sv_pal_3", CommentaryCategory.PALINDROME_TRIPLE) { v ->
            val w = v.mirrorWord ?: v.primaryWord
            "Perfekt symmetri! ”$w” kammar hem ×3-palindrombonusen."
        },
        t("sv_bidir_1", CommentaryCategory.BIDIRECTIONAL_DOUBLE) { v ->
            val w = v.mirrorWord ?: v.primaryWord
            val pair = v.reverseWord?.let { "$w / $it" } ?: w
            "Två ord i ett! ”$pair” ger dubbla poäng (+${v.scoreDelta} p)!"
        },
        t("sv_bidir_2", CommentaryCategory.BIDIRECTIONAL_DOUBLE) { v ->
            val w = v.mirrorWord ?: v.primaryWord
            val pair = v.reverseWord?.let { "”$w” och ”$it”" } ?: "”$w”"
            "Snyggt spegeldrag! $pair åt båda hållen dubblar poängen."
        },
        t("sv_bidir_3", CommentaryCategory.BIDIRECTIONAL_DOUBLE) { v ->
            val w = v.mirrorWord ?: v.primaryWord
            "Dubbelriktad bonus ×2 med ”$w” — skarpt öga!"
        },
        t("sv_bingo_1", CommentaryCategory.FULL_RACK_BINGO) { "Oj, hela brickstället tömt med ”${it.primaryWord}” för ${it.scoreDelta} poäng! Hatten av!" },
        t("sv_bingo_2", CommentaryCategory.FULL_RACK_BINGO) { "Alla bokstäver på en gång med ”${it.primaryWord}”? Vilket drag!" },
        t("sv_bingo_3", CommentaryCategory.FULL_RACK_BINGO) { "${it.scoreDelta} poäng i ett svep — ”${it.primaryWord}” skakade om brädet!" },
        t("sv_bingo_4", CommentaryCategory.FULL_RACK_BINGO) { "En riktig full-ställsbonus med ”${it.primaryWord}”! Lysande spelat." },

        t("sv_block_tw_1", CommentaryCategory.BLOCKED_TRIPLE_WORD) { "Hallå! Jag spanade ju in den där Trippel Ordpoäng-rutan!" },
        t("sv_block_tw_2", CommentaryCategory.BLOCKED_TRIPLE_WORD) { "Smart försvar — du stängde 3W-rutan innan jag hann fram." },
        t("sv_block_tw_3", CommentaryCategory.BLOCKED_TRIPLE_WORD) { "Knepigt drag med ”${it.primaryWord}” rakt över min favorit-3W!" },
        t("sv_block_tw_4", CommentaryCategory.BLOCKED_TRIPLE_WORD) { "Där rök chansen på 3W! Dags för plan B." },

        t("sv_open_tw_1", CommentaryCategory.OPENED_TRIPLE_WORD) { "Oj, lämna en Trippel Ordpoäng vidöppen? Modig taktik!" },
        t("sv_open_tw_2", CommentaryCategory.OPENED_TRIPLE_WORD) { "”${it.primaryWord}” öppnar dörren precis bredvid en 3W-ruta!" },
        t("sv_open_tw_3", CommentaryCategory.OPENED_TRIPLE_WORD) { "Väldigt generöst att lämna den 3W-rutan öppen!" },
        t("sv_open_tw_4", CommentaryCategory.OPENED_TRIPLE_WORD) { "Den där lediga 3W-rutan lyser som en neonskylt nu!" },

        t("sv_hook_1", CommentaryCategory.SETUP_EASY_PLURAL_OR_HOOK) { v ->
            val w = v.hookWord ?: v.primaryWord
            val b = v.hookBonusLabel?.let { " rakt på $it" } ?: ""
            "Lämna en enkel förlängning på ”$w”$b — vågat drag!"
        },
        t("sv_hook_2", CommentaryCategory.SETUP_EASY_PLURAL_OR_HOOK) { "”${it.hookWord ?: it.primaryWord}” ser väldigt inbjudande ut att bygga vidare på!" },
        t("sv_hook_3", CommentaryCategory.SETUP_EASY_PLURAL_OR_HOOK) { "Fint ord ”${it.hookWord ?: it.primaryWord}”, men rutan intill är frestande!" },
        t("sv_hook_4", CommentaryCategory.SETUP_EASY_PLURAL_OR_HOOK) { "Den öppna rutan bredvid ”${it.hookWord ?: it.primaryWord}” vinkar åt mig!" },

        t("sv_huge_1", CommentaryCategory.HUGE_SCORE) { "${it.scoreDelta} poäng för ”${it.primaryWord}”! Det var en rejäl smäll." },
        t("sv_huge_2", CommentaryCategory.HUGE_SCORE) { "Imponerande! ”${it.primaryWord}” (+${it.scoreDelta} p) sätter press på mig." },
        t("sv_huge_3", CommentaryCategory.HUGE_SCORE) { "Vilket skutt på poängtavlan! +${it.scoreDelta} med ”${it.primaryWord}”!" },
        t("sv_huge_4", CommentaryCategory.HUGE_SCORE) { "Snyggt! ${it.scoreDelta} poäng på en runda är svårt att slå." },

        t("sv_rare_1", CommentaryCategory.RARE_HIGH_VALUE_TILE) { "Smidigt att få in ”${it.rareLetter}” i ”${it.primaryWord}”!" },
        t("sv_rare_2", CommentaryCategory.RARE_HIGH_VALUE_TILE) { "Använder högvärdiga ”${it.rareLetter}” direkt — väl funnet!" },
        t("sv_rare_3", CommentaryCategory.RARE_HIGH_VALUE_TILE) { "Den där ”${it.rareLetter}”-brickan ger rejäl skjuts åt ”${it.primaryWord}”!" },
        t("sv_rare_4", CommentaryCategory.RARE_HIGH_VALUE_TILE) { "Perfekt plats för ”${it.rareLetter}” — ”${it.primaryWord}” satt som handsken." },

        t("sv_lead_1", CommentaryCategory.TOOK_THE_LEAD) { "Och vips — ”${it.primaryWord}” tar dig upp i ledning!" },
        t("sv_lead_2", CommentaryCategory.TOOK_THE_LEAD) { "Hallå, du gled förbi! Dags för mig att skärpa mig." },
        t("sv_lead_3", CommentaryCategory.TOOK_THE_LEAD) { "”${it.primaryWord}” vänder matchen! Utmaning antagen." },
        t("sv_lead_4", CommentaryCategory.TOOK_THE_LEAD) { "Där försvann min ledning! Bra ryck." },

        t("sv_multi_1", CommentaryCategory.MULTI_WORD_COMBO) { "${it.wordCount} ord på en enda tur — snyggt hantverk!" },
        t("sv_multi_2", CommentaryCategory.MULTI_WORD_COMBO) { "En ${it.wordCount}-ordskombo med ”${it.primaryWord}” — riktigt skickligt!" },
        t("sv_multi_3", CommentaryCategory.MULTI_WORD_COMBO) { "Snyggt parallellspel: ${it.wordCount} ord för ${it.scoreDelta} poäng!" },
        t("sv_multi_4", CommentaryCategory.MULTI_WORD_COMBO) { "Dubbel utdelning på brickorna med ${it.wordCount} ord samtidigt!" },

        t("sv_dw_1", CommentaryCategory.DOUBLE_WORD_PLAY) { "Dubblar ”${it.primaryWord}” till ${it.scoreDelta} poäng — smart placering!" },
        t("sv_dw_2", CommentaryCategory.DOUBLE_WORD_PLAY) { "Du knep den Dubbla Ordpoängen före mig — snyggt gjort." },
        t("sv_dw_3", CommentaryCategory.DOUBLE_WORD_PLAY) { "Bra blick som landade ”${it.primaryWord}” mitt på 2W-rutan!" },
        t("sv_dw_4", CommentaryCategory.DOUBLE_WORD_PLAY) { "Den 2W-bonusen gav ”${it.primaryWord}” ordentlig tyngd!" },

        t("sv_open_1", CommentaryCategory.OPENING_MOVE) { "”${it.primaryWord}” för att dra igång! Ha ett fint parti!" },
        t("sv_open_2", CommentaryCategory.OPENING_MOVE) { "Nu är vi igång! Stabil öppning med ”${it.primaryWord}”." },
        t("sv_open_3", CommentaryCategory.OPENING_MOVE) { "Stark start med ”${it.primaryWord}” (+${it.scoreDelta}) — nu kör vi!" },
        t("sv_open_4", CommentaryCategory.OPENING_MOVE) { "Första ordet på startrutan i mitten: ”${it.primaryWord}”!" },

        t("sv_close_1", CommentaryCategory.CLOSE_GAME) { "Helt jämnt! Nu räknas varenda poäng." },
        t("sv_close_2", CommentaryCategory.CLOSE_GAME) { "Vilken rysare — det här kan gå hur som helst!" },
        t("sv_close_3", CommentaryCategory.CLOSE_GAME) { "”${it.primaryWord}” håller ställningen knivskarp!" },
        t("sv_close_4", CommentaryCategory.CLOSE_GAME) { "Inte mycket som skiljer oss åt — rolig match!" },

        t("sv_swap_1", CommentaryCategory.HUMAN_SWAPPED) { "Byter till nya bokstäver? Ibland är det smartaste draget." },
        t("sv_swap_2", CommentaryCategory.HUMAN_SWAPPED) { "Fiskar efter bättre tur i påsen — jag har varit där!" },
        t("sv_swap_3", CommentaryCategory.HUMAN_SWAPPED) { v ->
            val cnt = if (v.swapCount == 1) "en bricka" else "${v.swapCount} brickor"
            "Byter $cnt — jag gissar att du laddar för något stort nästa tur!"
        },
        t("sv_swap_4", CommentaryCategory.HUMAN_SWAPPED) { "Fräscha bokstäver på väg! Får se vad jag kan göra under tiden." },

        t("sv_pass_1", CommentaryCategory.HUMAN_PASSED) { "Passar du? Ingen fara — jag ska försöka öppna brädet lite." },
        t("sv_pass_2", CommentaryCategory.HUMAN_PASSED) { "Trångt på brädet just nu! Vi får se om jag kan få fart på det." },
        t("sv_pass_3", CommentaryCategory.HUMAN_PASSED) { "En liten andhämtning — då tar jag över!" },
        t("sv_pass_4", CommentaryCategory.HUMAN_PASSED) { "Ibland lönar sig tålamod. Låt oss se vad jag kan lägga!" },

        t("sv_gen_1", CommentaryCategory.GENERAL_PLAY) { "Fint ord — ”${it.primaryWord}” för ${it.scoreDelta} poäng!" },
        t("sv_gen_2", CommentaryCategory.GENERAL_PLAY) { "Bra fynd med ”${it.primaryWord}”! Låt mig fundera på ett svar." },
        t("sv_gen_3", CommentaryCategory.GENERAL_PLAY) { "”${it.primaryWord}” passar fint in där." },
        t("sv_gen_4", CommentaryCategory.GENERAL_PLAY) { "Stabilt drag: +${it.scoreDelta} poäng med ”${it.primaryWord}”. Min tur!" },
        t("sv_gen_5", CommentaryCategory.GENERAL_PLAY) { "Snygg placering med ”${it.primaryWord}”!" }
    )

    private val russian: List<CommentaryTemplate> = listOf(
        t("ru_pal_1", CommentaryCategory.PALINDROME_TRIPLE) { v ->
            val w = v.mirrorWord ?: v.primaryWord
            "Тройной палиндром «$w»! Читается одинаково туда и обратно — высший пилотаж!"
        },
        t("ru_pal_2", CommentaryCategory.PALINDROME_TRIPLE) { v ->
            val w = v.mirrorWord ?: v.primaryWord
            "«$w» ×3! Палиндром за тройные очки (+${v.scoreDelta}) — блестящий ход!"
        },
        t("ru_pal_3", CommentaryCategory.PALINDROME_TRIPLE) { v ->
            val w = v.mirrorWord ?: v.primaryWord
            "Идеальная симметрия! «$w» забирает тройной бонус палиндрома."
        },
        t("ru_bidir_1", CommentaryCategory.BIDIRECTIONAL_DOUBLE) { v ->
            val w = v.mirrorWord ?: v.primaryWord
            val pair = v.reverseWord?.let { "$w / $it" } ?: w
            "Два слова в одном! «$pair» приносит двойные очки (+${v.scoreDelta})!"
        },
        t("ru_bidir_2", CommentaryCategory.BIDIRECTIONAL_DOUBLE) { v ->
            val w = v.mirrorWord ?: v.primaryWord
            val pair = v.reverseWord?.let { "«$w» и «$it»" } ?: "«$w»"
            "Хитрый зеркальный ход! $pair в обе стороны удваивают счёт."
        },
        t("ru_bidir_3", CommentaryCategory.BIDIRECTIONAL_DOUBLE) { v ->
            val w = v.mirrorWord ?: v.primaryWord
            "Двойной бонус ×2 за слово в оба конца «$w» — отличный взгляд!"
        },
        t("ru_bingo_1", CommentaryCategory.FULL_RACK_BINGO) { "Вот это да — все буквы сразу со словом «${it.primaryWord}» на ${it.scoreDelta} очков! Снимаю шляпу!" },
        t("ru_bingo_2", CommentaryCategory.FULL_RACK_BINGO) { "Опустошить всю подставку словом «${it.primaryWord}»? Настоящий шедевр!" },
        t("ru_bingo_3", CommentaryCategory.FULL_RACK_BINGO) { "${it.scoreDelta} очков за один ход — «${it.primaryWord}» встряхнуло поле!" },
        t("ru_bingo_4", CommentaryCategory.FULL_RACK_BINGO) { "Классическое бинго со словом «${it.primaryWord}»! Блестяще!" },

        t("ru_block_tw_1", CommentaryCategory.BLOCKED_TRIPLE_WORD) { "Эй! Я как раз присматривался к этой клетке «Тройное слово»!" },
        t("ru_block_tw_2", CommentaryCategory.BLOCKED_TRIPLE_WORD) { "Отличная защита — закрыли «Тройное слово» прямо передо мной." },
        t("ru_block_tw_3", CommentaryCategory.BLOCKED_TRIPLE_WORD) { "Хитрый ход со словом «${it.primaryWord}» — прямо по моей любимой клетке 3W!" },
        t("ru_block_tw_4", CommentaryCategory.BLOCKED_TRIPLE_WORD) { "Прощай, «Тройное слово»! Пора переходить к плану Б." },

        t("ru_open_tw_1", CommentaryCategory.OPENED_TRIPLE_WORD) { "Ого, оставлять открытой клетку «Тройное слово»? Смело!" },
        t("ru_open_tw_2", CommentaryCategory.OPENED_TRIPLE_WORD) { "«${it.primaryWord}» открывает путь прямо рядом с «Тройным словом»!" },
        t("ru_open_tw_3", CommentaryCategory.OPENED_TRIPLE_WORD) { "Очень щедро с вашей стороны открыть это «Тройное слово»!" },
        t("ru_open_tw_4", CommentaryCategory.OPENED_TRIPLE_WORD) { "Эта свободная клетка «Тройное слово» прямо сияет на поле!" },

        t("ru_hook_1", CommentaryCategory.SETUP_EASY_PLURAL_OR_HOOK) { v ->
            val w = v.hookWord ?: v.primaryWord
            val b = v.hookBonusLabel?.let { " прямо на «$it»" } ?: ""
            "Оставить лёгкое продолжение у слова «$w»$b — смелый ход!"
        },
        t("ru_hook_2", CommentaryCategory.SETUP_EASY_PLURAL_OR_HOOK) { "К слову «${it.hookWord ?: it.primaryWord}» так и хочется дописать букву!" },
        t("ru_hook_3", CommentaryCategory.SETUP_EASY_PLURAL_OR_HOOK) { "Хорошее слово «${it.hookWord ?: it.primaryWord}», но свободная клетка рядом очень заманчива!" },
        t("ru_hook_4", CommentaryCategory.SETUP_EASY_PLURAL_OR_HOOK) { "Пустая клетка рядом с «${it.hookWord ?: it.primaryWord}» буквально машет мне рукой!" },

        t("ru_huge_1", CommentaryCategory.HUGE_SCORE) { "${it.scoreDelta} очков за «${it.primaryWord}»! Вот это мощный удар." },
        t("ru_huge_2", CommentaryCategory.HUGE_SCORE) { "Впечатляет! «${it.primaryWord}» (+${it.scoreDelta}) задаёт серьёзный темп." },
        t("ru_huge_3", CommentaryCategory.HUGE_SCORE) { "Какой рывок по очкам! +${it.scoreDelta} благодаря «${it.primaryWord}»!" },
        t("ru_huge_4", CommentaryCategory.HUGE_SCORE) { "Браво! ${it.scoreDelta} очков за один ход — непросто превзойти." },

        t("ru_rare_1", CommentaryCategory.RARE_HIGH_VALUE_TILE) { "Ловко пристроили букву «${it.rareLetter}» в слово «${it.primaryWord}»!" },
        t("ru_rare_2", CommentaryCategory.RARE_HIGH_VALUE_TILE) { "Дорогая буква «${it.rareLetter}» сразу в деле — отличный взгляд!" },
        t("ru_rare_3", CommentaryCategory.RARE_HIGH_VALUE_TILE) { "Эта «${it.rareLetter}» придала слову «${it.primaryWord}» солидный вес!" },
        t("ru_rare_4", CommentaryCategory.RARE_HIGH_VALUE_TILE) { "Прекрасное место для «${it.rareLetter}» — «${it.primaryWord}» легло идеально." },

        t("ru_lead_1", CommentaryCategory.TOOK_THE_LEAD) { "И вот — слово «${it.primaryWord}» выводит вас вперёд!" },
        t("ru_lead_2", CommentaryCategory.TOOK_THE_LEAD) { "Эй, вы вырвались в лидеры! Пора мне сосредоточиться." },
        t("ru_lead_3", CommentaryCategory.TOOK_THE_LEAD) { "«${it.primaryWord}» меняет лидера! Вызов принят." },
        t("ru_lead_4", CommentaryCategory.TOOK_THE_LEAD) { "Вот и ушло моё преимущество! Отличный рывок." },

        t("ru_multi_1", CommentaryCategory.MULTI_WORD_COMBO) { "Сразу ${it.wordCount} слова за один ход — тонкая работа!" },
        t("ru_multi_2", CommentaryCategory.MULTI_WORD_COMBO) { "Комбинация из ${it.wordCount} слов вокруг «${it.primaryWord}» — очень ловко!" },
        t("ru_multi_3", CommentaryCategory.MULTI_WORD_COMBO) { "Отличный параллельный ход: ${it.wordCount} слова на ${it.scoreDelta} очков!" },
        t("ru_multi_4", CommentaryCategory.MULTI_WORD_COMBO) { "Каждая буква сработала вдвойне в этих ${it.wordCount} словах!" },

        t("ru_dw_1", CommentaryCategory.DOUBLE_WORD_PLAY) { "Удвоили «${it.primaryWord}» на ${it.scoreDelta} очков — грамотный ход!" },
        t("ru_dw_2", CommentaryCategory.DOUBLE_WORD_PLAY) { "Забрали «Двойное слово» раньше меня — отлично сыграно." },
        t("ru_dw_3", CommentaryCategory.DOUBLE_WORD_PLAY) { "Точный расчёт: «${it.primaryWord}» прямо на «Двойном слове»!" },
        t("ru_dw_4", CommentaryCategory.DOUBLE_WORD_PLAY) { "Удвоение сделало слово «${it.primaryWord}» по-настоящему ценным!" },

        t("ru_open_1", CommentaryCategory.OPENING_MOVE) { "«${it.primaryWord}» для начала! Приятной игры!" },
        t("ru_open_2", CommentaryCategory.OPENING_MOVE) { "Поехали! Уверенный старт со словом «${it.primaryWord}»." },
        t("ru_open_3", CommentaryCategory.OPENING_MOVE) { "Бодрое начало: «${it.primaryWord}» (+${it.scoreDelta}) — погнали!" },
        t("ru_open_4", CommentaryCategory.OPENING_MOVE) { "Первое слово на центральной стартовой клетке: «${it.primaryWord}»!" },

        t("ru_close_1", CommentaryCategory.CLOSE_GAME) { "Ноздря в ноздрю! Сейчас важно каждое очко." },
        t("ru_close_2", CommentaryCategory.CLOSE_GAME) { "Какая плотная партия — победить может любой!" },
        t("ru_close_3", CommentaryCategory.CLOSE_GAME) { "«${it.primaryWord}» сохраняет минимальный разрыв!" },
        t("ru_close_4", CommentaryCategory.CLOSE_GAME) { "Идём очко в очко — отличное соперничество!" },

        t("ru_swap_1", CommentaryCategory.HUMAN_SWAPPED) { "Меняете буквы на свежие? Иногда это самое верное решение." },
        t("ru_swap_2", CommentaryCategory.HUMAN_SWAPPED) { "Попытка вытянуть удачу из мешочка — прекрасно понимаю!" },
        t("ru_swap_3", CommentaryCategory.HUMAN_SWAPPED) { v ->
            val cnt = if (v.swapCount == 1) "одну фишку" else "${v.swapCount} фиш."
            "Обмен ($cnt) — чувствую, вы готовите большой ход на следующий раз!"
        },
        t("ru_swap_4", CommentaryCategory.HUMAN_SWAPPED) { "Новые буквы уже в пути! Посмотрим, что я смогу сыграть пока." },

        t("ru_pass_1", CommentaryCategory.HUMAN_PASSED) { "Пропускаете ход? Не беда — попробую открыть поле." },
        t("ru_pass_2", CommentaryCategory.HUMAN_PASSED) { "Непростая позиция сейчас! Постараюсь оживить игру." },
        t("ru_pass_3", CommentaryCategory.HUMAN_PASSED) { "Небольшая передышка — теперь мой черёд!" },
        t("ru_pass_4", CommentaryCategory.HUMAN_PASSED) { "Иногда терпение окупается. Посмотрим, что найдётся у меня!" },

        t("ru_gen_1", CommentaryCategory.GENERAL_PLAY) { "Хорошее слово — «${it.primaryWord}» на ${it.scoreDelta} очков!" },
        t("ru_gen_2", CommentaryCategory.GENERAL_PLAY) { "Удачная находка «${it.primaryWord}»! Поищу достойный ответ." },
        t("ru_gen_3", CommentaryCategory.GENERAL_PLAY) { "«${it.primaryWord}» отлично вписалось сюда." },
        t("ru_gen_4", CommentaryCategory.GENERAL_PLAY) { "Уверенный ход: +${it.scoreDelta} очков за «${it.primaryWord}». Мой ход!" },
        t("ru_gen_5", CommentaryCategory.GENERAL_PLAY) { "Аккуратно выложено со словом «${it.primaryWord}»!" }
    )

    private val greek: List<CommentaryTemplate> = listOf(
        t("el_pal_1", CommentaryCategory.PALINDROME_TRIPLE) { v ->
            val w = v.mirrorWord ?: v.primaryWord
            "Τριπλό παλίνδρομο με «$w»! Ίδιο μπρος και πίσω — σκέτη μαγεία!"
        },
        t("el_pal_2", CommentaryCategory.PALINDROME_TRIPLE) { v ->
            val w = v.mirrorWord ?: v.primaryWord
            "«$w» ×3! Παλίνδρομο για τριπλούς πόντους (+${v.scoreDelta}) — εντυπωσιακό!"
        },
        t("el_pal_3", CommentaryCategory.PALINDROME_TRIPLE) { v ->
            val w = v.mirrorWord ?: v.primaryWord
            "Τέλεια συμμετρία! Το «$w» κερδίζει το τριπλό μπόνους παλινδρόμου."
        },
        t("el_bidir_1", CommentaryCategory.BIDIRECTIONAL_DOUBLE) { v ->
            val w = v.mirrorWord ?: v.primaryWord
            val pair = v.reverseWord?.let { "$w / $it" } ?: w
            "Δύο λέξεις σε μία! «$pair» μετράει διπλά (+${v.scoreDelta} πόντοι)!"
        },
        t("el_bidir_2", CommentaryCategory.BIDIRECTIONAL_DOUBLE) { v ->
            val w = v.mirrorWord ?: v.primaryWord
            val pair = v.reverseWord?.let { "«$w» και «$it»" } ?: "«$w»"
            "Έξυπνη κατοπτρική κίνηση! $pair και προς τις δύο κατευθύνσεις διπλασιάζουν το σκορ."
        },
        t("el_bidir_3", CommentaryCategory.BIDIRECTIONAL_DOUBLE) { v ->
            val w = v.mirrorWord ?: v.primaryWord
            "Αμφίδρομο μπόνους ×2 με «$w» — εξαιρετική παρατηρητικότητα!"
        },
        t("el_bingo_1", CommentaryCategory.FULL_RACK_BINGO) { "Ουάου, όλα τα γράμματα μαζί με τη λέξη «${it.primaryWord}» για ${it.scoreDelta} πόντους! Μπράβο σου!" },
        t("el_bingo_2", CommentaryCategory.FULL_RACK_BINGO) { "Άδειασες όλο το αναλόγιο με το «${it.primaryWord}»; Τι κίνηση!" },
        t("el_bingo_3", CommentaryCategory.FULL_RACK_BINGO) { "${it.scoreDelta} πόντοι σε έναν γύρο — το «${it.primaryWord}» άλλαξε το παιχνίδι!" },
        t("el_bingo_4", CommentaryCategory.FULL_RACK_BINGO) { "Εξαιρετικό μπόνους πλήρους αναλογίου με το «${it.primaryWord}»!" },

        t("el_block_tw_1", CommentaryCategory.BLOCKED_TRIPLE_WORD) { "Ε! Είχα βάλει στο μάτι εκείνο το τετράγωνο Τριπλής Λέξης!" },
        t("el_block_tw_2", CommentaryCategory.BLOCKED_TRIPLE_WORD) { "Έξυπνη άμυνα — έκλεισες την Τριπλή Λέξη πριν προλάβω." },
        t("el_block_tw_3", CommentaryCategory.BLOCKED_TRIPLE_WORD) { "Πονηρή κίνηση με το «${it.primaryWord}» πάνω στην αγαπημένη μου Τριπλή Λέξη!" },
        t("el_block_tw_4", CommentaryCategory.BLOCKED_TRIPLE_WORD) { "Πάει η Τριπλή Λέξη! Ώρα για το σχέδιο Β." },

        t("el_open_tw_1", CommentaryCategory.OPENED_TRIPLE_WORD) { "Ωχ, αφήνεις ανοιχτή μια Τριπλή Λέξη; Τολμηρή στρατηγική!" },
        t("el_open_tw_2", CommentaryCategory.OPENED_TRIPLE_WORD) { "Το «${it.primaryWord}» ανοίγει τον δρόμο δίπλα σε Τριπλή Λέξη!" },
        t("el_open_tw_3", CommentaryCategory.OPENED_TRIPLE_WORD) { "Πολύ γενναιόδωρο που άφησες ελεύθερη αυτή την Τριπλή Λέξη!" },
        t("el_open_tw_4", CommentaryCategory.OPENED_TRIPLE_WORD) { "Αυτό το ανοιχτό τετράγωνο Τριπλής Λέξης λάμπει σαν φάρος!" },

        t("el_hook_1", CommentaryCategory.SETUP_EASY_PLURAL_OR_HOOK) { v ->
            val w = v.hookWord ?: v.primaryWord
            val b = v.hookBonusLabel?.let { " πάνω σε $it" } ?: ""
            "Άφησες εύκολη επέκταση στο «$w»$b — τολμηρή κίνηση!"
        },
        t("el_hook_2", CommentaryCategory.SETUP_EASY_PLURAL_OR_HOOK) { "Το «${it.hookWord ?: it.primaryWord}» δείχνει πολύ δελεαστικό για επέκταση!" },
        t("el_hook_3", CommentaryCategory.SETUP_EASY_PLURAL_OR_HOOK) { "Ωραία λέξη «${it.hookWord ?: it.primaryWord}», αν και το κενό δίπλα βάζει ιδέες!" },
        t("el_hook_4", CommentaryCategory.SETUP_EASY_PLURAL_OR_HOOK) { "Αυτό το ελεύθερο τετράγωνο δίπλα στο «${it.hookWord ?: it.primaryWord}» με καλεί!" },

        t("el_huge_1", CommentaryCategory.HUGE_SCORE) { "${it.scoreDelta} πόντοι για το «${it.primaryWord}»! Δυνατό χτύπημα!" },
        t("el_huge_2", CommentaryCategory.HUGE_SCORE) { "Εντυπωσιακό! Το «${it.primaryWord}» (+${it.scoreDelta} π.) ανεβάζει την πίεση." },
        t("el_huge_3", CommentaryCategory.HUGE_SCORE) { "Τι άλμα στο σκορ! +${it.scoreDelta} με το «${it.primaryWord}»!" },
        t("el_huge_4", CommentaryCategory.HUGE_SCORE) { "Μπράβο! ${it.scoreDelta} πόντοι σε έναν γύρο δύσκολα ξεπερνιούνται." },

        t("el_rare_1", CommentaryCategory.RARE_HIGH_VALUE_TILE) { "Έξυπνη χρήση του «${it.rareLetter}» στη λέξη «${it.primaryWord}»!" },
        t("el_rare_2", CommentaryCategory.RARE_HIGH_VALUE_TILE) { "Έβαλες αμέσως το πολύτιμο «${it.rareLetter}» στο παιχνίδι — ωραίο μάτι!" },
        t("el_rare_3", CommentaryCategory.RARE_HIGH_VALUE_TILE) { "Αυτό το «${it.rareLetter}» έδωσε μεγάλη δύναμη στο «${it.primaryWord}»!" },
        t("el_rare_4", CommentaryCategory.RARE_HIGH_VALUE_TILE) { "Τέλεια θέση για το «${it.rareLetter}» — το «${it.primaryWord}» ταίριαξε γάντι." },

        t("el_lead_1", CommentaryCategory.TOOK_THE_LEAD) { "Και να, το «${it.primaryWord}» σε φέρνει μπροστά στο σκορ!" },
        t("el_lead_2", CommentaryCategory.TOOK_THE_LEAD) { "Ε, πέρασες μπροστά! Ώρα να συγκεντρωθώ." },
        t("el_lead_3", CommentaryCategory.TOOK_THE_LEAD) { "Το «${it.primaryWord}» γύρισε το σκορ! Δεκτή η πρόκληση." },
        t("el_lead_4", CommentaryCategory.TOOK_THE_LEAD) { "Πάει το προβάδισμά μου! Ωραία αντεπίθεση." },

        t("el_multi_1", CommentaryCategory.MULTI_WORD_COMBO) { "${it.wordCount} λέξεις σε έναν γύρο — εξαιρετική τεχνική!" },
        t("el_multi_2", CommentaryCategory.MULTI_WORD_COMBO) { "Συνδυασμός ${it.wordCount} λέξεων με βάση το «${it.primaryWord}» — πολύ έξυπνο!" },
        t("el_multi_3", CommentaryCategory.MULTI_WORD_COMBO) { "Ωραία παράλληλη κίνηση: ${it.wordCount} λέξεις για ${it.scoreDelta} πόντους!" },
        t("el_multi_4", CommentaryCategory.MULTI_WORD_COMBO) { "Αξιοποίησες κάθε γράμμα στο έπακρο με αυτές τις ${it.wordCount} λέξεις!" },

        t("el_dw_1", CommentaryCategory.DOUBLE_WORD_PLAY) { "Διπλασιάζοντας το «${it.primaryWord}» για ${it.scoreDelta} πόντους — έξυπνη τοποθέτηση!" },
        t("el_dw_2", CommentaryCategory.DOUBLE_WORD_PLAY) { "Πήρες τη Διπλή Λέξη πριν από μένα — μπράβο." },
        t("el_dw_3", CommentaryCategory.DOUBLE_WORD_PLAY) { "Καλό μάτι που έβαλες το «${it.primaryWord}» πάνω στη Διπλή Λέξη!" },
        t("el_dw_4", CommentaryCategory.DOUBLE_WORD_PLAY) { "Η Διπλή Λέξη έκανε το «${it.primaryWord}» να μετρήσει διπλά!" },

        t("el_open_1", CommentaryCategory.OPENING_MOVE) { "«${it.primaryWord}» για αρχή! Καλό παιχνίδι!" },
        t("el_open_2", CommentaryCategory.OPENING_MOVE) { "Ξεκινήσαμε! Πολύ ωραίο άνοιγμα με το «${it.primaryWord}»." },
        t("el_open_3", CommentaryCategory.OPENING_MOVE) { "Δυνατή αρχή με το «${it.primaryWord}» (+${it.scoreDelta}) — πάμε!" },
        t("el_open_4", CommentaryCategory.OPENING_MOVE) { "Πρώτη λέξη στο κεντρικό τετράγωνο εκκίνησης: «${it.primaryWord}»!" },

        t("el_close_1", CommentaryCategory.CLOSE_GAME) { "Πόντο με πόντο! Τώρα μετράει κάθε λεπτομέρεια." },
        t("el_close_2", CommentaryCategory.CLOSE_GAME) { "Τι αμφίρροπο παιχνίδι — όλα είναι ανοιχτά!" },
        t("el_close_3", CommentaryCategory.CLOSE_GAME) { "Το «${it.primaryWord}» κρατά τη διαφορά στον πόντο!" },
        t("el_close_4", CommentaryCategory.CLOSE_GAME) { "Μάχη σώμα με σώμα στο σκορ — υπέροχο παιχνίδι!" },

        t("el_swap_1", CommentaryCategory.HUMAN_SWAPPED) { "Αλλαγή για φρέσκα γράμματα; Μερικές φορές είναι η πιο έξυπνη κίνηση." },
        t("el_swap_2", CommentaryCategory.HUMAN_SWAPPED) { "Ψάχνοντας καλύτερη τύχη στο πουγκί — σε καταλαβαίνω απόλυτα!" },
        t("el_swap_3", CommentaryCategory.HUMAN_SWAPPED) { v ->
            val cnt = if (v.swapCount == 1) "ένα πλακίδιο" else "${v.swapCount} πλακίδια"
            "Αλλάζεις $cnt — σίγουρα ετοιμάζεις κάτι μεγάλο για τον επόμενο γύρο!"
        },
        t("el_swap_4", CommentaryCategory.HUMAN_SWAPPED) { "Φρέσκα γράμματα καθ' οδόν! Για να δω τι μπορώ να παίξω εγώ." },

        t("el_pass_1", CommentaryCategory.HUMAN_PASSED) { "Πάσο σε αυτόν τον γύρο; Κανένα πρόβλημα — θα προσπαθήσω να ανοίξω χώρο." },
        t("el_pass_2", CommentaryCategory.HUMAN_PASSED) { "Σφιχτό το ταμπλό τώρα! Για να δω αν μπορώ να το ξεμπλοκάρω." },
        t("el_pass_3", CommentaryCategory.HUMAN_PASSED) { "Μια μικρή ανάσα — σειρά μου τώρα!" },
        t("el_pass_4", CommentaryCategory.HUMAN_PASSED) { "Μερικές φορές η υπομονή ανταμείβεται. Πάμε να δούμε τι θα παίξω!" },

        t("el_gen_1", CommentaryCategory.GENERAL_PLAY) { "Ωραία λέξη — «${it.primaryWord}» για ${it.scoreDelta} πόντους!" },
        t("el_gen_2", CommentaryCategory.GENERAL_PLAY) { "Καλό εύρημα το «${it.primaryWord}»! Ψάχνω απάντηση." },
        t("el_gen_3", CommentaryCategory.GENERAL_PLAY) { "Το «${it.primaryWord}» ταίριαξε όμορφα εκεί." },
        t("el_gen_4", CommentaryCategory.GENERAL_PLAY) { "Σταθερή κίνηση: +${it.scoreDelta} πόντοι με το «${it.primaryWord}». Σειρά μου!" },
        t("el_gen_5", CommentaryCategory.GENERAL_PLAY) { "Καθαρή τοποθέτηση με το «${it.primaryWord}»!" }
    )

    private val ukrainian: List<CommentaryTemplate> = listOf(
        t("uk_pal_1", CommentaryCategory.PALINDROME_TRIPLE) { v ->
            val w = v.mirrorWord ?: v.primaryWord
            "Потрійний паліндром «$w»! Однаково в обидва боки — справжня майстерність!"
        },
        t("uk_pal_2", CommentaryCategory.PALINDROME_TRIPLE) { v ->
            val w = v.mirrorWord ?: v.primaryWord
            "«$w» ×3! Паліндром за потрійні бали (+${v.scoreDelta}) — блискучий хід!"
        },
        t("uk_pal_3", CommentaryCategory.PALINDROME_TRIPLE) { v ->
            val w = v.mirrorWord ?: v.primaryWord
            "Ідеальна симетрія! «$w» забирає потрійний бонус паліндрома."
        },
        t("uk_bidir_1", CommentaryCategory.BIDIRECTIONAL_DOUBLE) { v ->
            val w = v.mirrorWord ?: v.primaryWord
            val pair = v.reverseWord?.let { "$w / $it" } ?: w
            "Два слова в одному! «$pair» рахується вдвічі (+${v.scoreDelta} балів)!"
        },
        t("uk_bidir_2", CommentaryCategory.BIDIRECTIONAL_DOUBLE) { v ->
            val w = v.mirrorWord ?: v.primaryWord
            val pair = v.reverseWord?.let { "«$w» та «$it»" } ?: "«$w»"
            "Хитрий дзеркальний хід! $pair в обидва боки подвоюють рахунок."
        },
        t("uk_bidir_3", CommentaryCategory.BIDIRECTIONAL_DOUBLE) { v ->
            val w = v.mirrorWord ?: v.primaryWord
            "Двосторонній бонус ×2 зі словом «$w» — гостре око!"
        },
        t("uk_bingo_1", CommentaryCategory.FULL_RACK_BINGO) { "Ого! Усі фішки за один хід словом «${it.primaryWord}» на ${it.scoreDelta} балів — знімаю капелюха!" },
        t("uk_bingo_2", CommentaryCategory.FULL_RACK_BINGO) { "Спорожнити всю підставку словом «${it.primaryWord}»? Оце майстерність!" },
        t("uk_bingo_3", CommentaryCategory.FULL_RACK_BINGO) { "${it.scoreDelta} балів за один хід — «${it.primaryWord}» просто приголомшує!" },
        t("uk_bingo_4", CommentaryCategory.FULL_RACK_BINGO) { "Усі фішки одразу в «${it.primaryWord}»! Блискучий хід." },

        t("uk_block_tw_1", CommentaryCategory.BLOCKED_TRIPLE_WORD) { "Ей! Я саме накинув оком на ту клітинку «Потрійне слово»!" },
        t("uk_block_tw_2", CommentaryCategory.BLOCKED_TRIPLE_WORD) { "Розумний захист — закрили «Потрійне слово» раніше за мене." },
        t("uk_block_tw_3", CommentaryCategory.BLOCKED_TRIPLE_WORD) { "Хитрий хід словом «${it.primaryWord}» прямо на моєму улюбленому «Потрійному слові»!" },
        t("uk_block_tw_4", CommentaryCategory.BLOCKED_TRIPLE_WORD) { "Прощавай, «Потрійне слово»! Час думати про план Б." },

        t("uk_open_tw_1", CommentaryCategory.OPENED_TRIPLE_WORD) { "Ой, залишати відкритим «Потрійне слово» — сміливий ризик!" },
        t("uk_open_tw_2", CommentaryCategory.OPENED_TRIPLE_WORD) { "Слово «${it.primaryWord}» відкриває шлях просто поруч із «Потрійним словом»!" },
        t("uk_open_tw_3", CommentaryCategory.OPENED_TRIPLE_WORD) { "Як щедро залишити «Потрійне слово» вільним — подивимось, що вийде!" },
        t("uk_open_tw_4", CommentaryCategory.OPENED_TRIPLE_WORD) { "Ця відкрита клітинка «Потрійне слово» світиться, мов маяк." },

        t("uk_hook_1", CommentaryCategory.SETUP_EASY_PLURAL_OR_HOOK) { v ->
            val w = v.hookWord ?: v.primaryWord
            val b = v.hookBonusLabel?.let { " прямо на «$it»" } ?: ""
            "Залишати зручне продовження біля «$w»$b — відважна гра!"
        },
        t("uk_hook_2", CommentaryCategory.SETUP_EASY_PLURAL_OR_HOOK) { "Слово «${it.hookWord ?: it.primaryWord}» так і проситься, щоб його подовжили!" },
        t("uk_hook_3", CommentaryCategory.SETUP_EASY_PLURAL_OR_HOOK) { "Гарне слово «${it.hookWord ?: it.primaryWord}», хоч порожня клітинка поруч і надихає на ідеї." },
        t("uk_hook_4", CommentaryCategory.SETUP_EASY_PLURAL_OR_HOOK) { "Ота вільна клітинка біля «${it.hookWord ?: it.primaryWord}» ніби махає мені рукою!" },

        t("uk_huge_1", CommentaryCategory.HUGE_SCORE) { "${it.scoreDelta} балів за «${it.primaryWord}»! Потужний удар!" },
        t("uk_huge_2", CommentaryCategory.HUGE_SCORE) { "Вражає! «${it.primaryWord}» (+${it.scoreDelta} б.) додає напруги." },
        t("uk_huge_3", CommentaryCategory.HUGE_SCORE) { "Який стрибок у рахунку! +${it.scoreDelta} зі словом «${it.primaryWord}»." },
        t("uk_huge_4", CommentaryCategory.HUGE_SCORE) { "Браво! ${it.scoreDelta} балів за один хід перевершити непросто." },

        t("uk_rare_1", CommentaryCategory.RARE_HIGH_VALUE_TILE) { "Влучно зіграна літера «${it.rareLetter}» у слові «${it.primaryWord}»!" },
        t("uk_rare_2", CommentaryCategory.RARE_HIGH_VALUE_TILE) { "Одразу пустити в діло коштовну «${it.rareLetter}» — чудове око!" },
        t("uk_rare_3", CommentaryCategory.RARE_HIGH_VALUE_TILE) { "Ця «${it.rareLetter}» надала слову «${it.primaryWord}» неабиякої сили!" },
        t("uk_rare_4", CommentaryCategory.RARE_HIGH_VALUE_TILE) { "Ідеальне місце для «${it.rareLetter}» — «${it.primaryWord}» стало як рідне." },

        t("uk_lead_1", CommentaryCategory.TOOK_THE_LEAD) { "І ось «${it.primaryWord}» виводить вас уперед!" },
        t("uk_lead_2", CommentaryCategory.TOOK_THE_LEAD) { "Ого, ви перехопили лідерство! Час зосередитися." },
        t("uk_lead_3", CommentaryCategory.TOOK_THE_LEAD) { "Слово «${it.primaryWord}» перевернуло рахунок! Виклик прийнято." },
        t("uk_lead_4", CommentaryCategory.TOOK_THE_LEAD) { "Оце так — моя перевага зникла! Чудова відповідь." },

        t("uk_multi_1", CommentaryCategory.MULTI_WORD_COMBO) { "${it.wordCount} слова за один хід — вишукана комбінація!" },
        t("uk_multi_2", CommentaryCategory.MULTI_WORD_COMBO) { "Зв’язка з ${it.wordCount} слів навколо «${it.primaryWord}» — дуже кмітливо!" },
        t("uk_multi_3", CommentaryCategory.MULTI_WORD_COMBO) { "Гарна паралельна гра: ${it.wordCount} слова на ${it.scoreDelta} балів!" },
        t("uk_multi_4", CommentaryCategory.MULTI_WORD_COMBO) { "Витиснули максимум із кожної клітинки цією комбінацією з ${it.wordCount} слів." },

        t("uk_dw_1", CommentaryCategory.DOUBLE_WORD_PLAY) { "Подвоїли «${it.primaryWord}» на ${it.scoreDelta} балів — влучне розташування!" },
        t("uk_dw_2", CommentaryCategory.DOUBLE_WORD_PLAY) { "Встигли зайняти «Подвійне слово» раніше за мене — молодці." },
        t("uk_dw_3", CommentaryCategory.DOUBLE_WORD_PLAY) { "Гарне око: поклали «${it.primaryWord}» просто на «Подвійне слово»!" },
        t("uk_dw_4", CommentaryCategory.DOUBLE_WORD_PLAY) { "«Подвійне слово» зробило «${it.primaryWord}» вдвічі ціннішим!" },

        t("uk_open_1", CommentaryCategory.OPENING_MOVE) { "«${it.primaryWord}» на старті! Бажаю гарної гри!" },
        t("uk_open_2", CommentaryCategory.OPENING_MOVE) { "Поїхали! Дуже приємний початок зі словом «${it.primaryWord}»." },
        t("uk_open_3", CommentaryCategory.OPENING_MOVE) { "Упевнений старт: «${it.primaryWord}» (+${it.scoreDelta}) — погнали!" },
        t("uk_open_4", CommentaryCategory.OPENING_MOVE) { "Перше слово на центральній стартовій клітинці: «${it.primaryWord}»!" },

        t("uk_close_1", CommentaryCategory.CLOSE_GAME) { "Ідемо ніздря в ніздрю! Тепер важливий кожен бал." },
        t("uk_close_2", CommentaryCategory.CLOSE_GAME) { "Яка напружена партія — усе ще попереду!" },
        t("uk_close_3", CommentaryCategory.CLOSE_GAME) { "Слово «${it.primaryWord}» тримає рахунок максимально щільним!" },
        t("uk_close_4", CommentaryCategory.CLOSE_GAME) { "Рівна боротьба за кожен бал — грати одне задоволення!" },

        t("uk_swap_1", CommentaryCategory.HUMAN_SWAPPED) { "Оновлюєте фішки? Іноді це наймудріший хід." },
        t("uk_swap_2", CommentaryCategory.HUMAN_SWAPPED) { "Пошук кращої вдачі в мішечку — чудово вас розумію!" },
        t("uk_swap_3", CommentaryCategory.HUMAN_SWAPPED) { v ->
            val cnt = when {
                v.swapCount == 1 -> "одну фішку"
                v.swapCount in 2..4 -> "${v.swapCount} фішки"
                else -> "${v.swapCount} фішок"
            }
            "Обмін на $cnt — напевно готуєте щось гучне на наступний хід!"
        },
        t("uk_swap_4", CommentaryCategory.HUMAN_SWAPPED) { "Свіжі фішки вже в дорозі! Подивлюся, що я зможу скласти." },

        t("uk_pass_1", CommentaryCategory.HUMAN_PASSED) { "Пропускаєте хід? Нічого страшного — спробую відкрити поле." },
        t("uk_pass_2", CommentaryCategory.HUMAN_PASSED) { "На полі зараз тіснувато! Побачимо, чи вдасться мені його розворушити." },
        t("uk_pass_3", CommentaryCategory.HUMAN_PASSED) { "Невеликий перепочинок — тепер моя черга!" },
        t("uk_pass_4", CommentaryCategory.HUMAN_PASSED) { "Іноді терпіння себе виправдовує. Подивимося, що зіграю я!" },

        t("uk_gen_1", CommentaryCategory.GENERAL_PLAY) { "Гарне слово — «${it.primaryWord}» на ${it.scoreDelta} балів!" },
        t("uk_gen_2", CommentaryCategory.GENERAL_PLAY) { "Влучна знахідка «${it.primaryWord}»! Шукаю відповідь." },
        t("uk_gen_3", CommentaryCategory.GENERAL_PLAY) { "«${it.primaryWord}» чудово вписалося на це місце." },
        t("uk_gen_4", CommentaryCategory.GENERAL_PLAY) { "Упевнений хід: +${it.scoreDelta} балів за «${it.primaryWord}». Мій хід!" },
        t("uk_gen_5", CommentaryCategory.GENERAL_PLAY) { "Охайна розкладка зі словом «${it.primaryWord}»!" }
    )

    private val mandarin: List<CommentaryTemplate> = listOf(
        t("zh_pal_1", CommentaryCategory.PALINDROME_TRIPLE) { v ->
            val w = v.mirrorWord ?: v.primaryWord
            "三倍回文词“$w”！正读反读都一样，太惊艳了！"
        },
        t("zh_pal_2", CommentaryCategory.PALINDROME_TRIPLE) { v ->
            val w = v.mirrorWord ?: v.primaryWord
            "“$w” ×3！打出回文拿三倍分（+${v.scoreDelta} 分），真是高手！"
        },
        t("zh_pal_3", CommentaryCategory.PALINDROME_TRIPLE) { v ->
            val w = v.mirrorWord ?: v.primaryWord
            "完美对称！“$w”直接拿下 ×3 回文加成！"
        },
        t("zh_bidir_1", CommentaryCategory.BIDIRECTIONAL_DOUBLE) { v ->
            val w = v.mirrorWord ?: v.primaryWord
            val pair = v.reverseWord?.let { "$w / $it" } ?: w
            "一词两读！“$pair”双倍得分（+${v.scoreDelta} 分）！"
        },
        t("zh_bidir_2", CommentaryCategory.BIDIRECTIONAL_DOUBLE) { v ->
            val w = v.mirrorWord ?: v.primaryWord
            val pair = v.reverseWord?.let { "“$w”和“$it”" } ?: "“$w”"
            "好巧妙的镜像走法！$pair 正反成词直接翻倍！"
        },
        t("zh_bidir_3", CommentaryCategory.BIDIRECTIONAL_DOUBLE) { v ->
            val w = v.mirrorWord ?: v.primaryWord
            "双向成词 ×2 加成到手，“$w”这一步太敏锐了！"
        },
        t("zh_bingo_1", CommentaryCategory.FULL_RACK_BINGO) { "哇！一口气用“${it.primaryWord}”清空整副牌架，拿下 ${it.scoreDelta} 分，佩服！" },
        t("zh_bingo_2", CommentaryCategory.FULL_RACK_BINGO) { "用“${it.primaryWord}”把所有牌全打出去？太精彩了！" },
        t("zh_bingo_3", CommentaryCategory.FULL_RACK_BINGO) { "这一步直接拿了 ${it.scoreDelta} 分，“${it.primaryWord}”真是惊艳全场！" },
        t("zh_bingo_4", CommentaryCategory.FULL_RACK_BINGO) { "满手清空凑出“${it.primaryWord}”！漂漂亮亮的一手。" },

        t("zh_block_tw_1", CommentaryCategory.BLOCKED_TRIPLE_WORD) { "哎呀！我正盯着那个三倍词分格呢！" },
        t("zh_block_tw_2", CommentaryCategory.BLOCKED_TRIPLE_WORD) { "防守得真妙，抢先一步把三倍词分格给堵住了。" },
        t("zh_block_tw_3", CommentaryCategory.BLOCKED_TRIPLE_WORD) { "真机灵，用“${it.primaryWord}”刚好占了我最喜欢的三倍词分格！" },
        t("zh_block_tw_4", CommentaryCategory.BLOCKED_TRIPLE_WORD) { "那个三倍词分格没啦，我得换个方案了！" },

        t("zh_open_tw_1", CommentaryCategory.OPENED_TRIPLE_WORD) { "哟，把三倍词分格敞开了，好大胆的走法！" },
        t("zh_open_tw_2", CommentaryCategory.OPENED_TRIPLE_WORD) { "“${it.primaryWord}”刚好在三倍词分格旁边打开了通道！" },
        t("zh_open_tw_3", CommentaryCategory.OPENED_TRIPLE_WORD) { "这么大方把三倍词分格让出来，让我看看能不能抓住机会！" },
        t("zh_open_tw_4", CommentaryCategory.OPENED_TRIPLE_WORD) { "那个空着的三倍词分格就像灯塔一样闪闪发光。" },

        t("zh_hook_1", CommentaryCategory.SETUP_EASY_PLURAL_OR_HOOK) { v ->
            val w = v.hookWord ?: v.primaryWord
            val b = v.hookBonusLabel?.let { "，而且就在${it}上" } ?: ""
            "在“$w”旁边留了个好接的口子$b，够有魄力！"
        },
        t("zh_hook_2", CommentaryCategory.SETUP_EASY_PLURAL_OR_HOOK) { "“${it.hookWord ?: it.primaryWord}”看起来特别适合顺手接长呢！" },
        t("zh_hook_3", CommentaryCategory.SETUP_EASY_PLURAL_OR_HOOK) { "“${it.hookWord ?: it.primaryWord}”拼得不错，不过旁边的空位很诱人哦。" },
        t("zh_hook_4", CommentaryCategory.SETUP_EASY_PLURAL_OR_HOOK) { "“${it.hookWord ?: it.primaryWord}”旁边的空格好像在向我招手！" },

        t("zh_huge_1", CommentaryCategory.HUGE_SCORE) { "“${it.primaryWord}”一举拿下 ${it.scoreDelta} 分，力道十足！" },
        t("zh_huge_2", CommentaryCategory.HUGE_SCORE) { "厉害！“${it.primaryWord}”（+${it.scoreDelta} 分）一下子给我上压力了。" },
        t("zh_huge_3", CommentaryCategory.HUGE_SCORE) { "分数蹭地往上涨！“${it.primaryWord}”直接 +${it.scoreDelta} 分。" },
        t("zh_huge_4", CommentaryCategory.HUGE_SCORE) { "真棒！单回合 ${it.scoreDelta} 分可不容易追上。" },

        t("zh_rare_1", CommentaryCategory.RARE_HIGH_VALUE_TILE) { "把高分牌“${it.rareLetter}”巧妙用进“${it.primaryWord}”，好眼光！" },
        t("zh_rare_2", CommentaryCategory.RARE_HIGH_VALUE_TILE) { "那张稀有的“${it.rareLetter}”立刻派上用场，下得真稳！" },
        t("zh_rare_3", CommentaryCategory.RARE_HIGH_VALUE_TILE) { "这块“${it.rareLetter}”给“${it.primaryWord}”加了不少分量！" },
        t("zh_rare_4", CommentaryCategory.RARE_HIGH_VALUE_TILE) { "给“${it.rareLetter}”找了个绝佳位置，“${it.primaryWord}”严丝合缝。" },

        t("zh_lead_1", CommentaryCategory.TOOK_THE_LEAD) { "一步“${it.primaryWord}”，你反超领先啦！" },
        t("zh_lead_2", CommentaryCategory.TOOK_THE_LEAD) { "哟，被你抢占先机了！我得打起精神。" },
        t("zh_lead_3", CommentaryCategory.TOOK_THE_LEAD) { "“${it.primaryWord}”把比分反超了，这个挑战我接下了！" },
        t("zh_lead_4", CommentaryCategory.TOOK_THE_LEAD) { "我的领先优势没啦，漂亮的反击！" },

        t("zh_multi_1", CommentaryCategory.MULTI_WORD_COMBO) { "一步连成 ${it.wordCount} 个词，技术真精湛！" },
        t("zh_multi_2", CommentaryCategory.MULTI_WORD_COMBO) { "以“${it.primaryWord}”为核心凑出 ${it.wordCount} 词连击，太巧妙了！" },
        t("zh_multi_3", CommentaryCategory.MULTI_WORD_COMBO) { "精彩的平行布局：${it.wordCount} 个词一共 ${it.scoreDelta} 分！" },
        t("zh_multi_4", CommentaryCategory.MULTI_WORD_COMBO) { "这 ${it.wordCount} 个词把每一格都利用得淋漓尽致。" },

        t("zh_dw_1", CommentaryCategory.DOUBLE_WORD_PLAY) { "“${it.primaryWord}”踩中双倍词分拿下 ${it.scoreDelta} 分，落子真准！" },
        t("zh_dw_2", CommentaryCategory.DOUBLE_WORD_PLAY) { "被你先一步抢下双倍词分格，好样的。" },
        t("zh_dw_3", CommentaryCategory.DOUBLE_WORD_PLAY) { "好眼力，把“${it.primaryWord}”稳稳落在双倍词分格上！" },
        t("zh_dw_4", CommentaryCategory.DOUBLE_WORD_PLAY) { "双倍词分让“${it.primaryWord}”的价值翻了一番！" },

        t("zh_open_1", CommentaryCategory.OPENING_MOVE) { "“${it.primaryWord}”漂亮开局！祝你玩得开心！" },
        t("zh_open_2", CommentaryCategory.OPENING_MOVE) { "开战啦！用“${it.primaryWord}”起手非常顺畅。" },
        t("zh_open_3", CommentaryCategory.OPENING_MOVE) { "扎实的开局，“${it.primaryWord}”（+${it.scoreDelta} 分），我们开始吧！" },
        t("zh_open_4", CommentaryCategory.OPENING_MOVE) { "第一词稳稳落在中心起始格：“${it.primaryWord}”！" },

        t("zh_close_1", CommentaryCategory.CLOSE_GAME) { "比分咬得真紧！现在每一分都很关键。" },
        t("zh_close_2", CommentaryCategory.CLOSE_GAME) { "好胶着的一局，胜负完全难料！" },
        t("zh_close_3", CommentaryCategory.CLOSE_GAME) { "“${it.primaryWord}”让比分依然难分上下！" },
        t("zh_close_4", CommentaryCategory.CLOSE_GAME) { "你追我赶不相上下，这盘棋真过瘾！" },

        t("zh_swap_1", CommentaryCategory.HUMAN_SWAPPED) { "换几张新牌？有时候这正是最明智的选择。" },
        t("zh_swap_2", CommentaryCategory.HUMAN_SWAPPED) { "去牌袋里碰碰好运气，我完全理解！" },
        t("zh_swap_3", CommentaryCategory.HUMAN_SWAPPED) { "换了 ${it.swapCount} 张牌，看来下一轮要憋大招了！" },
        t("zh_swap_4", CommentaryCategory.HUMAN_SWAPPED) { "新牌马上到手！趁现在我来看看能走什么。" },

        t("zh_pass_1", CommentaryCategory.HUMAN_PASSED) { "这一轮先跳过？没关系，我来试着打开局面。" },
        t("zh_pass_2", CommentaryCategory.HUMAN_PASSED) { "棋盘现在有点紧，让我看看能不能打开缺口。" },
        t("zh_pass_3", CommentaryCategory.HUMAN_PASSED) { "稍作休整，那现在轮到我出牌啦！" },
        t("zh_pass_4", CommentaryCategory.HUMAN_PASSED) { "有时候耐心等待很值得，看我这一手！" },

        t("zh_gen_1", CommentaryCategory.GENERAL_PLAY) { "不错的词，“${it.primaryWord}”拿下 ${it.scoreDelta} 分！" },
        t("zh_gen_2", CommentaryCategory.GENERAL_PLAY) { "“${it.primaryWord}”找得真好！我想想怎么回应。" },
        t("zh_gen_3", CommentaryCategory.GENERAL_PLAY) { "“${it.primaryWord}”放这儿恰到好处。" },
        t("zh_gen_4", CommentaryCategory.GENERAL_PLAY) { "稳健一手，“${it.primaryWord}” +${it.scoreDelta} 分，轮到我了！" },
        t("zh_gen_5", CommentaryCategory.GENERAL_PLAY) { "“${it.primaryWord}”落子干净利落！" }
    )

    private val cantonese: List<CommentaryTemplate> = listOf(
        t("yue_pal_1", CommentaryCategory.PALINDROME_TRIPLE) { v ->
            val w = v.mirrorWord ?: v.primaryWord
            "三倍回文「$w」！順讀倒讀都一樣，真係犀利！"
        },
        t("yue_pal_2", CommentaryCategory.PALINDROME_TRIPLE) { v ->
            val w = v.mirrorWord ?: v.primaryWord
            "「$w」×3！砌到回文拎三倍分（+${v.scoreDelta} 分），服咗你！"
        },
        t("yue_pal_3", CommentaryCategory.PALINDROME_TRIPLE) { v ->
            val w = v.mirrorWord ?: v.primaryWord
            "完美對稱！「$w」直接食晒 ×3 回文加分！"
        },
        t("yue_bidir_1", CommentaryCategory.BIDIRECTIONAL_DOUBLE) { v ->
            val w = v.mirrorWord ?: v.primaryWord
            val pair = v.reverseWord?.let { "$w / $it" } ?: w
            "一箭雙鵰！「$pair」正反都成字，即刻雙倍（+${v.scoreDelta} 分）！"
        },
        t("yue_bidir_2", CommentaryCategory.BIDIRECTIONAL_DOUBLE) { v ->
            val w = v.mirrorWord ?: v.primaryWord
            val pair = v.reverseWord?.let { "「$w」同「$it」" } ?: "「$w」"
            "好聰明嘅鏡像步法！$pair 兩邊都讀得，分數即刻 ×2！"
        },
        t("yue_bidir_3", CommentaryCategory.BIDIRECTIONAL_DOUBLE) { v ->
            val w = v.mirrorWord ?: v.primaryWord
            "雙向成字 ×2 加分都俾你捉到，「$w」真係好眼力！"
        },
        t("yue_bingo_1", CommentaryCategory.FULL_RACK_BINGO) { "嘩！一嘢用「${it.primaryWord}」清晒成手牌拎咗 ${it.scoreDelta} 分，真係佩服！" },
        t("yue_bingo_2", CommentaryCategory.FULL_RACK_BINGO) { "用「${it.primaryWord}」一次過出晒全部牌？好犀利呀！" },
        t("yue_bingo_3", CommentaryCategory.FULL_RACK_BINGO) { "一手拎咗 ${it.scoreDelta} 分，「${it.primaryWord}」真係震驚全場！" },
        t("yue_bingo_4", CommentaryCategory.FULL_RACK_BINGO) { "成副牌清晒砌出「${it.primaryWord}」！靚到冇朋友！" },

        t("yue_block_tw_1", CommentaryCategory.BLOCKED_TRIPLE_WORD) { "喂呀！我啱啱𥄫實嗰格三倍字分㗎嘛！" },
        t("yue_block_tw_2", CommentaryCategory.BLOCKED_TRIPLE_WORD) { "守得夠晒醒，搶先一步封住咗個三倍字分格。" },
        t("yue_block_tw_3", CommentaryCategory.BLOCKED_TRIPLE_WORD) { "真係精明，用「${it.primaryWord}」啱啱踩住我最想要嘅三倍字分格！" },
        t("yue_block_tw_4", CommentaryCategory.BLOCKED_TRIPLE_WORD) { "個三倍字分格冇咗喇，我要即刻諗過第二招！" },

        t("yue_open_tw_1", CommentaryCategory.OPENED_TRIPLE_WORD) { "嘩，放開咗個三倍字分格出嚟，夠晒大膽喎！" },
        t("yue_open_tw_2", CommentaryCategory.OPENED_TRIPLE_WORD) { "「${it.primaryWord}」啱啱喺三倍字分格隔籬開咗條路！" },
        t("yue_open_tw_3", CommentaryCategory.OPENED_TRIPLE_WORD) { "咁大方讓個三倍字分格出嚟，睇吓我捉唔捉得住先！" },
        t("yue_open_tw_4", CommentaryCategory.OPENED_TRIPLE_WORD) { "嗰格空咗嘅三倍字分格好似燈塔咁閃令令呀。" },

        t("yue_hook_1", CommentaryCategory.SETUP_EASY_PLURAL_OR_HOOK) { v ->
            val w = v.hookWord ?: v.primaryWord
            val b = v.hookBonusLabel?.let { "，仲要啱啱踩住$it" } ?: ""
            "喺「$w」隔籬留咗個咁好接嘅位$b，真係有膽識！"
        },
        t("yue_hook_2", CommentaryCategory.SETUP_EASY_PLURAL_OR_HOOK) { "「${it.hookWord ?: it.primaryWord}」睇落好啱順手駁長佢喎！" },
        t("yue_hook_3", CommentaryCategory.SETUP_EASY_PLURAL_OR_HOOK) { "「${it.hookWord ?: it.primaryWord}」砌得唔錯，不過隔籬個空位好吸引呀。" },
        t("yue_hook_4", CommentaryCategory.SETUP_EASY_PLURAL_OR_HOOK) { "「${it.hookWord ?: it.primaryWord}」隔籬嗰格好似向緊我揮手咁！" },

        t("yue_huge_1", CommentaryCategory.HUGE_SCORE) { "「${it.primaryWord}」一嘢拎咗 ${it.scoreDelta} 分，夠晒勁！" },
        t("yue_huge_2", CommentaryCategory.HUGE_SCORE) { "好波！「${it.primaryWord}」（+${it.scoreDelta} 分）即刻畀晒壓力我。" },
        t("yue_huge_3", CommentaryCategory.HUGE_SCORE) { "啲分彈上去呀！「${it.primaryWord}」直接 +${it.scoreDelta} 分。" },
        t("yue_huge_4", CommentaryCategory.HUGE_SCORE) { "好犀利！一輪拎 ${it.scoreDelta} 分真係唔易追。" },

        t("yue_rare_1", CommentaryCategory.RARE_HIGH_VALUE_TILE) { "將高分牌「${it.rareLetter}」擺落「${it.primaryWord}」，好眼力！" },
        t("yue_rare_2", CommentaryCategory.RARE_HIGH_VALUE_TILE) { "即刻用靚隻「${it.rareLetter}」，行得夠晒醒目！" },
        t("yue_rare_3", CommentaryCategory.RARE_HIGH_VALUE_TILE) { "呢隻「${it.rareLetter}」令「${it.primaryWord}」加咗好多分呀！" },
        t("yue_rare_4", CommentaryCategory.RARE_HIGH_VALUE_TILE) { "幫「${it.rareLetter}」搵到個絕配靚位，「${it.primaryWord}」啱啱好。" },

        t("yue_lead_1", CommentaryCategory.TOOK_THE_LEAD) { "一步「${it.primaryWord}」，你反超前啦！" },
        t("yue_lead_2", CommentaryCategory.TOOK_THE_LEAD) { "嘩，畀你搶咗頭位！我要集中精神先得。" },
        t("yue_lead_3", CommentaryCategory.TOOK_THE_LEAD) { "「${it.primaryWord}」反超咗比分，呢個挑戰我接實！" },
        t("yue_lead_4", CommentaryCategory.TOOK_THE_LEAD) { "我嘅領先優勢冇咗喇，反擊得好靚！" },

        t("yue_multi_1", CommentaryCategory.MULTI_WORD_COMBO) { "一手連砌 ${it.wordCount} 個字，功夫到家！" },
        t("yue_multi_2", CommentaryCategory.MULTI_WORD_COMBO) { "圍住「${it.primaryWord}」連開 ${it.wordCount} 個字，真係醒！" },
        t("yue_multi_3", CommentaryCategory.MULTI_WORD_COMBO) { "平行落牌夠晒靚：${it.wordCount} 個字加埋 ${it.scoreDelta} 分！" },
        t("yue_multi_4", CommentaryCategory.MULTI_WORD_COMBO) { "呢 ${it.wordCount} 個字用盡晒每一格，抵讚！" },

        t("yue_dw_1", CommentaryCategory.DOUBLE_WORD_PLAY) { "「${it.primaryWord}」踩中雙倍字分拎咗 ${it.scoreDelta} 分，擺位好準！" },
        t("yue_dw_2", CommentaryCategory.DOUBLE_WORD_PLAY) { "畀你搶先一步攞咗雙倍字分格，抵讚呀。" },
        t("yue_dw_3", CommentaryCategory.DOUBLE_WORD_PLAY) { "好眼力，將「${it.primaryWord}」穩陣擺落雙倍字分格！" },
        t("yue_dw_4", CommentaryCategory.DOUBLE_WORD_PLAY) { "雙倍字分令「${it.primaryWord}」即刻抵玩咗一倍！" },

        t("yue_open_1", CommentaryCategory.OPENING_MOVE) { "「${it.primaryWord}」開個好頭！玩得開心啲！" },
        t("yue_open_2", CommentaryCategory.OPENING_MOVE) { "開波啦！用「${it.primaryWord}」起手夠晒順。" },
        t("yue_open_3", CommentaryCategory.OPENING_MOVE) { "好穩陣嘅開局，「${it.primaryWord}」（+${it.scoreDelta} 分），一齊嚟！" },
        t("yue_open_4", CommentaryCategory.OPENING_MOVE) { "第一個字穩陣落喺中間起始格：「${it.primaryWord}」！" },

        t("yue_close_1", CommentaryCategory.CLOSE_GAME) { "比分咬得好緊！而家每一分都好關鍵。" },
        t("yue_close_2", CommentaryCategory.CLOSE_GAME) { "呢局真係叮噹馬頭，鹿死誰手都未知！" },
        t("yue_close_3", CommentaryCategory.CLOSE_GAME) { "「${it.primaryWord}」令個分數仲係貼到實！" },
        t("yue_close_4", CommentaryCategory.CLOSE_GAME) { "你追我趕勢均力敵，呢局玩得好過癮！" },

        t("yue_swap_1", CommentaryCategory.HUMAN_SWAPPED) { "換幾隻新牌？有時咁樣先係最醒嘅做法。" },
        t("yue_swap_2", CommentaryCategory.HUMAN_SWAPPED) { "去牌袋碰吓好運氣，我完全明白！" },
        t("yue_swap_3", CommentaryCategory.HUMAN_SWAPPED) { "換咗 ${it.swapCount} 隻牌，睇嚟下一輪準備出大招喎！" },
        t("yue_swap_4", CommentaryCategory.HUMAN_SWAPPED) { "新牌好快到手！等我睇吓自己可以點行先。" },

        t("yue_pass_1", CommentaryCategory.HUMAN_PASSED) { "呢一輪過一過先？唔緊要，等我試吓打開個局面。" },
        t("yue_pass_2", CommentaryCategory.HUMAN_PASSED) { "個棋盤而家有啲逼，睇吓我開唔開到條路。" },
        t("yue_pass_3", CommentaryCategory.HUMAN_PASSED) { "抖一抖先，而家輪到我出牌喇！" },
        t("yue_pass_4", CommentaryCategory.HUMAN_PASSED) { "有時忍一忍手都值得，睇我呢一手！" },

        t("yue_gen_1", CommentaryCategory.GENERAL_PLAY) { "靚字！「${it.primaryWord}」拎咗 ${it.scoreDelta} 分！" },
        t("yue_gen_2", CommentaryCategory.GENERAL_PLAY) { "「${it.primaryWord}」搵得唔錯！等我諗吓點應你。" },
        t("yue_gen_3", CommentaryCategory.GENERAL_PLAY) { "「${it.primaryWord}」擺喺呢度啱啱好。" },
        t("yue_gen_4", CommentaryCategory.GENERAL_PLAY) { "穩陣一手，「${it.primaryWord}」 +${it.scoreDelta} 分，到我啦！" },
        t("yue_gen_5", CommentaryCategory.GENERAL_PLAY) { "「${it.primaryWord}」落牌夠晒乾脆！" }
    )

    private val byLanguage: Map<String, Map<CommentaryCategory, List<CommentaryTemplate>>> = mapOf(
        "es" to spanish.groupBy { it.category },
        "fr" to french.groupBy { it.category },
        "de" to german.groupBy { it.category },
        "it" to italian.groupBy { it.category },
        "pt" to portuguese.groupBy { it.category },
        "nl" to dutch.groupBy { it.category },
        "pl" to polish.groupBy { it.category },
        "sv" to swedish.groupBy { it.category },
        "ru" to russian.groupBy { it.category },
        "el" to greek.groupBy { it.category },
        "uk" to ukrainian.groupBy { it.category },
        "zh" to mandarin.groupBy { it.category },
        "yue" to cantonese.groupBy { it.category }
    )

    fun templatesFor(lang: String): Map<CommentaryCategory, List<CommentaryTemplate>>? = byLanguage[lang]
}
