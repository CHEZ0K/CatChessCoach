package ru.chezok.catchess.core.chess

import java.io.BufferedReader
import kotlin.math.roundToInt

/**
 * Streaming PGN parser and serializer supporting headers, nested variations (RAV),
 * comments (`{...}` and `;...`), embedded commands (`[%eval ...]`, `[%clk ...]`,
 * `[%cal ...]`, `[%csl ...]`), NAGs (`$0..$255` and symbolic `!`, `?`, etc.), and
 * custom `[SetUp "1"]` / `[FEN "..."]` starting positions.
 */
object PgnParser {
    private const val MAX_VARIATION_DEPTH = 64

    private val SEVEN_TAG_ROSTER = listOf(
        "Event", "Site", "Date", "Round", "White", "Black", "Result"
    )

    private val EMBEDDED_CMD_REGEX = Regex("""\[%([a-zA-Z]+)\s+([^\]]+)]""")
    private val CLK_REGEX = Regex("""^(\d+):(\d{1,2}):(\d{1,2}(?:\.\d+)?)$""")

    private sealed interface Token {
        data class Tag(val name: String, val value: String) : Token
        data class MoveNumber(val text: String) : Token
        data class Comment(val text: String) : Token
        data object RavOpen : Token
        data object RavClose : Token
        data class Nag(val code: Int) : Token
        data class Result(val termination: GameTermination) : Token
        data class San(val text: String) : Token
    }

    private data class BranchFrame(
        val parentNode: GameNode,
        val lastNode: GameNode,
        val positionBeforeLast: Position,
        val currentPosition: Position
    )

    /**
     * Parses a single PGN game string into a [PgnGame].
     */
    fun parseSingle(pgn: String): PgnGame {
        val cleaned = stripBom(pgn)
        val tokens = tokenize(cleaned)
        return parseGameFromTokens(tokens)
    }

    /**
     * Lazily parses a multi-game PGN string into a [Sequence] of [PgnGame].
     */
    fun parseSequence(pgn: String): Sequence<PgnGame> =
        parseSequence(stripBom(pgn).reader().buffered())

    /**
     * Lazily parses a multi-game PGN stream from [reader] without loading the whole file.
     */
    fun parseSequence(reader: BufferedReader): Sequence<PgnGame> = sequence {
        val buffer = StringBuilder()
        var inBraceComment = false
        var inString = false
        var escaped = false
        var hasSeenMoveText = false
        var isFirstLine = true

        fun flushCurrentGame(): PgnGame? {
            val chunk = buffer.toString().trim()
            buffer.setLength(0)
            hasSeenMoveText = false
            if (chunk.isEmpty()) return null
            return parseSingle(chunk)
        }

        while (true) {
            var line = reader.readLine() ?: break
            if (isFirstLine) {
                line = stripBom(line)
                isFirstLine = false
            }

            val trimmed = line.trim()
            // Start of a new game header after movetext of the previous game.
            if (!inBraceComment && !inString && hasSeenMoveText && trimmed.startsWith("[")) {
                flushCurrentGame()?.let { yield(it) }
            }

            if (!inBraceComment && !inString && trimmed.isNotEmpty() && !trimmed.startsWith("[")) {
                hasSeenMoveText = true
            }

            buffer.append(line).append('\n')

            // Track comment/string state across lines.
            var i = 0
            while (i < line.length) {
                val ch = line[i]
                if (inBraceComment) {
                    if (ch == '}') inBraceComment = false
                } else if (inString) {
                    if (escaped) {
                        escaped = false
                    } else if (ch == '\\') {
                        escaped = true
                    } else if (ch == '"') {
                        inString = false
                    }
                } else {
                    when (ch) {
                        '{' -> inBraceComment = true
                        '"' -> inString = true
                        ';' -> break // Rest of line is a comment.
                    }
                }
                i++
            }
        }

        flushCurrentGame()?.let { yield(it) }
    }

