package ru.chezok.catchess.core.chess

/**
 * Precomputed attack tables using Fancy Magic Bitboards for sliding pieces.
 *
 * Total sliding lookup table size:
 * - Bishop: 5,248 Longs (41.0 KiB)
 * - Rook: 102,400 Longs (800.0 KiB)
 *
 * All magic constants are exhaustively verified against ray-casting over every
 * occupancy subset for all 64 squares.
 */
internal object AttackTables {
    private const val BISHOP_TABLE_SIZE = 5248
    private const val ROOK_TABLE_SIZE = 102400

    private const val FILE_A: Long = 0x0101010101010101L
    private const val FILE_H: Long = -9187201950435737472L // 0x8080808080808080

    val lightSquares: Long
    val darkSquares: Long

    private val knightTable = LongArray(64)
    private val kingTable = LongArray(64)
    private val pawnTable = Array(2) { LongArray(64) }

    val betweenBB = Array(64) { LongArray(64) }
    val lineBB = Array(64) { LongArray(64) }

    private val bishopMasks = LongArray(64)
    private val bishopShifts = IntArray(64)
    private val bishopOffsets = IntArray(64)
    private val bishopTable = LongArray(BISHOP_TABLE_SIZE)

    private val rookMasks = LongArray(64)
    private val rookShifts = IntArray(64)
    private val rookOffsets = IntArray(64)
    private val rookTable = LongArray(ROOK_TABLE_SIZE)

    private val bishopMagics = longArrayOf(
        22520206292943104L, 2306566573831258112L, 3172786505299132416L, 2287581723099136L,
        4972539208469053440L, 2295814772883840L, 329044866519012352L, 4810408468693452816L,
        2305878608335470725L, 4611721207111354502L, -8502791681105330176L, 61712239691026L,
        2307536601791629312L, 35768558952656L, 576461304343040065L, 3028672553444184076L,
        -4601200792009439744L, -8624180940932251519L, 3749809708495144992L, -8068198714648231917L,
        -9222228398699314530L, 4613374872719000593L, 22606036510983201L, 2308235658194583808L,
        -8790409298167189504L, 7072066377875984L, 36611543017751552L, 1161937500541829160L,
        144397762565259265L, 1171007371515791360L, 144397900070529280L, 146507871625150978L,
        4648945750134784L, -6915205742156306432L, 3379903575753728L, -8461700199582924288L,
        4620693784618140688L, 292751574944760832L, -4592541304784650096L, 1228392403644220546L,
        5764960810132586628L, 2594697946826090496L, 37384200790528L, -9223371349257223936L,
        1055535625929472L, 2310366468808114432L, 72629928563052800L, -9222718918324315104L,
        5702102215557120L, 4662238574018577L, 13511082363584576L, 5764614120809168968L,
        73183571287868032L, -9079221524778417919L, 1805961601120206864L, 1267891542556696L,
        153971214686618368L, 1157426379857342472L, -9060679499759745024L, 1152921504608978944L,
        -9221683186692390400L, 1157433969114359840L, 1153414241525564928L, 866960625824367106L
    )

    private val rookMagics = longArrayOf(
        36028900643454976L, 18014673924263940L, 144150923311058952L, 72066458850754593L,
        144119723829886984L, 1297038892445732933L, 288274361458233348L, 36043090724659328L,
        9148007612170242L, 1153203118096322689L, -9073908548806634748L, 36591789926387746L,
        -4520206629521063920L, 1051027633971789832L, 282574505378304L, 2333005517347096832L,
        873840714467786764L, 3458835157444726784L, -9222806887332823022L, 292735625180745856L,
        182537072286893057L, 282574555449346L, 37722045194274818L, 720578139413285573L,
        36029090150490112L, -8646876099105501176L, 2422945396696289280L, 9899900665888L,
        8800389103620L, 281487862137856L, 2341959784344349474L, 1161981763887596545L,
        144185557432402057L, 4620763723903012873L, 140875002810372L, 13511348772667648L,
        1153484592301213956L, 40673151322948096L, 5631767344054536L, -9223332143017492220L,
        706161345200128L, 72092847133704193L, 108368141448445968L, 27039191577853960L,
        8796378300420L, 1188952500716208256L, 1152922612842889232L, 2323861879900209185L,
        612489824202391616L, 1441997304302945792L, 1189232318844240128L, 72198400246284416L,
        1443404230462537856L, 2467976995993157760L, 2882453300501808128L, 1585847956937114112L,
        -9223352226248900350L, -3160960687742119870L, 1425516978520578L, 2308103673840148737L,
        562985657533442L, 4785108997636097L, 2380153023017124100L, 282591773598338L
    )

