package ru.chezok.catchess.core.chess

/**
 * Deterministic INTERNAL Zobrist hash table for :core:chess.
 *
 * IMPORTANT: This is an internal hash used strictly for repetition detection
 * and in-memory position keys. It is completely distinct from the Polyglot
 * Zobrist table (781 big-endian standard constants) used in :core:engine for
 * .bin opening books. Never mix these two hash spaces.
 */
object Zobrist {
    private const val SEED: Long = 5871781006564002453L // 0x517cc1b727220a95
    private const val GOLDEN: Long = -7046029254386353131L // 0x9E3779B97F4A7C15
    private const val MUL1: Long = -4658895280553007687L // 0xBF58476D1CE4E5B9
    private const val MUL2: Long = -7723592293110705685L // 0x94D049BB133111EB

    /** Piece-square keys indexed by (pieceCode * 64 + square). Size: 12 * 64 = 768. */
    val pieceKeys: LongArray = LongArray(Piece.COUNT * Square.COUNT)

    /** Castling rights keys indexed by 4-bit mask (K=1, Q=2, k=4, q=8). Size: 16. */
    val castleKeys: LongArray = LongArray(16)

    /** Legal en passant file keys indexed by file (0..7). Size: 8. */
    val epKeys: LongArray = LongArray(8)

    /** Side-to-move key, XORed when it is Black to move. */
    val sideKey: Long

    init {
        var state = SEED
        fun nextLong(): Long {
            state += GOLDEN
            var z = state
            z = (z xor (z ushr 30)) * MUL1
            z = (z xor (z ushr 27)) * MUL2
            return z xor (z ushr 31)
        }

        for (i in pieceKeys.indices) {
            pieceKeys[i] = nextLong()
        }
        for (i in castleKeys.indices) {
            castleKeys[i] = nextLong()
        }
        for (i in epKeys.indices) {
            epKeys[i] = nextLong()
        }
        sideKey = nextLong()
    }

    fun pieceKey(pieceCode: Int, square: Int): Long = pieceKeys[(pieceCode shl 6) or square]

    fun castleKey(castlingRights: Int): Long = castleKeys[castlingRights and 0x0F]

    fun epKey(file: Int): Long = epKeys[file and 7]
}
