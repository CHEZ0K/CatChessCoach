package ru.chezok.catchess.core.engine

import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import kotlin.math.exp
import kotlin.math.ln
import kotlin.random.Random

/**
 * Provides canonical 64-bit Polyglot Zobrist keys for chess positions.
 */
interface PolyglotKeyProvider {
    /**
     * Computes the canonical Polyglot Zobrist key from a FEN string.
     * Invariant: Random64[780] is XOR'd ONLY when side to move is WHITE.
     * Invariant: Random64[772 + epFile] is XOR'd ONLY when an adjacent enemy pawn can capture en passant.
     */
    fun computeKeyFromFen(fen: String): ULong
}

/**
 * Canonical Polyglot Zobrist hasher operating on a supplied [PolyglotRandomKeys] 781-key table.
 *
 * Reference canonical test vector (with verified table from assets/polyglot/random64.bin):
 * startpos = 0x463b96181691fc9cUL
 */
class PolyglotZobristHasher(
    private val random64: ULongArray,
) : PolyglotKeyProvider {

    init {
        require(random64.size == PolyglotRandomKeys.KEY_COUNT) {
            "PolyglotZobristHasher requires ${PolyglotRandomKeys.KEY_COUNT} keys, got ${random64.size}"
        }
    }

    override fun computeKeyFromFen(fen: String): ULong {
        val parts = fen.trim().split(WHITESPACE_REGEX)
        require(parts.size >= 4) { "Invalid FEN (need at least 4 fields): $fen" }

        val boardField = parts[0]
        val sideField = parts[1]
        val castlingField = parts[2]
        val epField = parts[3]

        val board = IntArray(64) { -1 }
        val ranks = boardField.split('/')
        require(ranks.size == 8) { "Invalid FEN board field: $boardField" }

        var hash = 0UL
        for (fenRank in 0 until 8) {
            val rank = 7 - fenRank
            var file = 0
            for (ch in ranks[fenRank]) {
                if (ch in '1'..'8') {
                    file += ch - '0'
                } else {
                    val pieceCode = fenCharToPolyglotPieceCode(ch)
                        ?: throw IllegalArgumentException("Invalid FEN piece char: $ch")
                    require(file in 0..7) { "FEN rank overflow in: $boardField" }
                    val sq = rank * 8 + file
                    board[sq] = pieceCode
                    hash = hash xor random64[64 * pieceCode + sq]
                    file++
                }
            }
            require(file == 8) { "FEN rank width mismatch in: $boardField" }
        }

        // Castling rights: 768=K, 769=Q, 770=k, 771=q
        if ('K' in castlingField) hash = hash xor random64[PolyglotRandomKeys.CASTLE_OFFSET + 0]
        if ('Q' in castlingField) hash = hash xor random64[PolyglotRandomKeys.CASTLE_OFFSET + 1]
        if ('k' in castlingField) hash = hash xor random64[PolyglotRandomKeys.CASTLE_OFFSET + 2]
        if ('q' in castlingField) hash = hash xor random64[PolyglotRandomKeys.CASTLE_OFFSET + 3]

        val whiteToMove = sideField == "w"

        // En passant: XOR ONLY if an adjacent enemy pawn exists on the capturing rank.
        if (epField != "-" && epField.length == 2) {
            val epFile = epField[0].lowercaseChar() - 'a'
            val epRank = epField[1] - '1'
            if (epFile in 0..7 && epRank in 0..7) {
                val hasAdjacentCapturingPawn = if (whiteToMove && epRank == 5) {
                    (epFile > 0 && board[4 * 8 + (epFile - 1)] == WHITE_PAWN) ||
                        (epFile < 7 && board[4 * 8 + (epFile + 1)] == WHITE_PAWN)
                } else if (!whiteToMove && epRank == 2) {
                    (epFile > 0 && board[3 * 8 + (epFile - 1)] == BLACK_PAWN) ||
                        (epFile < 7 && board[3 * 8 + (epFile + 1)] == BLACK_PAWN)
                } else {
                    false
                }
                if (hasAdjacentCapturingPawn) {
                    hash = hash xor random64[PolyglotRandomKeys.EN_PASSANT_OFFSET + epFile]
                }
            }
        }

        // CRITICAL CANONICAL RULE: Random64[780] is XOR'd ONLY when WHITE is to move.
        if (whiteToMove) {
            hash = hash xor random64[PolyglotRandomKeys.TURN_INDEX]
        }

        return hash
    }

    companion object {
        const val STARTPOS_POLYGLOT_KEY: ULong = 0x463b96181691fc9cUL

        private const val BLACK_PAWN = 0
        private const val WHITE_PAWN = 1

        private val WHITESPACE_REGEX = Regex("\\s+")

        /**
         * Canonical Polyglot piece ordering (alternating black then white):
         * 0=p, 1=P, 2=n, 3=N, 4=b, 5=B, 6=r, 7=R, 8=q, 9=Q, 10=k, 11=K.
         */
        fun fenCharToPolyglotPieceCode(ch: Char): Int? = when (ch) {
            'p' -> 0
            'P' -> 1
            'n' -> 2
            'N' -> 3
            'b' -> 4
            'B' -> 5
            'r' -> 6
            'R' -> 7
            'q' -> 8
            'Q' -> 9
            'k' -> 10
            'K' -> 11
            else -> null
        }
    }
}

