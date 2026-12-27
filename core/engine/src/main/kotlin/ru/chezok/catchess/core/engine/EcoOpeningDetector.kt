package ru.chezok.catchess.core.engine

enum class EcoLocale {
    RU,
    EN,
}

data class EcoOpeningEntry(
    val ecoCode: String,
    val familyRu: String,
    val familyEn: String,
    val nameRu: String,
    val nameEn: String,
    val variationRu: String? = null,
    val variationEn: String? = null,
    val sanMoves: List<String>,
    val normalizedFenPrefix: String? = null,
    val isMainline: Boolean = true,
) {
    val ply: Int get() = sanMoves.size

    fun localizedTitle(locale: EcoLocale): String {
        val name = if (locale == EcoLocale.RU) nameRu else nameEn
        val variation = if (locale == EcoLocale.RU) variationRu else variationEn
        return if (variation.isNullOrBlank()) "$ecoCode $name" else "$ecoCode $name: $variation"
    }
}

data class EcoMatchResult(
    val entry: EcoOpeningEntry,
    val matchedPly: Int,
    val isExactCurrentPosition: Boolean,
)

data class EcoBookTransition(
    val currentOpening: EcoMatchResult?,
    val isCurrentMoveBook: Boolean,
    val leftBookAtPly: Int?,
)

interface EcoOpeningDetector {
    fun lookupByNormalizedFen(fen: String): EcoOpeningEntry?

    fun detectLongestMatchBySan(sanMoves: List<String>): EcoMatchResult?

    fun detectLongestMatchByFen(historyFens: List<String>): EcoMatchResult?

    fun evaluateTransition(
        sanMoves: List<String>,
        inExternalPolyglotBook: Boolean,
        previousLeftBookAtPly: Int?,
        maxBookPly: Int = 24,
    ): EcoBookTransition
}

/**
 * Compact built-in ECO opening index (A00-E99) indexed by normalized SAN prefix
 * and optional normalized FEN prefix for transposition matching.
 */