    /**
     * Exports a [PgnGame] to canonical PGN text with headers, comments, NAGs,
     * nested variations, and line wrapping at [wrapColumn].
     */
    fun exportPgn(game: PgnGame, wrapColumn: Int = 80): String {
        val sb = StringBuilder()
        val emittedHeaders = LinkedHashSet<String>()

        for (key in SEVEN_TAG_ROSTER) {
            val value = if (key == "Result") {
                game.headers[key] ?: game.termination.pgnToken
            } else {
                game.headers[key]
            }
            if (value != null) {
                sb.append('[').append(key).append(" \"").append(escapeTagValue(value)).append("\"]\n")
                emittedHeaders.add(key)
            }
        }
        for ((key, value) in game.headers) {
            if (emittedHeaders.add(key)) {
                sb.append('[').append(key).append(" \"").append(escapeTagValue(value)).append("\"]\n")
            }
        }

        if (sb.isNotEmpty()) {
            sb.append('\n')
        }

        val tokens = ArrayList<String>()
        game.root.comment?.takeIf { it.isNotBlank() }?.let {
            tokens.add("{ $it }")
        }
        exportLine(game.root, tokens, forceMoveNumber = true)
        tokens.add(game.termination.pgnToken)

        var lineLen = 0
        for (tok in tokens) {
            if (lineLen == 0) {
                sb.append(tok)
                lineLen = tok.length
            } else if (lineLen + 1 + tok.length <= wrapColumn) {
                sb.append(' ').append(tok)
                lineLen += 1 + tok.length
            } else {
                sb.append('\n').append(tok)
                lineLen = tok.length
            }
        }
        sb.append('\n')
        return sb.toString()
    }

    private fun exportLine(
        parent: GameNode,
        out: MutableList<String>,
        forceMoveNumber: Boolean
    ) {
        val main = parent.mainlineChild ?: return
        var cursor: GameNode? = main
        var needMoveNumber = forceMoveNumber

        while (cursor != null) {
            val moveNum = (cursor.ply + 1) / 2
            val isWhiteMove = (cursor.ply % 2) == 1
            if (isWhiteMove) {
                out.add("$moveNum.")
            } else if (needMoveNumber) {
                out.add("$moveNum...")
            }
            cursor.san?.let { out.add(it) }
            for (nag in cursor.nags) {
                out.add("$$nag")
            }
            val commentText = formatNodeComment(cursor)
            if (commentText != null) {
                out.add("{ $commentText }")
                needMoveNumber = isWhiteMove
            } else {
                needMoveNumber = false
            }

            // Export alternative variations branching from cursor.parent right after this move.
            val siblings = cursor.parent?.variations ?: emptyList()
            for (variation in siblings) {
                val varTokens = ArrayList<String>()
                appendVariationNode(variation, varTokens)
                if (varTokens.isNotEmpty()) {
                    varTokens[0] = "(" + varTokens[0]
                    varTokens[varTokens.lastIndex] = varTokens.last() + ")"
                    out.addAll(varTokens)
                    needMoveNumber = isWhiteMove
                }
            }

            cursor = cursor.mainlineChild
        }
    }

    private fun appendVariationNode(node: GameNode, out: MutableList<String>) {
        val moveNum = (node.ply + 1) / 2
        val isWhiteMove = (node.ply % 2) == 1
        out.add(if (isWhiteMove) "$moveNum." else "$moveNum...")
        node.san?.let { out.add(it) }
        for (nag in node.nags) {
            out.add("$$nag")
        }
        formatNodeComment(node)?.let { out.add("{ $it }") }
        exportLine(node, out, forceMoveNumber = formatNodeComment(node) != null)
    }

    private fun formatNodeComment(node: GameNode): String? {
        val raw = node.comment?.trim()
        if (!raw.isNullOrEmpty()) return raw
        return null
    }