@JvmInline
value class PolyglotMove(val raw: UShort) {
    val dstFile: Int get() = raw.toInt() and 0x7
    val dstRank: Int get() = (raw.toInt() ushr 3) and 0x7
    val srcFile: Int get() = (raw.toInt() ushr 6) and 0x7
    val srcRank: Int get() = (raw.toInt() ushr 9) and 0x7
    val promotionCode: Int get() = (raw.toInt() ushr 12) and 0x7

    fun toRawUci(): String {
        val promo = when (promotionCode) {
            1 -> "n"
            2 -> "b"
            3 -> "r"
            4 -> "q"
            else -> ""
        }
        return buildString(5) {
            append(('a'.code + srcFile).toChar())
            append(('1'.code + srcRank).toChar())
            append(('a'.code + dstFile).toChar())
            append(('1'.code + dstRank).toChar())
            append(promo)
        }
    }

    /**
     * Converts Polyglot move encoding to standard UCI notation.
     * In standard chess, Polyglot encodes castling as king-to-rook (e1h1, e1a1, e8h8, e8a8),
     * which must be converted to e1g1, e1c1, e8g8, e8c8.
     */
    fun toStandardUci(fen: String, chess960: Boolean = false): String {
        val rawUci = toRawUci()
        if (chess960) return rawUci
        return PolyglotMoveConverter.convertCastlingIfNeeded(rawUci, fen)
    }

    companion object {
        fun encode(
            srcFile: Int,
            srcRank: Int,
            dstFile: Int,
            dstRank: Int,
            promotionCode: Int = 0,
        ): PolyglotMove {
            val raw = (dstFile and 0x7) or
                ((dstRank and 0x7) shl 3) or
                ((srcFile and 0x7) shl 6) or
                ((srcRank and 0x7) shl 9) or
                ((promotionCode and 0x7) shl 12)
            return PolyglotMove(raw.toUShort())
        }
    }
}

object PolyglotMoveConverter {
    private val CASTLE_MAP = mapOf(
        "e1h1" to "e1g1",
        "e1a1" to "e1c1",
        "e8h8" to "e8g8",
        "e8a8" to "e8c8",
    )

    fun convertCastlingIfNeeded(rawUci: String, fen: String): String {
        val mapped = CASTLE_MAP[rawUci] ?: return rawUci
        val parts = fen.trim().split(Regex("\\s+"))
        if (parts.size < 3) return rawUci
        val board = parts[0]
        val castling = parts[2]
        val isWhiteKingOnE1 = when (rawUci) {
            "e1h1" -> 'K' in castling && pieceAtFromBoard(board, 4, 0) == 'K'
            "e1a1" -> 'Q' in castling && pieceAtFromBoard(board, 4, 0) == 'K'
            "e8h8" -> 'k' in castling && pieceAtFromBoard(board, 4, 7) == 'k'
            "e8a8" -> 'q' in castling && pieceAtFromBoard(board, 4, 7) == 'k'
            else -> false
        }
        return if (isWhiteKingOnE1) mapped else rawUci
    }

    private fun pieceAtFromBoard(boardField: String, targetFile: Int, targetRank: Int): Char? {
        val ranks = boardField.split('/')
        if (ranks.size != 8) return null
        val row = ranks[7 - targetRank]
        var file = 0
        for (ch in row) {
            if (ch in '1'..'8') {
                val skip = ch - '0'
                if (targetFile in file until (file + skip)) return null
                file += skip
            } else {
                if (file == targetFile) return ch
                file++
            }
        }
        return null
    }
}

data class PolyglotEntry(
    val key: ULong,
    val move: PolyglotMove,
    val weight: Int,
    val learn: UInt,
)

data class ResolvedBookMove(
    val uci: String,
    val weight: Int,
    val probability: Double,
    val sourceBookId: String,
)