class BuiltInEcoOpeningDetector(
    entries: List<EcoOpeningEntry> = DEFAULT_ENTRIES,
) : EcoOpeningDetector {

    private val bySanPrefix: Map<String, EcoOpeningEntry>
    private val byFenPrefix: Map<String, EcoOpeningEntry>

    init {
        val sanMap = LinkedHashMap<String, EcoOpeningEntry>(entries.size * 2)
        val fenMap = LinkedHashMap<String, EcoOpeningEntry>()
        for (entry in entries) {
            val sanKey = normalizeSanKey(entry.sanMoves)
            if (sanKey.isNotEmpty()) {
                val prev = sanMap[sanKey]
                if (prev == null || (entry.isMainline && !prev.isMainline)) {
                    sanMap[sanKey] = entry
                }
            }
            val fen = entry.normalizedFenPrefix?.let(::normalizeFenPrefix)
            if (!fen.isNullOrEmpty()) {
                val prev = fenMap[fen]
                if (prev == null || (entry.isMainline && !prev.isMainline)) {
                    fenMap[fen] = entry
                }
            }
        }
        bySanPrefix = sanMap
        byFenPrefix = fenMap
    }

    override fun lookupByNormalizedFen(fen: String): EcoOpeningEntry? =
        byFenPrefix[normalizeFenPrefix(fen)]

    override fun detectLongestMatchBySan(sanMoves: List<String>): EcoMatchResult? {
        if (sanMoves.isEmpty()) return null
        val normalized = sanMoves.map(::normalizeSanToken)
        val maxPly = normalized.size.coerceAtMost(MAX_SCAN_PLY)
        for (ply in maxPly downTo 1) {
            val key = normalized.subList(0, ply).joinToString(" ")
            val entry = bySanPrefix[key]
            if (entry != null) {
                return EcoMatchResult(
                    entry = entry,
                    matchedPly = ply,
                    isExactCurrentPosition = ply == normalized.size,
                )
            }
        }
        return null
    }

    override fun detectLongestMatchByFen(historyFens: List<String>): EcoMatchResult? {
        if (historyFens.isEmpty()) return null
        val maxIdx = historyFens.lastIndex.coerceAtMost(MAX_SCAN_PLY)
        for (idx in maxIdx downTo 1) {
            val entry = byFenPrefix[normalizeFenPrefix(historyFens[idx])]
            if (entry != null) {
                return EcoMatchResult(
                    entry = entry,
                    matchedPly = idx,
                    isExactCurrentPosition = idx == historyFens.lastIndex,
                )
            }
        }
        return null
    }

    override fun evaluateTransition(
        sanMoves: List<String>,
        inExternalPolyglotBook: Boolean,
        previousLeftBookAtPly: Int?,
        maxBookPly: Int,
    ): EcoBookTransition {
        val currentPly = sanMoves.size
        val match = detectLongestMatchBySan(sanMoves)
        val isBook = currentPly <= maxBookPly && (
            inExternalPolyglotBook || match?.isExactCurrentPosition == true
            )
        val leftBookAt = when {
            isBook -> null
            previousLeftBookAtPly != null -> previousLeftBookAtPly
            currentPly > 0 -> currentPly
            else -> null
        }
        return EcoBookTransition(
            currentOpening = match,
            isCurrentMoveBook = isBook,
            leftBookAtPly = leftBookAt,
        )
    }

    companion object {
        private const val MAX_SCAN_PLY = 36
        private val WHITESPACE_REGEX = Regex("\\s+")

        /**
         * Normalizes FEN to its first 4 fields (board, side, castling, en passant).
         */
        fun normalizeFenPrefix(fen: String): String {
            val parts = fen.trim().split(WHITESPACE_REGEX)
            return if (parts.size >= 4) {
                "${parts[0]} ${parts[1]} ${parts[2]} ${parts[3]}"
            } else {
                fen.trim()
            }
        }

        fun normalizeSanToken(token: String): String =
            token.trim()
                .replace("0-0-0", "O-O-O")
                .replace("0-0", "O-O")
                .trimEnd('+', '#', '!', '?')

        fun normalizeSanKey(moves: List<String>): String =
            moves.map(::normalizeSanToken)
                .filter { it.isNotEmpty() }
                .joinToString(" ")

        private fun eco(
            code: String,
            familyRu: String,
            familyEn: String,
            nameRu: String,
            nameEn: String,
            moves: String,
            variationRu: String? = null,
            variationEn: String? = null,
            fen: String? = null,
        ): EcoOpeningEntry = EcoOpeningEntry(
            ecoCode = code,
            familyRu = familyRu,
            familyEn = familyEn,
            nameRu = nameRu,
            nameEn = nameEn,
            variationRu = variationRu,
            variationEn = variationEn,
            sanMoves = moves.split(" ").filter { it.isNotBlank() },
            normalizedFenPrefix = fen,
        )

        /**
         * Curated compact index spanning ECO volumes A00 through E99.
         */
        val DEFAULT_ENTRIES: List<EcoOpeningEntry> = listOf(
            // A00 - A99: Flank openings & Benoni / Dutch
            eco("A00", "Неправильные дебюты", "Uncommon Openings", "Дебют Сокольского", "Polish Opening", "b4"),
            eco("A00", "Неправильные дебюты", "Uncommon Openings", "Дебют Ларсена", "Nimzo-Larsen Attack", "b3"),
            eco("A00", "Неправильные дебюты", "Uncommon Openings", "Дебют Берда", "Bird Opening", "f4"),
            eco("A02", "Дебют Берда", "Bird Opening", "Дебют Берда", "Bird Opening", "f4 d5"),
            eco("A04", "Дебют Рети", "Reti Opening", "Дебют Рети", "Reti Opening", "Nf3"),
            eco("A05", "Дебют Рети", "Reti Opening", "Дебют Рети", "Reti Opening", "Nf3 Nf6"),
            eco("A06", "Дебют Рети", "Reti Opening", "Дебют Рети", "Reti Opening", "Nf3 d5"),
            eco("A07", "Староиндийское начало", "King's Indian Attack", "Староиндийское начало", "King's Indian Attack", "Nf3 d5 g3"),
            eco("A09", "Дебют Рети", "Reti Opening", "Дебют Рети", "Reti Opening", "Nf3 d5 c4"),
            eco("A10", "Английское начало", "English Opening", "Английское начало", "English Opening", "c4", fen = "rnbqkbnr/pppppppp/8/8/2P5/8/PP1PPPPP/RNBQKBNR b KQkq -"),
            eco("A13", "Английское начало", "English Opening", "Английское начало", "English Opening", "c4 e6"),
            eco("A15", "Английское начало", "English Opening", "Английское начало", "English Opening", "c4 Nf6"),
            eco("A20", "Английское начало", "English Opening", "Английское начало", "English Opening", "c4 e5", fen = "rnbqkbnr/pppp1ppp/8/4p3/2P5/8/PP1PPPPP/RNBQKBNR w KQkq -"),
            eco("A22", "Английское начало", "English Opening", "Английское начало", "English Opening", "c4 e5 Nc3 Nf6"),
            eco("A25", "Английское начало", "English Opening", "Английское начало", "English Opening", "c4 e5 Nc3 Nc6"),
            eco("A30", "Английское начало", "English Opening", "Симметричное английское", "Symmetrical English", "c4 c5"),
            eco("A40", "Дебют ферзевой пешки", "Queen's Pawn Game", "Дебют ферзевой пешки", "Queen's Pawn Game", "d4", fen = "rnbqkbnr/pppppppp/8/8/3P4/8/PPP1PPPP/RNBQKBNR b KQkq -"),
            eco("A45", "Индийская защита", "Indian Defense", "Индийская защита", "Indian Defense", "d4 Nf6", fen = "rnbqkb1r/pppppppp/5n2/8/3P4/8/PPP1PPPP/RNBQKBNR w KQkq -"),
            eco("A46", "Индийская защита", "Indian Defense", "Атака Торре", "Torre Attack", "d4 Nf6 Nf3 e6 Bg5"),
            eco("A48", "Индийская защита", "Indian Defense", "Лондонская система", "London System", "d4 Nf6 Nf3 g6 Bf4"),
            eco("A50", "Индийская защита", "Indian Defense", "Индийская защита", "Indian Defense", "d4 Nf6 c4"),
            eco("A51", "Будапештский гамбит", "Budapest Gambit", "Будапештский гамбит", "Budapest Gambit", "d4 Nf6 c4 e5"),
            eco("A57", "Волжский гамбит", "Benko Gambit", "Волжский гамбит", "Benko Gambit", "d4 Nf6 c4 c5 d5 b5"),
            eco("A60", "Защита Бенони", "Benoni Defense", "Модерн-Бенони", "Modern Benoni", "d4 Nf6 c4 c5 d5 e6"),
            eco("A80", "Голландская защита", "Dutch Defense", "Голландская защита", "Dutch Defense", "d4 f5"),
            eco("A85", "Голландская защита", "Dutch Defense", "Голландская защита", "Dutch Defense", "d4 f5 c4 Nf6 Nc3"),
            eco("A90", "Голландская защита", "Dutch Defense", "Классический вариант", "Dutch Defense", "d4 f5 c4 Nf6 g3 e6 Bg2"),

            // B00 - B99: Semi-open games & Sicilian
            eco("B00", "Дебют королевской пешки", "King's Pawn Game", "Дебют королевской пешки", "King's Pawn Game", "e4", fen = "rnbqkbnr/pppppppp/8/8/4P3/8/PPPP1PPP/RNBQKBNR b KQkq -"),
            eco("B00", "Защита Нимцовича", "Nimzowitsch Defense", "Защита Нимцовича", "Nimzowitsch Defense", "e4 Nc6"),
            eco("B01", "Скандинавская защита", "Scandinavian Defense", "Скандинавская защита", "Scandinavian Defense", "e4 d5", fen = "rnbqkbnr/ppp1pppp/8/3p4/4P3/8/PPPP1PPP/RNBQKBNR w KQkq -"),
            eco("B01", "Скандинавская защита", "Scandinavian Defense", "Скандинавская защита", "Scandinavian Defense", "e4 d5 exd5 Qxd5", "Ферзевый вариант", "Main Line"),
            eco("B02", "Защита Алехина", "Alekhine Defense", "Защита Алехина", "Alekhine Defense", "e4 Nf6"),
            eco("B06", "Современная защита", "Modern Defense", "Современная защита", "Modern Defense", "e4 g6"),
            eco("B07", "Защита Пирца-Уфимцева", "Pirc Defense", "Защита Пирца-Уфимцева", "Pirc Defense", "e4 d6 d4 Nf6 Nc3"),
            eco("B10", "Защита Каро-Канн", "Caro-Kann Defense", "Защита Каро-Канн", "Caro-Kann Defense", "e4 c6", fen = "rnbqkbnr/pp1ppppp/2p5/8/4P3/8/PPPP1PPP/RNBQKBNR w KQkq -"),
            eco("B12", "Защита Каро-Канн", "Caro-Kann Defense", "Защита Каро-Канн", "Caro-Kann Defense", "e4 c6 d4 d5 e5", "Закрытый вариант", "Advance Variation"),
            eco("B13", "Защита Каро-Канн", "Caro-Kann Defense", "Защита Каро-Канн", "Caro-Kann Defense", "e4 c6 d4 d5 exd5 cxd5", "Разменный вариант", "Exchange Variation"),
            eco("B15", "Защита Каро-Канн", "Caro-Kann Defense", "Защита Каро-Канн", "Caro-Kann Defense", "e4 c6 d4 d5 Nc3"),
            eco("B18", "Защита Каро-Канн", "Caro-Kann Defense", "Защита Каро-Канн", "Caro-Kann Defense", "e4 c6 d4 d5 Nc3 dxe4 Nxe4 Bf5", "Классический вариант", "Classical Variation"),
            eco("B20", "Сицилийская защита", "Sicilian Defense", "Сицилийская защита", "Sicilian Defense", "e4 c5", fen = "rnbqkbnr/pp1ppppp/8/2p5/4P3/8/PPPP1PPP/RNBQKBNR w KQkq -"),
            eco("B21", "Сицилийская защита", "Sicilian Defense", "Сицилийская защита", "Sicilian Defense", "e4 c5 d4", "Гамбит Смит-Морра", "Smith-Morra Gambit"),
            eco("B22", "Сицилийская защита", "Sicilian Defense", "Сицилийская защита", "Sicilian Defense", "e4 c5 c3", "Вариант Алапина", "Alapin Variation"),
            eco("B23", "Сицилийская защита", "Sicilian Defense", "Сицилийская защита", "Sicilian Defense", "e4 c5 Nc3", "Закрытый вариант", "Closed Sicilian"),
            eco("B30", "Сицилийская защита", "Sicilian Defense", "Сицилийская защита", "Sicilian Defense", "e4 c5 Nf3 Nc6"),
            eco("B33", "Сицилийская защита", "Sicilian Defense", "Сицилийская защита", "Sicilian Defense", "e4 c5 Nf3 Nc6 d4 cxd4 Nxd4 Nf6 Nc3 e5", "Челябинский вариант", "Sveshnikov Variation"),
            eco("B40", "Сицилийская защита", "Sicilian Defense", "Сицилийская защита", "Sicilian Defense", "e4 c5 Nf3 e6"),
            eco("B50", "Сицилийская защита", "Sicilian Defense", "Сицилийская защита", "Sicilian Defense", "e4 c5 Nf3 d6"),
            eco("B54", "Сицилийская защита", "Sicilian Defense", "Сицилийская защита", "Sicilian Defense", "e4 c5 Nf3 d6 d4 cxd4 Nxd4"),
            eco("B70", "Сицилийская защита", "Sicilian Defense", "Сицилийская защита", "Sicilian Defense", "e4 c5 Nf3 d6 d4 cxd4 Nxd4 Nf6 Nc3 g6", "Вариант дракона", "Dragon Variation"),
            eco("B80", "Сицилийская защита", "Sicilian Defense", "Сицилийская защита", "Sicilian Defense", "e4 c5 Nf3 d6 d4 cxd4 Nxd4 Nf6 Nc3 e6", "Схевенингенский вариант", "Scheveningen Variation"),
            eco("B90", "Сицилийская защита", "Sicilian Defense", "Сицилийская защита", "Sicilian Defense", "e4 c5 Nf3 d6 d4 cxd4 Nxd4 Nf6 Nc3 a6", "Вариант Найдорфа", "Najdorf Variation"),

            // C00 - C99: French & Open Games
            eco("C00", "Французская защита", "French Defense", "Французская защита", "French Defense", "e4 e6", fen = "rnbqkbnr/pppp1ppp/4p3/8/4P3/8/PPPP1PPP/RNBQKBNR w KQkq -"),
            eco("C01", "Французская защита", "French Defense", "Французская защита", "French Defense", "e4 e6 d4 d5 exd5 exd5", "Разменный вариант", "Exchange Variation"),
            eco("C02", "Французская защита", "French Defense", "Французская защита", "French Defense", "e4 e6 d4 d5 e5", "Закрытый вариант", "Advance Variation"),
            eco("C03", "Французская защита", "French Defense", "Французская защита", "French Defense", "e4 e6 d4 d5 Nd2", "Вариант Тарраша", "Tarrasch Variation"),
            eco("C11", "Французская защита", "French Defense", "Французская защита", "French Defense", "e4 e6 d4 d5 Nc3 Nf6", "Классический вариант", "Classical Variation"),
            eco("C15", "Французская защита", "French Defense", "Французская защита", "French Defense", "e4 e6 d4 d5 Nc3 Bb4", "Вариант Винавера", "Winawer Variation"),
            eco("C20", "Открытый дебют", "Open Game", "Открытый дебют", "King's Pawn Game", "e4 e5", fen = "rnbqkbnr/pppp1ppp/8/4p3/4P3/8/PPPP1PPP/RNBQKBNR w KQkq -"),
            eco("C21", "Центральный дебют", "Center Game", "Центральный дебют", "Center Game", "e4 e5 d4 exd4"),
            eco("C23", "Дебют слона", "Bishop's Opening", "Дебют слона", "Bishop's Opening", "e4 e5 Bc4"),
            eco("C25", "Венская партия", "Vienna Game", "Венская партия", "Vienna Game", "e4 e5 Nc3"),
            eco("C30", "Королевский гамбит", "King's Gambit", "Королевский гамбит", "King's Gambit", "e4 e5 f4"),
            eco("C33", "Королевский гамбит", "King's Gambit", "Королевский гамбит", "King's Gambit", "e4 e5 f4 exf4", "Принятый", "Accepted"),
            eco("C41", "Защита Филидора", "Philidor Defense", "Защита Филидора", "Philidor Defense", "e4 e5 Nf3 d6"),
            eco("C42", "Русская партия", "Petrov Defense", "Русская партия", "Petrov Defense", "e4 e5 Nf3 Nf6"),
            eco("C44", "Шотландская партия", "Scotch Game", "Дебют королевского коня", "King's Knight Opening", "e4 e5 Nf3 Nc6"),
            eco("C45", "Шотландская партия", "Scotch Game", "Шотландская партия", "Scotch Game", "e4 e5 Nf3 Nc6 d4 exd4 Nxd4"),
            eco("C47", "Дебют четырёх коней", "Four Knights Game", "Дебют четырёх коней", "Four Knights Game", "e4 e5 Nf3 Nc6 Nc3 Nf6"),
            eco("C50", "Итальянская партия", "Italian Game", "Итальянская партия", "Italian Game", "e4 e5 Nf3 Nc6 Bc4"),
            eco("C51", "Итальянская партия", "Italian Game", "Гамбит Эванса", "Evans Gambit", "e4 e5 Nf3 Nc6 Bc4 Bc5 b4"),
            eco("C53", "Итальянская партия", "Italian Game", "Итальянская партия", "Italian Game", "e4 e5 Nf3 Nc6 Bc4 Bc5", "Тишайшая итальянка", "Giuoco Piano"),
            eco("C55", "Защита двух коней", "Two Knights Defense", "Защита двух коней", "Two Knights Defense", "e4 e5 Nf3 Nc6 Bc4 Nf6"),
            eco("C60", "Испанская партия", "Ruy Lopez", "Испанская партия", "Ruy Lopez", "e4 e5 Nf3 Nc6 Bb5", fen = "r1bqkbnr/pppp1ppp/2n5/1B2p3/4P3/5N2/PPPP1PPP/RNBQK2R b KQkq -"),
            eco("C65", "Испанская партия", "Ruy Lopez", "Испанская партия", "Ruy Lopez", "e4 e5 Nf3 Nc6 Bb5 Nf6", "Берлинская защита", "Berlin Defense"),
            eco("C68", "Испанская партия", "Ruy Lopez", "Испанская партия", "Ruy Lopez", "e4 e5 Nf3 Nc6 Bb5 a6 Bxc6", "Разменный вариант", "Exchange Variation"),
            eco("C70", "Испанская партия", "Ruy Lopez", "Испанская партия", "Ruy Lopez", "e4 e5 Nf3 Nc6 Bb5 a6 Ba4"),
            eco("C80", "Испанская партия", "Ruy Lopez", "Испанская партия", "Ruy Lopez", "e4 e5 Nf3 Nc6 Bb5 a6 Ba4 Nf6 O-O Nxe4", "Открытый вариант", "Open Variation"),
            eco("C84", "Испанская партия", "Ruy Lopez", "Испанская партия", "Ruy Lopez", "e4 e5 Nf3 Nc6 Bb5 a6 Ba4 Nf6 O-O Be7", "Закрытый вариант", "Closed Variation"),
            eco("C88", "Испанская партия", "Ruy Lopez", "Испанская партия", "Ruy Lopez", "e4 e5 Nf3 Nc6 Bb5 a6 Ba4 Nf6 O-O Be7 Re1 b5 Bb3 O-O"),

            // D00 - D99: Closed Games & Grunfeld
            eco("D00", "Дебют ферзевой пешки", "Queen's Pawn Game", "Дебют ферзевой пешки", "Queen's Pawn Game", "d4 d5", fen = "rnbqkbnr/ppp1pppp/8/3p4/3P4/8/PPP1PPPP/RNBQKBNR w KQkq -"),
            eco("D02", "Лондонская система", "London System", "Лондонская система", "London System", "d4 d5 Nf3 Nf6 Bf4"),
            eco("D06", "Ферзевый гамбит", "Queen's Gambit", "Ферзевый гамбит", "Queen's Gambit", "d4 d5 c4", fen = "rnbqkbnr/ppp1pppp/8/3p4/2PP4/8/PP2PPPP/RNBQKBNR b KQkq -"),
            eco("D10", "Славянская защита", "Slav Defense", "Славянская защита", "Slav Defense", "d4 d5 c4 c6"),
            eco("D15", "Славянская защита", "Slav Defense", "Славянская защита", "Slav Defense", "d4 d5 c4 c6 Nf3 Nf6 Nc3"),
            eco("D20", "Принятый ферзевый гамбит", "Queen's Gambit Accepted", "Принятый ферзевый гамбит", "Queen's Gambit Accepted", "d4 d5 c4 dxc4"),
            eco("D30", "Отказанный ферзевый гамбит", "Queen's Gambit Declined", "Отказанный ферзевый гамбит", "Queen's Gambit Declined", "d4 d5 c4 e6"),
            eco("D35", "Отказанный ферзевый гамбит", "Queen's Gambit Declined", "Отказанный ферзевый гамбит", "Queen's Gambit Declined", "d4 d5 c4 e6 Nc3 Nf6 cxd5 exd5", "Разменный вариант", "Exchange Variation"),
            eco("D37", "Отказанный ферзевый гамбит", "Queen's Gambit Declined", "Отказанный ферзевый гамбит", "Queen's Gambit Declined", "d4 d5 c4 e6 Nc3 Nf6 Nf3"),
            eco("D43", "Полуславянская защита", "Semi-Slav Defense", "Полуславянская защита", "Semi-Slav Defense", "d4 d5 c4 c6 Nf3 Nf6 Nc3 e6"),
            eco("D53", "Отказанный ферзевый гамбит", "Queen's Gambit Declined", "Отказанный ферзевый гамбит", "Queen's Gambit Declined", "d4 d5 c4 e6 Nc3 Nf6 Bg5 Be7"),
            eco("D70", "Защита Грюнфельда", "Grunfeld Defense", "Защита Грюнфельда", "Grunfeld Defense", "d4 Nf6 c4 g6 Nc3 d5"),
            eco("D85", "Защита Грюнфельда", "Grunfeld Defense", "Защита Грюнфельда", "Grunfeld Defense", "d4 Nf6 c4 g6 Nc3 d5 cxd5 Nxd5", "Разменный вариант", "Exchange Variation"),

            // E00 - E99: Catalan, Nimzo/Queen's/King's Indian
            eco("E00", "Каталонское начало", "Catalan Opening", "Каталонское начало", "Catalan Opening", "d4 Nf6 c4 e6 g3"),
            eco("E04", "Каталонское начало", "Catalan Opening", "Каталонское начало", "Catalan Opening", "d4 Nf6 c4 e6 g3 d5 Bg2 dxc4", "Открытый вариант", "Open Catalan"),
            eco("E10", "Индийская защита", "Indian Defense", "Индийская защита", "Indian Defense", "d4 Nf6 c4 e6 Nf3"),
            eco("E12", "Новоиндийская защита", "Queen's Indian Defense", "Новоиндийская защита", "Queen's Indian Defense", "d4 Nf6 c4 e6 Nf3 b6"),
            eco("E20", "Защита Нимцовича", "Nimzo-Indian Defense", "Защита Нимцовича", "Nimzo-Indian Defense", "d4 Nf6 c4 e6 Nc3 Bb4"),
            eco("E32", "Защита Нимцовича", "Nimzo-Indian Defense", "Защита Нимцовича", "Nimzo-Indian Defense", "d4 Nf6 c4 e6 Nc3 Bb4 Qc2", "Классический вариант", "Classical Variation"),
            eco("E46", "Защита Нимцовича", "Nimzo-Indian Defense", "Защита Нимцовича", "Nimzo-Indian Defense", "d4 Nf6 c4 e6 Nc3 Bb4 e3 O-O", "Вариант Рубинштейна", "Rubinstein Variation"),
            eco("E60", "Староиндийская защита", "King's Indian Defense", "Староиндийская защита", "King's Indian Defense", "d4 Nf6 c4 g6"),
            eco("E61", "Староиндийская защита", "King's Indian Defense", "Староиндийская защита", "King's Indian Defense", "d4 Nf6 c4 g6 Nc3 Bg7"),
            eco("E70", "Староиндийская защита", "King's Indian Defense", "Староиндийская защита", "King's Indian Defense", "d4 Nf6 c4 g6 Nc3 Bg7 e4 d6"),
            eco("E76", "Староиндийская защита", "King's Indian Defense", "Староиндийская защита", "King's Indian Defense", "d4 Nf6 c4 g6 Nc3 Bg7 e4 d6 f4", "Атака четырёх пешек", "Four Pawns Attack"),
            eco("E80", "Староиндийская защита", "King's Indian Defense", "Староиндийская защита", "King's Indian Defense", "d4 Nf6 c4 g6 Nc3 Bg7 e4 d6 f3", "Вариант Земиша", "Samisch Variation"),
            eco("E90", "Староиндийская защита", "King's Indian Defense", "Староиндийская защита", "King's Indian Defense", "d4 Nf6 c4 g6 Nc3 Bg7 e4 d6 Nf3 O-O"),
            eco("E97", "Староиндийская защита", "King's Indian Defense", "Староиндийская защита", "King's Indian Defense", "d4 Nf6 c4 g6 Nc3 Bg7 e4 d6 Nf3 O-O Be2 e5 O-O Nc6", "Вариант Мар-дель-Плата", "Mar del Plata Variation"),
        )
    }
}