    private fun parseGameFromTokens(tokens: List<Token>): PgnGame {
        val headers = LinkedHashMap<String, String>()
        val warnings = ArrayList<String>()
        var idx = 0

        while (idx < tokens.size) {
            val tok = tokens[idx]
            if (tok is Token.Tag) {
                headers[tok.name] = tok.value
                idx++
            } else {
                break
            }
        }

        val initialFen = if (headers["SetUp"] == "1" && !headers["FEN"].isNullOrBlank()) {
            headers["FEN"]!!.trim()
        } else {
            headers["FEN"]?.takeIf { it.isNotBlank() }?.trim() ?: FenCodec.STARTPOS_FEN
        }

        val initialPosition = FenCodec.decodeOrNull(initialFen) ?: run {
            warnings.add("Invalid initial FEN '$initialFen', falling back to startpos")
            Position.startPosition()
        }
        val canonicalInitFen = initialPosition.toFen()

        val root = GameNode(ply = 0, fen = canonicalInitFen)
        var currentNode = root
        var currentPosition = initialPosition.copy()
        var positionBeforeLast = initialPosition.copy()
        var hasPlayedMoveInBranch = false
        val stack = ArrayDeque<BranchFrame>()
        var termination = GameTermination.fromPgnResult(headers["Result"] ?: "*")
        var skipVariationDepth = 0

        while (idx < tokens.size) {
            val tok = tokens[idx++]
            if (skipVariationDepth > 0) {
                when (tok) {
                    is Token.RavOpen -> skipVariationDepth++
                    is Token.RavClose -> skipVariationDepth--
                    else -> Unit
                }
                continue
            }

            when (tok) {
                is Token.Tag -> {
                    headers[tok.name] = tok.value
                }
                is Token.MoveNumber -> Unit
                is Token.Comment -> {
                    applyComment(currentNode, tok.text)
                }
                is Token.Nag -> {
                    if (tok.code in 0..255) {
                        currentNode.nags.add(tok.code)
                    }
                }
                is Token.Result -> {
                    termination = tok.termination
                }
                is Token.RavOpen -> {
                    if (stack.size >= MAX_VARIATION_DEPTH) {
                        warnings.add("Variation nesting exceeded max depth $MAX_VARIATION_DEPTH")
                        skipVariationDepth = 1
                        continue
                    }
                    val branchParent = if (hasPlayedMoveInBranch && currentNode.parent != null) {
                        currentNode.parent!!
                    } else {
                        currentNode
                    }
                    val branchPos = if (hasPlayedMoveInBranch && currentNode.parent != null) {
                        positionBeforeLast.copy()
                    } else {
                        currentPosition.copy()
                    }
                    stack.addLast(
                        BranchFrame(
                            parentNode = branchParent,
                            lastNode = currentNode,
                            positionBeforeLast = positionBeforeLast.copy(),
                            currentPosition = currentPosition.copy()
                        )
                    )
                    currentNode = branchParent
                    currentPosition = branchPos
                    positionBeforeLast = branchPos.copy()
                    hasPlayedMoveInBranch = false
                }
                is Token.RavClose -> {
                    if (stack.isEmpty()) {
                        warnings.add("Unmatched closing parenthesis ')' in PGN")
                    } else {
                        val frame = stack.removeLast()
                        currentNode = frame.lastNode
                        currentPosition = frame.currentPosition
                        positionBeforeLast = frame.positionBeforeLast
                        hasPlayedMoveInBranch = currentNode.parent != null
                    }
                }
                is Token.San -> {
                    if (tok.text.equals("e.p.", ignoreCase = true) || tok.text.equals("ep", ignoreCase = true)) {
                        continue
                    }
                    val move = SanCodec.parseSan(currentPosition, tok.text)
                    if (move == null) {
                        warnings.add("Illegal or ambiguous SAN move '${tok.text}' at ply ${currentNode.ply + 1}")
                        continue
                    }
                    val canonicalSan = SanCodec.toSan(currentPosition, move)
                    positionBeforeLast = currentPosition.copy()
                    currentPosition.makeMove(move)
                    val nextFen = currentPosition.toFen()
                    val nextNode = currentNode.findOrAddChild(move, canonicalSan, nextFen)
                    currentNode = nextNode
                    hasPlayedMoveInBranch = true

                    // Extract trailing symbolic annotation (!, ?, !!, ??, !?, ?!) attached to SAN.
                    extractTrailingNag(tok.text)?.let { currentNode.nags.add(it) }
                }
            }
        }

        if (stack.isNotEmpty()) {
            warnings.add("Unclosed variation parenthesis '(' count=${stack.size}")
        }

        return PgnGame(
            headers = headers,
            root = root,
            termination = termination,
            initialFen = canonicalInitFen,
            warnings = warnings
        )
    }