data class BookSelectionParams(
    val minWeight: Int = 1,
    val topK: Int = 5,
    val temperature: Double = 1.0,
    val maxPly: Int = 24,
    val chess960: Boolean = false,
)

/**
 * Reader for 16-byte big-endian Polyglot opening books (.bin) using unsigned ULong binary search.
 */
interface PolyglotBookReader : AutoCloseable {
    val bookId: String
    val entryCount: Long
    val isValid: Boolean

    fun lookup(key: ULong): List<PolyglotEntry>

    fun pickMove(
        fen: String,
        key: ULong,
        currentPly: Int,
        legalMovesUci: Set<String>,
        params: BookSelectionParams = BookSelectionParams(),
        random: Random = Random.Default,
    ): ResolvedBookMove?

    fun isBookMove(
        fen: String,
        key: ULong,
        uciMove: String,
        minWeight: Int = 5,
        chess960: Boolean = false,
    ): Boolean

    companion object {
        const val ENTRY_SIZE_BYTES = 16

        fun fromBytes(bookId: String, bytes: ByteArray): PolyglotBookReader =
            BufferPolyglotBookReader(
                bookId = bookId,
                buffer = ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN),
                byteSize = bytes.size.toLong(),
            )

        fun openFile(file: File, bookId: String = file.nameWithoutExtension): PolyglotBookReader {
            val raf = RandomAccessFile(file, "r")
            val size = raf.length()
            if (size % ENTRY_SIZE_BYTES != 0L || size <= 0L) {
                raf.close()
                return EmptyPolyglotBookReader(bookId)
            }
            return if (size <= Int.MAX_VALUE.toLong()) {
                val channel = raf.channel
                val mapped = channel.map(FileChannel.MapMode.READ_ONLY, 0L, size)
                mapped.order(ByteOrder.BIG_ENDIAN)
                BufferPolyglotBookReader(
                    bookId = bookId,
                    buffer = mapped,
                    byteSize = size,
                    onClose = {
                        try {
                            channel.close()
                        } finally {
                            raf.close()
                        }
                    },
                )
            } else {
                LargeFilePolyglotBookReader(bookId = bookId, raf = raf, byteSize = size)
            }
        }
    }
}

private abstract class BasePolyglotBookReader : PolyglotBookReader {

    protected abstract fun readKeyAt(index: Long): ULong
    protected abstract fun readEntryAt(index: Long): PolyglotEntry

    override fun lookup(key: ULong): List<PolyglotEntry> {
        if (!isValid || entryCount <= 0L) return emptyList()
        var low = 0L
        var high = entryCount
        while (low < high) {
            val mid = (low + high) ushr 1
            val midKey = readKeyAt(mid)
            if (midKey < key) {
                low = mid + 1L
            } else {
                high = mid
            }
        }
        val matches = mutableListOf<PolyglotEntry>()
        var idx = low
        while (idx < entryCount && readKeyAt(idx) == key) {
            matches.add(readEntryAt(idx))
            idx++
        }
        return matches
    }

    override fun pickMove(
        fen: String,
        key: ULong,
        currentPly: Int,
        legalMovesUci: Set<String>,
        params: BookSelectionParams,
        random: Random,
    ): ResolvedBookMove? {
        if (!isValid || currentPly > params.maxPly) return null
        val entries = lookup(key)
        if (entries.isEmpty()) return null

        val filtered = entries
            .asSequence()
            .filter { it.weight > 0 && it.weight >= params.minWeight }
            .map { entry -> entry.move.toStandardUci(fen, params.chess960) to entry.weight }
            .filter { (uci, _) -> legalMovesUci.isEmpty() || uci in legalMovesUci }
            .sortedWith(compareByDescending<Pair<String, Int>> { it.second }.thenBy { it.first })
            .take(params.topK.coerceAtLeast(1))
            .toList()

        if (filtered.isEmpty()) return null

        val temperature = params.temperature.coerceAtLeast(0.0)
        if (temperature <= 1e-4 || filtered.size == 1) {
            val best = filtered.first()
            return ResolvedBookMove(
                uci = best.first,
                weight = best.second,
                probability = 1.0,
                sourceBookId = bookId,
            )
        }

        // Numerically stable log-temperature softmax: z_i = ln(w_i) / T
        val logits = DoubleArray(filtered.size) { i ->
            ln(filtered[i].second.toDouble()) / temperature
        }
        val maxLogit = logits.maxOrNull() ?: 0.0
        val expVals = DoubleArray(filtered.size) { i -> exp(logits[i] - maxLogit) }
        val sumExp = expVals.sum()
        if (sumExp <= 0.0 || !sumExp.isFinite()) {
            val best = filtered.first()
            return ResolvedBookMove(best.first, best.second, 1.0, bookId)
        }

        val probs = DoubleArray(filtered.size) { i -> expVals[i] / sumExp }
        val roll = random.nextDouble()
        var cumulative = 0.0
        for (i in filtered.indices) {
            cumulative += probs[i]
            if (roll <= cumulative || i == filtered.lastIndex) {
                return ResolvedBookMove(
                    uci = filtered[i].first,
                    weight = filtered[i].second,
                    probability = probs[i],
                    sourceBookId = bookId,
                )
            }
        }
        val fallback = filtered.last()
        return ResolvedBookMove(fallback.first, fallback.second, probs.last(), bookId)
    }

