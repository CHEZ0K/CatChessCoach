package ru.chezok.catchess

data class OpeningMatch(
    val eco: String,
    val nameRu: String
)

object OpeningBook {
    private val entries: Map<String, OpeningMatch> = linkedMapOf(
        // 1. e4
        "e2e4" to OpeningMatch("B00", "Дебют королевской пешки"),
        "e2e4 e7e5" to OpeningMatch("C20", "Открытый дебют"),
        "e2e4 e7e5 g1f3" to OpeningMatch("C40", "Дебют королевского коня"),
        "e2e4 e7e5 g1f3 b8c6" to OpeningMatch("C44", "Партия коней"),
        "e2e4 e7e5 g1f3 b8c6 f1b5" to OpeningMatch("C60", "Испанская партия"),
        "e2e4 e7e5 g1f3 b8c6 f1b5 a7a6" to OpeningMatch("C70", "Испанская партия (защита Морфи)"),
        "e2e4 e7e5 g1f3 b8c6 f1b5 a7a6 b5a4 g8f6" to OpeningMatch("C78", "Испанская партия (Морфи)"),
        "e2e4 e7e5 g1f3 b8c6 f1b5 g8f6" to OpeningMatch("C65", "Испанская (Берлинская защита)"),
        "e2e4 e7e5 g1f3 b8c6 f1c4" to OpeningMatch("C50", "Итальянская партия"),
        "e2e4 e7e5 g1f3 b8c6 f1c4 f8c5" to OpeningMatch("C50", "Итальянская (Тишайшая)"),
        "e2e4 e7e5 g1f3 b8c6 f1c4 f8c5 c2c3" to OpeningMatch("C53", "Итальянская партия"),
        "e2e4 e7e5 g1f3 b8c6 f1c4 f8c5 d2d3" to OpeningMatch("C50", "Итальянская (Giuoco Pianissimo)"),
        "e2e4 e7e5 g1f3 b8c6 f1c4 g8f6" to OpeningMatch("C55", "Защита двух коней"),
        "e2e4 e7e5 g1f3 b8c6 f1c4 f8c5 b2b4" to OpeningMatch("C51", "Гамбит Эванса"),
        "e2e4 e7e5 g1f3 b8c6 d2d4" to OpeningMatch("C45", "Шотландская партия"),
        "e2e4 e7e5 g1f3 b8c6 d2d4 e5d4 f3d4" to OpeningMatch("C45", "Шотландская партия"),
        "e2e4 e7e5 g1f3 b8c6 b1c3 g8f6" to OpeningMatch("C47", "Дебют четырёх коней"),
        "e2e4 e7e5 g1f3 g8f6" to OpeningMatch("C42", "Русская партия (Петрова)"),
        "e2e4 e7e5 g1f3 d7d6" to OpeningMatch("C41", "Защита Филидора"),
        "e2e4 e7e5 b1c3" to OpeningMatch("C25", "Венская партия"),
        "e2e4 e7e5 b1c3 g8f6" to OpeningMatch("C26", "Венская партия"),
        "e2e4 e7e5 f2f4" to OpeningMatch("C30", "Королевский гамбит"),
        "e2e4 e7e5 f2f4 e5f4" to OpeningMatch("C33", "Принятый королевский гамбит"),
        "e2e4 e7e5 f1c4" to OpeningMatch("C23", "Дебют слона"),
        "e2e4 e7e5 d2d4 e5d4 c2c3" to OpeningMatch("C21", "Северный гамбит"),

        // Сицилианская защита
        "e2e4 c7c5" to OpeningMatch("B20", "Сицилианская защита"),
        "e2e4 c7c5 g1f3" to OpeningMatch("B27", "Сицилианская защита"),
        "e2e4 c7c5 g1f3 d7d6" to OpeningMatch("B50", "Сицилианская защита"),
        "e2e4 c7c5 g1f3 d7d6 d2d4 c5d4 f3d4 g8f6 b1c3" to OpeningMatch("B56", "Открытая сицилианская"),
        "e2e4 c7c5 g1f3 d7d6 d2d4 c5d4 f3d4 g8f6 b1c3 a7a6" to OpeningMatch("B90", "Сицилианская (Найдорф)"),
        "e2e4 c7c5 g1f3 d7d6 d2d4 c5d4 f3d4 g8f6 b1c3 g7g6" to OpeningMatch("B70", "Сицилианская (Дракон)"),
        "e2e4 c7c5 g1f3 b8c6" to OpeningMatch("B30", "Сицилианская защита"),
        "e2e4 c7c5 g1f3 b8c6 d2d4 c5d4 f3d4" to OpeningMatch("B32", "Открытая сицилианская"),
        "e2e4 c7c5 g1f3 e7e6" to OpeningMatch("B40", "Сицилианская (Паульсен)"),
        "e2e4 c7c5 g1f3 e7e6 d2d4 c5d4 f3d4" to OpeningMatch("B40", "Открытая сицилианская"),
        "e2e4 c7c5 c2c3" to OpeningMatch("B22", "Сицилианская (Алапин)"),
        "e2e4 c7c5 b1c3" to OpeningMatch("B23", "Закрытая сицилианская"),
        "e2e4 c7c5 d2d4 c5d4 c2c3" to OpeningMatch("B21", "Гамбит Морра"),

        // Французская и Каро-Канн
        "e2e4 e7e6" to OpeningMatch("C00", "Французская защита"),
        "e2e4 e7e6 d2d4" to OpeningMatch("C00", "Французская защита"),
        "e2e4 e7e6 d2d4 d7d5" to OpeningMatch("C00", "Французская защита"),
        "e2e4 e7e6 d2d4 d7d5 e4e5" to OpeningMatch("C02", "Французская (закрытый вариант)"),
        "e2e4 e7e6 d2d4 d7d5 e4d5 e6d5" to OpeningMatch("C01", "Французская (разменный)"),
        "e2e4 e7e6 d2d4 d7d5 b1c3" to OpeningMatch("C10", "Французская (классика)"),
        "e2e4 e7e6 d2d4 d7d5 b1d2" to OpeningMatch("C03", "Французская (Тарраш)"),
        "e2e4 c7c6" to OpeningMatch("B10", "Защита Каро-Канн"),
        "e2e4 c7c6 d2d4" to OpeningMatch("B10", "Защита Каро-Канн"),
        "e2e4 c7c6 d2d4 d7d5" to OpeningMatch("B12", "Защита Каро-Канн"),
        "e2e4 c7c6 d2d4 d7d5 e4e5" to OpeningMatch("B12", "Каро-Канн (закрытый)"),
        "e2e4 c7c6 d2d4 d7d5 e4d5 c6d5" to OpeningMatch("B13", "Каро-Канн (разменный)"),
        "e2e4 c7c6 d2d4 d7d5 b1c3 d5e4 c3e4" to OpeningMatch("B15", "Каро-Канн (классический)"),
        "e2e4 c7c6 d2d4 d7d5 b1c3 d5e4 c3e4 c8f5" to OpeningMatch("B18", "Каро-Канн (классика)"),
        "e2e4 c7c6 b1c3 d7d5" to OpeningMatch("B10", "Защита Каро-Канн"),

        // Прочие ответы на 1. e4
        "e2e4 d7d5" to OpeningMatch("B01", "Скандинавская защита"),
        "e2e4 d7d5 e4d5 d8d5" to OpeningMatch("B01", "Скандинавская защита"),
        "e2e4 d7d5 e4d5 g8f6" to OpeningMatch("B01", "Скандинавская (современная)"),
        "e2e4 g8f6" to OpeningMatch("B02", "Защита Алехина"),
        "e2e4 d7d6" to OpeningMatch("B07", "Защита Пирца-Уфимцева"),
        "e2e4 d7d6 d2d4 g8f6 b1c3 g7g6" to OpeningMatch("B07", "Защита Пирца-Уфимцева"),
        "e2e4 g7g6" to OpeningMatch("B06", "Современная защита"),

        // 1. d4
        "d2d4" to OpeningMatch("A40", "Дебют ферзевой пешки"),
        "d2d4 d7d5" to OpeningMatch("D00", "Закрытый дебют"),
        "d2d4 d7d5 c2c4" to OpeningMatch("D06", "Ферзевый гамбит"),
        "d2d4 d7d5 c2c4 e7e6" to OpeningMatch("D30", "Отказанный ферзевый гамбит"),
        "d2d4 d7d5 c2c4 e7e6 b1c3 g8f6" to OpeningMatch("D35", "Отказанный ферзевый гамбит"),
        "d2d4 d7d5 c2c4 d5c4" to OpeningMatch("D20", "Принятый ферзевый гамбит"),
        "d2d4 d7d5 c2c4 c7c6" to OpeningMatch("D10", "Славянская защита"),
        "d2d4 d7d5 g1f3 g8f6 c1f4" to OpeningMatch("D02", "Лондонская система"),
        "d2d4 d7d5 c1f4" to OpeningMatch("D00", "Лондонская система"),
        "d2d4 g8f6 c1f4" to OpeningMatch("A45", "Лондонская система"),
        "d2d4 g8f6" to OpeningMatch("A45", "Индийская защита"),
        "d2d4 g8f6 c2c4" to OpeningMatch("A50", "Индийские начала"),
        "d2d4 g8f6 c2c4 g7g6" to OpeningMatch("E60", "Староиндийская защита"),
        "d2d4 g8f6 c2c4 g7g6 b1c3 f8g7" to OpeningMatch("E60", "Староиндийская защита"),
        "d2d4 g8f6 c2c4 g7g6 b1c3 d7d5" to OpeningMatch("D80", "Защита Грюнфельда"),
        "d2d4 g8f6 c2c4 e7e6" to OpeningMatch("E00", "Новоиндийская / Нимцович"),
        "d2d4 g8f6 c2c4 e7e6 b1c3 f8b4" to OpeningMatch("E20", "Защита Нимцовича"),
        "d2d4 g8f6 c2c4 e7e6 g1f3 b7b6" to OpeningMatch("E12", "Новоиндийская защита"),
        "d2d4 g8f6 c2c4 e7e6 g2g3" to OpeningMatch("E01", "Каталонское начало"),
        "d2d4 g8f6 c2c4 c7c5 d4d5" to OpeningMatch("A60", "Защита Бенони"),
        "d2d4 f7f5" to OpeningMatch("A80", "Голландская защита"),

        // Фланговые дебюты
        "c2c4" to OpeningMatch("A10", "Английское начало"),
        "c2c4 e7e5" to OpeningMatch("A20", "Английское начало"),
        "c2c4 c7c5" to OpeningMatch("A30", "Симметричное английское"),
        "g1f3" to OpeningMatch("A04", "Дебют Рети"),
        "g1f3 d7d5 c2c4" to OpeningMatch("A09", "Дебют Рети"),
        "f2f4" to OpeningMatch("A02", "Дебют Бёрда"),
        "b2b3" to OpeningMatch("A01", "Дебют Ларсена")
    )

    fun exactMatch(uciHistory: List<String>): OpeningMatch? {
        if (uciHistory.isEmpty() || uciHistory.size > 16) return null
        return entries[uciHistory.joinToString(" ")]
    }

    fun latestMatch(uciHistory: List<String>): OpeningMatch? {
        val maxLen = minOf(uciHistory.size, 16)
        for (len in maxLen downTo 1) {
            val hit = entries[uciHistory.subList(0, len).joinToString(" ")]
            if (hit != null) return hit
        }
        return null
    }

    fun bookCandidates(uciHistory: List<String>): List<String> {
        if (uciHistory.size >= 16) return emptyList()
        val prefix = if (uciHistory.isEmpty()) "" else uciHistory.joinToString(" ") + " "
        val targetCount = uciHistory.size + 1
        return entries.keys.mapNotNull { key ->
            if (prefix.isEmpty()) {
                val parts = key.split(" ")
                if (parts.size == 1) parts[0] else null
            } else if (key.startsWith(prefix)) {
                val parts = key.split(" ")
                if (parts.size == targetCount) parts.last() else null
            } else null
        }.distinct()
    }
}