    private fun applyComment(node: GameNode, rawText: String) {
        val trimmed = rawText.trim()
        if (trimmed.isEmpty()) return
        node.comment = if (node.comment.isNullOrEmpty()) trimmed else "${node.comment} $trimmed"

        for (match in EMBEDDED_CMD_REGEX.findAll(trimmed)) {
            val key = match.groupValues[1].lowercase()
            val value = match.groupValues[2].trim()
            node.embeddedAnnotations[key] = value
            when (key) {
                "eval" -> parseEvalAnnotation(value)?.let { node.evalAnnotation = it }
                "clk" -> parseClockSeconds(value)?.let { node.clockSeconds = it }
            }
        }
    }

    private fun parseEvalAnnotation(raw: String): EvalAnnotation? {
        val value = raw.trim()
        if (value.startsWith("#")) {
            val mate = value.substring(1).toIntOrNull() ?: return null
            return EvalAnnotation(mate = mate)
        }
        val pawns = value.toDoubleOrNull() ?: return null
        return EvalAnnotation(cp = (pawns * 100.0).roundToInt())
    }

    private fun parseClockSeconds(raw: String): Double? {
        val m = CLK_REGEX.matchEntire(raw.trim()) ?: return null
        val hours = m.groupValues[1].toLongOrNull() ?: return null
        val minutes = m.groupValues[2].toLongOrNull() ?: return null
        val seconds = m.groupValues[3].toDoubleOrNull() ?: return null
        return hours * 3600.0 + minutes * 60.0 + seconds
    }

    private fun extractTrailingNag(sanToken: String): Int? {
        var idx = sanToken.length - 1
        while (idx >= 0 && sanToken[idx] in " \t+#") idx--
        val end = idx + 1
        while (idx >= 0 && sanToken[idx] in "!?") idx--
        val suffix = sanToken.substring(idx + 1, end)
        return when (suffix) {
            "!" -> 1
            "?" -> 2
            "!!" -> 3
            "??" -> 4
            "!?" -> 5
            "?!" -> 6
            else -> null
        }
    }