    override fun isBookMove(
        fen: String,
        key: ULong,
        uciMove: String,
        minWeight: Int,
        chess960: Boolean,
    ): Boolean {
        if (!isValid) return false
        val normalized = uciMove.trim().lowercase()
        return lookup(key).any { entry ->
            entry.weight >= minWeight &&
                entry.move.toStandardUci(fen, chess960).equals(normalized, ignoreCase = true)
        }
    }
}

private class BufferPolyglotBookReader(
    override val bookId: String,
    private val buffer: ByteBuffer,
    byteSize: Long,
    private val onClose: (() -> Unit)? = null,
) : BasePolyglotBookReader() {

    override val isValid: Boolean =
        byteSize > 0L && byteSize % PolyglotBookReader.ENTRY_SIZE_BYTES == 0L

    override val entryCount: Long =
        if (isValid) byteSize / PolyglotBookReader.ENTRY_SIZE_BYTES else 0L

    override fun readKeyAt(index: Long): ULong {
        val offset = (index * PolyglotBookReader.ENTRY_SIZE_BYTES).toInt()
        return buffer.getLong(offset).toULong()
    }

    override fun readEntryAt(index: Long): PolyglotEntry {
        val offset = (index * PolyglotBookReader.ENTRY_SIZE_BYTES).toInt()
        val key = buffer.getLong(offset).toULong()
        val rawMove = buffer.getShort(offset + 8).toUShort()
        val weight = buffer.getShort(offset + 10).toInt() and 0xFFFF
        val learn = buffer.getInt(offset + 12).toUInt()
        return PolyglotEntry(key, PolyglotMove(rawMove), weight, learn)
    }

    override fun close() {
        onClose?.invoke()
    }
}

private class LargeFilePolyglotBookReader(
    override val bookId: String,
    private val raf: RandomAccessFile,
    byteSize: Long,
) : BasePolyglotBookReader() {

    override val isValid: Boolean =
        byteSize > 0L && byteSize % PolyglotBookReader.ENTRY_SIZE_BYTES == 0L

    override val entryCount: Long =
        if (isValid) byteSize / PolyglotBookReader.ENTRY_SIZE_BYTES else 0L

    private val lock = Any()
    private val scratch = ByteArray(PolyglotBookReader.ENTRY_SIZE_BYTES)
    private val scratchBuf = ByteBuffer.wrap(scratch).order(ByteOrder.BIG_ENDIAN)

    override fun readKeyAt(index: Long): ULong = synchronized(lock) {
        raf.seek(index * PolyglotBookReader.ENTRY_SIZE_BYTES)
        raf.readFully(scratch, 0, 8)
        scratchBuf.getLong(0).toULong()
    }

    override fun readEntryAt(index: Long): PolyglotEntry = synchronized(lock) {
        raf.seek(index * PolyglotBookReader.ENTRY_SIZE_BYTES)
        raf.readFully(scratch)
        val key = scratchBuf.getLong(0).toULong()
        val rawMove = scratchBuf.getShort(8).toUShort()
        val weight = scratchBuf.getShort(10).toInt() and 0xFFFF
        val learn = scratchBuf.getInt(12).toUInt()
        PolyglotEntry(key, PolyglotMove(rawMove), weight, learn)
    }

    override fun close() {
        synchronized(lock) {
            raf.close()
        }
    }
}

private class EmptyPolyglotBookReader(override val bookId: String) : BasePolyglotBookReader() {
    override val entryCount: Long = 0L
    override val isValid: Boolean = false
    override fun readKeyAt(index: Long): ULong = 0UL
    override fun readEntryAt(index: Long): PolyglotEntry =
        PolyglotEntry(0UL, PolyglotMove(0u), 0, 0u)
    override fun close() = Unit
}