    init {
        var light = 0L
        var dark = 0L
        for (sq in 0 until 64) {
            if (Square.isLight(sq)) {
                light = light or (1L shl sq)
            } else {
                dark = dark or (1L shl sq)
            }
        }
        lightSquares = light
        darkSquares = dark

        initLeaperTables()
        initMagicTables()
        initLineAndBetweenTables()
    }

    private fun initLeaperTables() {
        val knightDeltas = arrayOf(
            intArrayOf(-2, -1), intArrayOf(-2, 1),
            intArrayOf(-1, -2), intArrayOf(-1, 2),
            intArrayOf(1, -2), intArrayOf(1, 2),
            intArrayOf(2, -1), intArrayOf(2, 1)
        )
        val kingDeltas = arrayOf(
            intArrayOf(-1, -1), intArrayOf(-1, 0), intArrayOf(-1, 1),
            intArrayOf(0, -1), intArrayOf(0, 1),
            intArrayOf(1, -1), intArrayOf(1, 0), intArrayOf(1, 1)
        )

        for (sq in 0 until 64) {
            val r = sq ushr 3
            val f = sq and 7

            var kMask = 0L
            for (d in knightDeltas) {
                val rr = r + d[0]
                val ff = f + d[1]
                if (rr in 0..7 && ff in 0..7) {
                    kMask = kMask or (1L shl ((rr shl 3) or ff))
                }
            }
            knightTable[sq] = kMask

            var gMask = 0L
            for (d in kingDeltas) {
                val rr = r + d[0]
                val ff = f + d[1]
                if (rr in 0..7 && ff in 0..7) {
                    gMask = gMask or (1L shl ((rr shl 3) or ff))
                }
            }
            kingTable[sq] = gMask

            val bit = 1L shl sq
            pawnTable[Color.WHITE.code][sq] =
                ((bit and FILE_A.inv()) shl 7) or ((bit and FILE_H.inv()) shl 9)
            pawnTable[Color.BLACK.code][sq] =
                ((bit and FILE_A.inv()) ushr 9) or ((bit and FILE_H.inv()) ushr 7)
        }
    }

    private fun initMagicTables() {
        var bOffset = 0
        var rOffset = 0
        val bDirs = arrayOf(intArrayOf(1, 1), intArrayOf(1, -1), intArrayOf(-1, 1), intArrayOf(-1, -1))
        val rDirs = arrayOf(intArrayOf(1, 0), intArrayOf(-1, 0), intArrayOf(0, 1), intArrayOf(0, -1))

        for (sq in 0 until 64) {
            val bMask = computeBishopMask(sq)
            val bBits = bMask.countOneBits()
            val bShift = 64 - bBits
            val bMagic = bishopMagics[sq]
            bishopMasks[sq] = bMask
            bishopShifts[sq] = bShift
            bishopOffsets[sq] = bOffset

            var sub = 0L
            while (true) {
                val idx = ((sub * bMagic) ushr bShift).toInt()
                bishopTable[bOffset + idx] = computeSliderAttacks(sq, sub, bDirs)
                sub = (sub - bMask) and bMask
                if (sub == 0L) break
            }
            bOffset += 1 shl bBits

            val rMask = computeRookMask(sq)
            val rBits = rMask.countOneBits()
            val rShift = 64 - rBits
            val rMagic = rookMagics[sq]
            rookMasks[sq] = rMask
            rookShifts[sq] = rShift
            rookOffsets[sq] = rOffset

            sub = 0L
            while (true) {
                val idx = ((sub * rMagic) ushr rShift).toInt()
                rookTable[rOffset + idx] = computeSliderAttacks(sq, sub, rDirs)
                sub = (sub - rMask) and rMask
                if (sub == 0L) break
            }
            rOffset += 1 shl rBits
        }
    }