    private fun tokenize(input: String): List<Token> {
        val tokens = ArrayList<Token>()
        val n = input.length
        var i = 0

        while (i < n) {
            val ch = input[i]
            when {
                ch.isWhitespace() -> i++
                ch == '{' -> {
                    val start = i + 1
                    val end = input.indexOf('}', start)
                    if (end < 0) {
                        tokens.add(Token.Comment(input.substring(start)))
                        i = n
                    } else {
                        tokens.add(Token.Comment(input.substring(start, end)))
                        i = end + 1
                    }
                }
                ch == ';' -> {
                    val start = i + 1
                    val end = input.indexOf('\n', start).let { if (it < 0) n else it }
                    tokens.add(Token.Comment(input.substring(start, end).trimEnd('\r')))
                    i = end + 1
                }
                ch == '[' -> {
                    val tagResult = readTag(input, i)
                    if (tagResult != null) {
                        tokens.add(tagResult.first)
                        i = tagResult.second
                    } else {
                        i++
                    }
                }
                ch == '(' -> {
                    tokens.add(Token.RavOpen)
                    i++
                }
                ch == ')' -> {
                    tokens.add(Token.RavClose)
                    i++
                }
                ch == '$' -> {
                    val start = i + 1
                    var j = start
                    while (j < n && input[j].isDigit()) j++
                    val code = input.substring(start, j).toIntOrNull()
                    if (code != null) {
                        tokens.add(Token.Nag(code))
                    }
                    i = j
                }
                ch == '*' -> {
                    tokens.add(Token.Result(GameTermination.ONGOING))
                    i++
                }
                else -> {
                    val start = i
                    while (i < n && !input[i].isWhitespace() && input[i] !in "{}();[]$") {
                        i++
                    }
                    val word = input.substring(start, i)
                    if (word.isEmpty()) continue
                    when (word) {
                        "1-0" -> tokens.add(Token.Result(GameTermination.WHITE_WINS))
                        "0-1" -> tokens.add(Token.Result(GameTermination.BLACK_WINS))
                        "1/2-1/2" -> tokens.add(Token.Result(GameTermination.DRAW))
                        "*" -> tokens.add(Token.Result(GameTermination.ONGOING))
                        else -> emitWordTokens(word, tokens)
                    }
                }
            }
        }
        return tokens
    }

    private fun emitWordTokens(word: String, tokens: MutableList<Token>) {
        // Handle move numbers glued to SAN (e.g. "1.e4" or "12...Nf6").
        var idx = 0
        while (idx < word.length && word[idx].isDigit()) idx++
        if (idx > 0 && idx < word.length && word[idx] == '.') {
            while (idx < word.length && word[idx] == '.') idx++
            tokens.add(Token.MoveNumber(word.substring(0, idx)))
            val rest = word.substring(idx)
            if (rest.isNotEmpty()) {
                when (rest) {
                    "1-0" -> tokens.add(Token.Result(GameTermination.WHITE_WINS))
                    "0-1" -> tokens.add(Token.Result(GameTermination.BLACK_WINS))
                    "1/2-1/2" -> tokens.add(Token.Result(GameTermination.DRAW))
                    "*" -> tokens.add(Token.Result(GameTermination.ONGOING))
                    else -> tokens.add(Token.San(rest))
                }
            }
        } else if (idx == word.length && word.all { it.isDigit() || it == '.' }) {
            tokens.add(Token.MoveNumber(word))
        } else if (word.all { it == '.' }) {
            tokens.add(Token.MoveNumber(word))
        } else if (word.endsWith('.') && word.dropLastWhile { it == '.' }.all { it.isDigit() }) {
            tokens.add(Token.MoveNumber(word))
        } else {
            tokens.add(Token.San(word))
        }
    }

    private fun readTag(input: String, openBracketIdx: Int): Pair<Token.Tag, Int>? {
        val n = input.length
        var i = openBracketIdx + 1
        while (i < n && input[i].isWhitespace()) i++
        val nameStart = i
        while (i < n && !input[i].isWhitespace() && input[i] != '"' && input[i] != ']') i++
        val name = input.substring(nameStart, i)
        if (name.isEmpty()) return null
        while (i < n && input[i].isWhitespace()) i++
        if (i >= n || input[i] != '"') return null
        i++
        val valueSb = StringBuilder()
        var escaped = false
        while (i < n) {
            val ch = input[i++]
            if (escaped) {
                valueSb.append(ch)
                escaped = false
            } else if (ch == '\\') {
                escaped = true
            } else if (ch == '"') {
                break
            } else {
                valueSb.append(ch)
            }
        }
        while (i < n && input[i] != ']') i++
        if (i < n && input[i] == ']') i++
        return Token.Tag(name, valueSb.toString()) to i
    }

    private fun escapeTagValue(value: String): String =
        value.replace("\\", "\\\\").replace("\"", "\\\"")

    private fun stripBom(text: String): String =
        if (text.isNotEmpty() && text[0] == '\uFEFF') text.substring(1) else text
}
