package ru.chezok.catchess.core.engine

import android.content.Context
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Loader for the canonical 781-element Polyglot Random64 table (big-endian uint64, 6248 bytes).
 *
 * TODO(CI): Bundle the verified canonical `assets/polyglot/random64.bin` generated from
 * `python-chess` (`chess.polyglot.POLYGLOT_RANDOM_ARRAY`) and verify all 6 canonical test vectors
 * in CI, including:
 * - startpos: `0x463b96181691fc9cUL`
 * - 1. e4: `0x823c9b50fd114196UL`
 * - 1. e4 d5: `0x0756b94461c50fb0UL`
 * - 1. e4 d5 2. e5: `0x662fafb965db29d4UL`
 * - 1. e4 d5 2. e5 f5: `0x22a48b5a8e47ff78UL`
 * - 1. e4 d5 2. e5 f5 3. Ke2: `0x652a607ca3f242c1UL`
 *
 * Intentionally contains no fabricated random constants.
 */
object PolyglotRandomKeys {
    const val KEY_COUNT: Int = 781
    const val BYTE_SIZE: Int = KEY_COUNT * 8
    const val ASSET_PATH: String = "polyglot/random64.bin"

    const val CASTLE_OFFSET: Int = 768
    const val EN_PASSANT_OFFSET: Int = 772
    const val TURN_INDEX: Int = 780

    /**
     * Parses a big-endian 6248-byte stream into the 781-element [ULongArray].
     */
    fun readFromStream(input: InputStream): ULongArray {
        val bytes = input.readBytes()
        return readFromBytes(bytes)
    }

    /**
     * Parses a big-endian 6248-byte array into the 781-element [ULongArray].
     */
    fun readFromBytes(bytes: ByteArray): ULongArray {
        require(bytes.size == BYTE_SIZE) {
            "Expected exactly $BYTE_SIZE bytes for Polyglot Random64[781], got ${bytes.size}"
        }
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN)
        return ULongArray(KEY_COUNT) { buf.long.toULong() }
    }

    /**
     * Loads the canonical table from Android assets at [ASSET_PATH], or returns null if absent.
     */
    fun loadFromAssetsOrNull(context: Context): ULongArray? = try {
        context.assets.open(ASSET_PATH).use { readFromStream(it) }
    } catch (_: Throwable) {
        null
    }
}
