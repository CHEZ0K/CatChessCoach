package ru.chezok.catchess.core.engine

/**
 * Single-pass, fault-tolerant parser for UCI output from Stockfish 17 / 17.1 / 18.
 * Preserves scores strictly in SIDE_TO_MOVE perspective and guards against Long overflow.
 */
object UciParser {

    private val UCI_MOVE_REGEX = Regex("^[a-h][1-8][a-h][1-8][qrbn]?$")
    private val WHITESPACE_REGEX = Regex("\\s+")
    private val OPTION_MARKERS = setOf("default", "min", "max", "var")

    private const val TB_EXACT_CP = 20_000
    private const val TB_THRESHOLD_CP = 19_000

    sealed interface ParsedLine {
        data class IdName(val value: String) : ParsedLine
        data class IdAuthor(val value: String) : ParsedLine
        data object UciOk : ParsedLine
        data object ReadyOk : ParsedLine
        data class Option(val spec: UciOptionSpec) : ParsedLine
        data class Info(val info: EngineInfo) : ParsedLine
        data class InfoString(val text: String) : ParsedLine
        data class BestMove(val result: BestMoveResult) : ParsedLine
        data class Unknown(val raw: String) : ParsedLine
    }

    fun isValidUciMove(move: String): Boolean = UCI_MOVE_REGEX.matches(move)

    fun parseLine(rawLine: String, generationId: Long): ParsedLine {
        val line = rawLine.trim()
        if (line.isEmpty()) return ParsedLine.Unknown(rawLine)
        return when {
            line == "uciok" -> ParsedLine.UciOk
            line == "readyok" -> ParsedLine.ReadyOk
            line.startsWith("id name ") -> ParsedLine.IdName(line.removePrefix("id name ").trim())
            line.startsWith("id author ") -> ParsedLine.IdAuthor(line.removePrefix("id author ").trim())
            line.startsWith("option ") -> parseOption(line)?.let { ParsedLine.Option(it) } ?: ParsedLine.Unknown(line)
            line.startsWith("info ") -> {
                if (line.startsWith("info string ")) {
                    ParsedLine.InfoString(line.removePrefix("info string "))
                } else {
                    val info = parseInfo(line, generationId)
                    when {
                        info == null -> ParsedLine.Unknown(line)
                        info.infoString != null && info.score == null && info.pv.isEmpty() && info.depth == null ->
                            ParsedLine.InfoString(info.infoString)
                        else -> ParsedLine.Info(info)
                    }
                }
            }
            line.startsWith("bestmove ") -> parseBestMove(line, generationId)?.let { ParsedLine.BestMove(it) }
                ?: ParsedLine.Unknown(line)
            else -> ParsedLine.Unknown(line)
        }
    }

    fun parseOption(line: String): UciOptionSpec? {
        val trimmed = line.trim()
        if (!trimmed.startsWith("option name ")) return null
        val typeSeparator = " type "
        val typeIdx = trimmed.lastIndexOf(typeSeparator)
        if (typeIdx <= "option name ".length) return null

        val name = trimmed.substring("option name ".length, typeIdx).trim()
        if (name.isEmpty()) return null

        val tail = trimmed.substring(typeIdx + typeSeparator.length).trim()
        if (tail.isEmpty()) return null

        val tokens = tail.split(WHITESPACE_REGEX)
        val type = tokens[0].lowercase()
        if (type == "button") {
            return UciOptionSpec.Button(name)
        }

        val values = mutableMapOf<String, MutableList<String>>()
        val variants = mutableListOf<String>()
        var idx = 1
        while (idx < tokens.size) {
            val key = tokens[idx].lowercase()
            if (key !in OPTION_MARKERS) {
                idx++
                continue
            }
            idx++
            val buffer = mutableListOf<String>()
            while (idx < tokens.size && tokens[idx].lowercase() !in OPTION_MARKERS) {
                buffer.add(tokens[idx])
                idx++
            }
            val joined = buffer.joinToString(" ")
            if (key == "var") {
                if (joined.isNotEmpty()) variants.add(joined)
            } else {
                values.getOrPut(key) { mutableListOf() }.add(joined)
            }
        }

        return when (type) {
            "check" -> {
                val default = values["default"]?.firstOrNull()?.equals("true", ignoreCase = true) ?: false
                UciOptionSpec.Check(name = name, default = default)
            }
            "spin" -> {
                val default = parseClampedInt(values["default"]?.firstOrNull()) ?: 0
                val min = parseClampedInt(values["min"]?.firstOrNull()) ?: Int.MIN_VALUE
                val max = parseClampedInt(values["max"]?.firstOrNull()) ?: Int.MAX_VALUE
                UciOptionSpec.Spin(name = name, default = default, min = min, max = max)
            }
            "combo" -> {
                val default = normalizeEmptyToken(values["default"]?.firstOrNull().orEmpty())
                UciOptionSpec.Combo(name = name, default = default, variants = variants)
            }
            "string" -> {
                val default = normalizeEmptyToken(values["default"]?.firstOrNull().orEmpty())
                UciOptionSpec.StringOpt(name = name, default = default)
            }
            else -> null
        }
    }