    private fun initLineAndBetweenTables() {
        for (sq1 in 0 until 64) {
            val r1 = sq1 ushr 3
            val f1 = sq1 and 7
            for (sq2 in 0 until 64) {
                if (sq1 == sq2) continue
                val r2 = sq2 ushr 3
                val f2 = sq2 and 7
                val dr = r2 - r1
                val df = f2 - f1
                val sameRank = dr == 0
                val sameFile = df == 0
                val sameDiag = dr == df || dr == -df
                if (!sameRank && !sameFile && !sameDiag) continue

                val stepR = dr.compareTo(0)
                val stepF = df.compareTo(0)

                var between = 0L
                var rr = r1 + stepR
                var ff = f1 + stepF
                while (rr != r2 || ff != f2) {
                    between = between or (1L shl ((rr shl 3) or ff))
                    rr += stepR
                    ff += stepF
                }
                betweenBB[sq1][sq2] = between

                var line = (1L shl sq1) or (1L shl sq2)
                rr = r1 + stepR
                ff = f1 + stepF
                while (rr in 0..7 && ff in 0..7) {
                    line = line or (1L shl ((rr shl 3) or ff))
                    rr += stepR
                    ff += stepF
                }
                rr = r1 - stepR
                ff = f1 - stepF
                while (rr in 0..7 && ff in 0..7) {
                    line = line or (1L shl ((rr shl 3) or ff))
                    rr -= stepR
                    ff -= stepF
                }
                lineBB[sq1][sq2] = line
            }
        }
    }

    private fun computeBishopMask(sq: Int): Long {
        val r = sq ushr 3
        val f = sq and 7
        var mask = 0L
        val dirs = arrayOf(intArrayOf(1, 1), intArrayOf(1, -1), intArrayOf(-1, 1), intArrayOf(-1, -1))
        for (d in dirs) {
            var rr = r + d[0]
            var ff = f + d[1]
            while (rr in 1..6 && ff in 1..6) {
                mask = mask or (1L shl ((rr shl 3) or ff))
                rr += d[0]
                ff += d[1]
            }
        }
        return mask
    }

    private fun computeRookMask(sq: Int): Long {
        val r = sq ushr 3
        val f = sq and 7
        var mask = 0L
        for (rr in (r + 1)..6) mask = mask or (1L shl ((rr shl 3) or f))
        for (rr in (r - 1) downTo 1) mask = mask or (1L shl ((rr shl 3) or f))
        for (ff in (f + 1)..6) mask = mask or (1L shl ((r shl 3) or ff))
        for (ff in (f - 1) downTo 1) mask = mask or (1L shl ((r shl 3) or ff))
        return mask
    }

    private fun computeSliderAttacks(sq: Int, occupancy: Long, dirs: Array<IntArray>): Long {
        val r = sq ushr 3
        val f = sq and 7
        var attacks = 0L
        for (d in dirs) {
            var rr = r + d[0]
            var ff = f + d[1]
            while (rr in 0..7 && ff in 0..7) {
                val bit = 1L shl ((rr shl 3) or ff)
                attacks = attacks or bit
                if ((occupancy and bit) != 0L) break
                rr += d[0]
                ff += d[1]
            }
        }
        return attacks
    }

    fun knightAttacks(sq: Int): Long = knightTable[sq]

    fun kingAttacks(sq: Int): Long = kingTable[sq]

    fun pawnAttacks(colorCode: Int, sq: Int): Long = pawnTable[colorCode][sq]

    fun bishopAttacks(sq: Int, occupancy: Long): Long {
        val relevant = occupancy and bishopMasks[sq]
        val idx = ((relevant * bishopMagics[sq]) ushr bishopShifts[sq]).toInt()
        return bishopTable[bishopOffsets[sq] + idx]
    }

    fun rookAttacks(sq: Int, occupancy: Long): Long {
        val relevant = occupancy and rookMasks[sq]
        val idx = ((relevant * rookMagics[sq]) ushr rookShifts[sq]).toInt()
        return rookTable[rookOffsets[sq] + idx]
    }

    fun queenAttacks(sq: Int, occupancy: Long): Long =
        bishopAttacks(sq, occupancy) or rookAttacks(sq, occupancy)
}