    fun parseInfo(line: String, generationId: Long): EngineInfo? {
        val trimmed = line.trim()
        if (!trimmed.startsWith("info ")) return null
        val tokens = trimmed.split(WHITESPACE_REGEX)
        if (tokens.size < 2) return null

        var depth: Int? = null
        var selDepth: Int? = null
        var multiPv = 1
        var rawScoreType: String? = null
        var rawScoreValue: Int? = null
        var scoreBound = ScoreBound.EXACT
        var wdl: WdlStats? = null
        var nodes: Long? = null
        var nps: Long? = null
        var hashFull: Int? = null
        var tbHits: Long? = null
        var timeMs: Long? = null
        var currMove: String? = null
        var currMoveNumber: Int? = null
        val pv = mutableListOf<String>()
        var infoString: String? = null

        var i = 1
        while (i < tokens.size) {
            when (tokens[i]) {
                "depth" -> {
                    depth = tokens.getOrNull(i + 1)?.toIntOrNull()
                    i += 2
                }
                "seldepth" -> {
                    selDepth = tokens.getOrNull(i + 1)?.toIntOrNull()
                    i += 2
                }
                "multipv" -> {
                    multiPv = (tokens.getOrNull(i + 1)?.toIntOrNull() ?: 1).coerceAtLeast(1)
                    i += 2
                }
                "score" -> {
                    val kind = tokens.getOrNull(i + 1)
                    val valToken = tokens.getOrNull(i + 2)
                    val parsedVal = parseClampedInt(valToken)
                    if ((kind == "cp" || kind == "mate") && parsedVal != null) {
                        rawScoreType = kind
                        rawScoreValue = parsedVal
                        i += 3
                        val boundToken = tokens.getOrNull(i)
                        if (boundToken == "lowerbound") {
                            scoreBound = ScoreBound.LOWER
                            i++
                        } else if (boundToken == "upperbound") {
                            scoreBound = ScoreBound.UPPER
                            i++
                        }
                    } else {
                        i++
                    }
                }
                "wdl" -> {
                    val w = tokens.getOrNull(i + 1)?.toIntOrNull()
                    val d = tokens.getOrNull(i + 2)?.toIntOrNull()
                    val l = tokens.getOrNull(i + 3)?.toIntOrNull()
                    if (w != null && d != null && l != null &&
                        w in 0..1000 && d in 0..1000 && l in 0..1000
                    ) {
                        wdl = WdlStats(winPermille = w, drawPermille = d, lossPermille = l)
                        i += 4
                    } else {
                        i++
                    }
                }
                "nodes" -> {
                    nodes = parseNonNegativeLongClamped(tokens.getOrNull(i + 1))
                    i += 2
                }
                "nps" -> {
                    nps = parseNonNegativeLongClamped(tokens.getOrNull(i + 1))
                    i += 2
                }
                "hashfull" -> {
                    hashFull = tokens.getOrNull(i + 1)?.toIntOrNull()?.coerceIn(0, 1000)
                    i += 2
                }
                "tbhits" -> {
                    tbHits = parseNonNegativeLongClamped(tokens.getOrNull(i + 1))
                    i += 2
                }
                "time" -> {
                    timeMs = parseNonNegativeLongClamped(tokens.getOrNull(i + 1))
                    i += 2
                }
                "currmove" -> {
                    val candidate = tokens.getOrNull(i + 1)
                    if (candidate != null && isValidUciMove(candidate)) {
                        currMove = candidate
                    }
                    i += 2
                }
                "currmovenumber" -> {
                    currMoveNumber = tokens.getOrNull(i + 1)?.toIntOrNull()?.coerceAtLeast(1)
                    i += 2
                }
                "pv" -> {
                    i++
                    while (i < tokens.size && isValidUciMove(tokens[i])) {
                        pv.add(tokens[i])
                        i++
                    }
                    // Trailing invalid token stops PV parsing cleanly; consume remaining tokens.
                    break
                }
                "string" -> {
                    val marker = "string "
                    val markerIdx = findKeywordOffset(trimmed, "string")
                    infoString = if (markerIdx >= 0) {
                        trimmed.substring(markerIdx + marker.length)
                    } else {
                        tokens.subList(i + 1, tokens.size).joinToString(" ")
                    }
                    break
                }
                else -> i++
            }
        }

        val score: UciScore? = when (rawScoreType) {
            "mate" -> UciScore.Mate(moves = rawScoreValue ?: 0, bound = scoreBound)
            "cp" -> {
                val cp = rawScoreValue ?: 0
                val isTb = cp == TB_EXACT_CP || cp == -TB_EXACT_CP ||
                    ((tbHits ?: 0L) > 0L && (cp >= TB_THRESHOLD_CP || cp <= -TB_THRESHOLD_CP))
                if (isTb) {
                    UciScore.Tablebase(isWin = cp > 0, rawCp = cp, bound = scoreBound)
                } else {
                    UciScore.Cp(value = cp, bound = scoreBound)
                }
            }
            else -> null
        }

        val isProgressOnly = score == null && pv.isEmpty() && infoString == null
        return EngineInfo(
            generationId = generationId,
            depth = depth,
            selDepth = selDepth,
            multiPv = multiPv,
            score = score,
            wdl = wdl,
            nodes = nodes,
            nps = nps,
            hashFullPermille = hashFull,
            tbHits = tbHits,
            timeMs = timeMs,
            currMove = currMove,
            currMoveNumber = currMoveNumber,
            pv = pv,
            infoString = infoString,
            isProgressOnly = isProgressOnly,
        )
    }

    fun parseBestMove(line: String, generationId: Long): BestMoveResult? {
        val tokens = line.trim().split(WHITESPACE_REGEX)
        if (tokens.size < 2 || tokens[0] != "bestmove") return null

        val rawBest = tokens[1]
        val isNone = rawBest == "(none)" || rawBest == "0000"
        val bestMove = when {
            isNone -> null
            isValidUciMove(rawBest) -> rawBest
            else -> return null
        }

        var ponderMove: String? = null
        val ponderIdx = tokens.indexOf("ponder")
        if (ponderIdx >= 2 && ponderIdx + 1 < tokens.size) {
            val rawPonder = tokens[ponderIdx + 1]
            if (rawPonder != "(none)" && rawPonder != "0000" && isValidUciMove(rawPonder)) {
                ponderMove = rawPonder
            }
        }

        return BestMoveResult(
            generationId = generationId,
            bestMove = bestMove,
            ponderMove = ponderMove,
            isNone = isNone,
        )
    }

    private fun parseNonNegativeLongClamped(token: String?): Long? {
        if (token.isNullOrEmpty()) return null
        val unsigned = token.toULongOrNull()
        if (unsigned != null) {
            return unsigned.coerceAtMost(Long.MAX_VALUE.toULong()).toLong()
        }
        val signed = token.toLongOrNull()
        if (signed != null) {
            return if (signed < 0L) 0L else signed
        }
        // Handle integers larger than ULong.MAX_VALUE (e.g. 99999999999999999999).
        if (token.all { it in '0'..'9' }) {
            return Long.MAX_VALUE
        }
        return null
    }

    private fun parseClampedInt(token: String?): Int? {
        if (token.isNullOrEmpty()) return null
        token.toIntOrNull()?.let { return it }
        val asLong = token.toLongOrNull() ?: return null
        return asLong.coerceIn(Int.MIN_VALUE.toLong(), Int.MAX_VALUE.toLong()).toInt()
    }

    private fun normalizeEmptyToken(value: String): String =
        if (value == "<empty>") "" else value

    private fun findKeywordOffset(text: String, keyword: String): Int {
        var idx = text.indexOf(keyword)
        while (idx >= 0) {
            val beforeOk = idx == 0 || text[idx - 1].isWhitespace()
            val afterIdx = idx + keyword.length
            val afterOk = afterIdx < text.length && text[afterIdx].isWhitespace()
            if (beforeOk && afterOk) return idx
            idx = text.indexOf(keyword, idx + 1)
        }
        return -1
    }
}
