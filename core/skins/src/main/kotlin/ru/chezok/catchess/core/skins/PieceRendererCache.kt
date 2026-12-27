package ru.chezok.catchess.core.skins

import android.app.ActivityManager
import android.content.ComponentCallbacks2
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.RectF
import android.util.Log
import android.util.LruCache
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.caverock.androidsvg.SVG
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.FileInputStream
import java.io.InputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

@Immutable
data class PieceCacheKey(
    val skinId: String,
    val skinRevision: Long,
    val pieceCode: PieceCode,
    val pixelSizeBucket: Int,
    val densityDpi: Int
)

@Immutable
data class PieceCacheStats(
    val hitCount: Long,
    val missCount: Long,
    val evictionCount: Long,
    val currentBytes: Long,
    val maxBytes: Long,
    val entryCount: Int
)

/**
 * Byte-budgeted LRU cache rendering chess pieces (SVG via AndroidSVG, PNG/WebP via BitmapFactory)
 * strictly off the UI thread into quantized [ImageBitmap] buckets.
 *
 * UI DrawScope must only invoke [getPiece] or [getOrNull], which are O(1) lookups with zero parsing.
 * Evicted bitmaps are never manually recycled so active Compose DisplayLists remain safe.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class PieceRendererCache(
    private val context: Context,
    private val renderDispatcher: CoroutineDispatcher = Dispatchers.Default.limitedParallelism(2),
    maxCacheBytes: Int = computeDefaultBudgetBytes(context)
) {
    private val initialMaxBytes: Int = maxCacheBytes.coerceAtLeast(MIN_CACHE_BYTES)
    private val hitCount = AtomicLong(0L)
    private val missCount = AtomicLong(0L)
    private val evictionCount = AtomicLong(0L)
    private val scope = CoroutineScope(SupervisorJob() + renderDispatcher)

    private val lruCache = object : LruCache<PieceCacheKey, ImageBitmap>(initialMaxBytes) {
        override fun sizeOf(key: PieceCacheKey, value: ImageBitmap): Int {
            return (value.width * value.height * BYTES_PER_PIXEL).coerceAtLeast(1)
        }

        override fun entryRemoved(
            evicted: Boolean,
            key: PieceCacheKey,
            oldValue: ImageBitmap,
            newValue: ImageBitmap?
        ) {
            if (evicted) {
                evictionCount.incrementAndGet()
            }
            // Do not call bitmap.recycle(): Compose DisplayLists may still hold a reference.
        }
    }

    private val inFlight = ConcurrentHashMap<PieceCacheKey, Deferred<ImageBitmap>>()

    @Volatile
    private var boundPieceSet: PieceSetSpec = BuiltInSkins.defaultPieceSet

    @Volatile
    private var boundSkinId: String = BuiltInSkins.DEFAULT_SKIN_ID

    @Volatile
    private var boundSkinRevision: Long = BuiltInSkins.DEFAULT_REVISION

    @Volatile
    private var boundDensityDpi: Int = context.resources.displayMetrics.densityDpi

    @Volatile
    private var lastBucketPx: Int = 128

    private val _cacheVersion = MutableStateFlow(0)
    /**
     * Increments whenever new piece bitmaps are rendered into the cache.
     * Compose boards observe this to redraw automatically after lazy/async rendering.
     */
    val cacheVersion: StateFlow<Int> = _cacheVersion.asStateFlow()

    fun bindActiveSkin(pieceSet: PieceSetSpec, skinRevision: Long) {
        boundPieceSet = pieceSet
        boundSkinId = pieceSet.id
        boundSkinRevision = skinRevision
    }

    fun isSkinPreloaded(pieceSet: PieceSetSpec, skinRevision: Long, rawSquarePx: Int): Boolean {
        val bucket = toPixelSizeBucket(rawSquarePx)
        val dpi = boundDensityDpi
        return PieceCode.ALL.all { code ->
            lruCache.get(PieceCacheKey(pieceSet.id, skinRevision, code, bucket, dpi)) != null
        }
    }

    fun toPixelSizeBucket(rawSquarePx: Int): Int {
        val clamped = rawSquarePx.coerceIn(MIN_CLAMPED_PX, MAX_BUCKET_PX)
        return SIZE_BUCKETS.firstOrNull { it >= clamped } ?: MAX_BUCKET_PX
    }

    /**
     * O(1) synchronous lookup for the currently bound active skin.
     * On a cache miss, schedules deduplicated off-thread rendering so the piece appears
     * automatically as soon as [cacheVersion] updates.
     * Safe to invoke inside Compose DrawScope.
     */
    fun getPiece(pieceCode: PieceCode, sizePx: Int): ImageBitmap? {
        val bucket = toPixelSizeBucket(sizePx)
        lastBucketPx = bucket
        val key = PieceCacheKey(
            skinId = boundSkinId,
            skinRevision = boundSkinRevision,
            pieceCode = pieceCode,
            pixelSizeBucket = bucket,
            densityDpi = boundDensityDpi
        )
        val cached = getOrNull(key)
        if (cached == null && !inFlight.containsKey(key)) {
            val pieceSet = boundPieceSet
            val revision = boundSkinRevision
            val dpi = boundDensityDpi
            scope.launch {
                runCatching {
                    getOrRender(pieceSet, revision, pieceCode, bucket, dpi)
                }.onFailure { err ->
                    Log.e(TAG, "Failed to render piece $pieceCode for skin '${pieceSet.id}'", err)
                }
            }
        }
        return cached
    }

    /**
     * O(1) synchronous cache lookup with zero I/O or SVG parsing.
     */
    fun getOrNull(key: PieceCacheKey): ImageBitmap? {
        val cached = lruCache.get(key)
        if (cached != null) {
            hitCount.incrementAndGet()
        } else {
            missCount.incrementAndGet()
        }
        return cached
    }

    suspend fun getOrRender(
        pieceSet: PieceSetSpec,
        skinRevision: Long,
        pieceCode: PieceCode,
        rawSquarePx: Int,
        densityDpi: Int = boundDensityDpi
    ): ImageBitmap {
        val bucket = toPixelSizeBucket(rawSquarePx)
        val key = PieceCacheKey(
            skinId = pieceSet.id,
            skinRevision = skinRevision,
            pieceCode = pieceCode,
            pixelSizeBucket = bucket,
            densityDpi = densityDpi
        )
        lruCache.get(key)?.let {
            hitCount.incrementAndGet()
            return it
        }
        missCount.incrementAndGet()

        val existing = inFlight[key]
        if (existing != null) {
            return existing.await()
        }

        val asset = pieceSet.pieces[pieceCode]
            ?: error("Piece $pieceCode missing from piece set '${pieceSet.id}'")

        val deferred = scope.async {
            try {
                val bitmap = renderPieceBitmap(asset, bucket, pieceSet.safeMarginRatio)
                bitmap.prepareToDraw()
                val imageBitmap = bitmap.asImageBitmap()
                lruCache.put(key, imageBitmap)
                _cacheVersion.update { it + 1 }
                imageBitmap
            } finally {
                inFlight.remove(key)
            }
        }

        val raced = inFlight.putIfAbsent(key, deferred)
        if (raced != null) {
            deferred.cancel()
            return raced.await()
        }
        return deferred.await()
    }

    suspend fun preloadSkin(
        skin: ActiveSkin,
        sizePx: Int,
        densityDpi: Int = context.resources.displayMetrics.densityDpi
    ): Map<PieceCode, ImageBitmap> {
        boundDensityDpi = densityDpi
        lastBucketPx = toPixelSizeBucket(sizePx)
        val result = preloadSkin(
            pieceSet = skin.pieceSet,
            skinRevision = skin.pieceSetRevision,
            rawSquarePx = sizePx,
            densityDpi = densityDpi
        )
        bindActiveSkin(skin.pieceSet, skin.pieceSetRevision)
        return result
    }

    suspend fun preloadSkin(
        pieceSet: PieceSetSpec,
        skinRevision: Long,
        rawSquarePx: Int,
        densityDpi: Int = boundDensityDpi
    ): Map<PieceCode, ImageBitmap> = coroutineScope {
        val entries = PieceCode.ALL.map { code ->
            async(renderDispatcher) {
                code to getOrRender(
                    pieceSet = pieceSet,
                    skinRevision = skinRevision,
                    pieceCode = code,
                    rawSquarePx = rawSquarePx,
                    densityDpi = densityDpi
                )
            }
        }.awaitAll()
        entries.toMap()
    }

    fun evictSkin(skinId: String) {
        val snapshot = lruCache.snapshot()
        for (key in snapshot.keys) {
            if (key.skinId == skinId) {
                lruCache.remove(key)
            }
        }
    }

    @Suppress("DEPRECATION")
    fun onTrimMemory(level: Int) {
        when {
            level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND ||
                level >= ComponentCallbacks2.TRIM_MEMORY_COMPLETE -> {
                lruCache.evictAll()
            }
            level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL -> {
                evictAllExcept(boundSkinId, boundSkinRevision, lastBucketPx)
            }
            level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW -> {
                lruCache.trimToSize((initialMaxBytes * 0.40f).roundToInt().coerceAtLeast(MIN_CACHE_BYTES))
            }
            level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_MODERATE -> {
                lruCache.trimToSize((initialMaxBytes * 0.75f).roundToInt().coerceAtLeast(MIN_CACHE_BYTES))
            }
            level >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN -> {
                evictAllExcept(boundSkinId, boundSkinRevision, lastBucketPx)
            }
        }
    }

    fun stats(): PieceCacheStats = PieceCacheStats(
        hitCount = hitCount.get(),
        missCount = missCount.get(),
        evictionCount = evictionCount.get(),
        currentBytes = lruCache.size().toLong(),
        maxBytes = lruCache.maxSize().toLong(),
        entryCount = lruCache.snapshot().size
    )

    fun release() {
        scope.cancel()
        inFlight.clear()
        lruCache.evictAll()
    }

    private fun evictAllExcept(skinId: String, skinRevision: Long, keepBucket: Int) {
        val snapshot = lruCache.snapshot()
        for (key in snapshot.keys) {
            if (key.skinId != skinId || key.skinRevision != skinRevision || key.pixelSizeBucket != keepBucket) {
                lruCache.remove(key)
            }
        }
    }

    private fun renderPieceBitmap(
        asset: PieceAssetRef,
        sizePx: Int,
        safeMarginRatio: Float
    ): Bitmap {
        return when (asset.format) {
            PieceFormat.SVG -> renderSvg(asset.ref, sizePx, safeMarginRatio)
            PieceFormat.PNG, PieceFormat.WEBP -> decodeRaster(asset.ref, sizePx, safeMarginRatio)
            PieceFormat.MIXED -> error("Piece asset cannot have MIXED format")
        }
    }

    private fun renderSvg(ref: AssetRef, sizePx: Int, safeMarginRatio: Float): Bitmap {
        val svg = openAssetStream(ref).use { stream ->
            SVG.getFromInputStream(stream)
        }
        val bitmap = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)

        val margin = (sizePx * safeMarginRatio.coerceIn(0f, 0.2f))
        val targetWidth = (sizePx - margin * 2f).coerceAtLeast(1f)
        val targetHeight = (sizePx - margin * 2f).coerceAtLeast(1f)

        val viewBox = svg.documentViewBox
        val srcW = when {
            viewBox != null && viewBox.width() > 0f -> viewBox.width()
            svg.documentWidth > 0f -> svg.documentWidth
            else -> sizePx.toFloat()
        }
        val srcH = when {
            viewBox != null && viewBox.height() > 0f -> viewBox.height()
            svg.documentHeight > 0f -> svg.documentHeight
            else -> sizePx.toFloat()
        }

        val scale = min(targetWidth / srcW, targetHeight / srcH)
        val drawW = srcW * scale
        val drawH = srcH * scale
        val left = (sizePx - drawW) / 2f
        val top = (sizePx - drawH) / 2f

        svg.setDocumentWidth(drawW)
        svg.setDocumentHeight(drawH)
        svg.renderToCanvas(canvas, RectF(left, top, left + drawW, top + drawH))
        return bitmap
    }

    private fun decodeRaster(ref: AssetRef, sizePx: Int, safeMarginRatio: Float): Bitmap {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        openAssetStream(ref).use { stream ->
            BitmapFactory.decodeStream(stream, null, bounds)
        }
        val srcW = max(1, bounds.outWidth)
        val srcH = max(1, bounds.outHeight)

        val decodeOptions = BitmapFactory.Options().apply {
            inPreferredConfig = Bitmap.Config.ARGB_8888
            inSampleSize = AssetValidator.calculateInSampleSize(srcW, srcH, sizePx, sizePx)
        }
        val decoded = openAssetStream(ref).use { stream ->
            BitmapFactory.decodeStream(stream, null, decodeOptions)
        } ?: error("Failed to decode raster piece asset: $ref")

        val margin = (sizePx * safeMarginRatio.coerceIn(0f, 0.2f))
        val targetW = (sizePx - margin * 2f).coerceAtLeast(1f)
        val targetH = (sizePx - margin * 2f).coerceAtLeast(1f)
        val scale = min(targetW / decoded.width.toFloat(), targetH / decoded.height.toFloat())
        val drawW = (decoded.width * scale).roundToInt().coerceAtLeast(1)
        val drawH = (decoded.height * scale).roundToInt().coerceAtLeast(1)

        if (margin == 0f && decoded.width == sizePx && decoded.height == sizePx) {
            return decoded
        }

        val scaled = if (decoded.width != drawW || decoded.height != drawH) {
            Bitmap.createScaledBitmap(decoded, drawW, drawH, true)
        } else {
            decoded
        }
        if (scaled === decoded && drawW == sizePx && drawH == sizePx) {
            return decoded
        }

        val output = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(output)
        val left = (sizePx - drawW) / 2f
        val top = (sizePx - drawH) / 2f
        canvas.drawBitmap(scaled, left, top, null)
        if (scaled !== decoded) {
            scaled.recycle()
        }
        decoded.recycle()
        return output
    }

    private fun openAssetStream(ref: AssetRef): InputStream = when (ref) {
        is AssetRef.BundledAsset -> context.assets.open(ref.assetPath)
        is AssetRef.LocalFile -> FileInputStream(ref.absolutePath)
    }

    companion object {
        private const val TAG = "PieceRendererCache"
        private val SIZE_BUCKETS = intArrayOf(64, 96, 128, 160, 192, 256, 320, 384, 512)
        private const val MIN_CLAMPED_PX = 32
        private const val MAX_BUCKET_PX = 512
        private const val BYTES_PER_PIXEL = 4
        private const val MIN_CACHE_BYTES = 4 * 1024 * 1024

        fun computeDefaultBudgetBytes(context: Context): Int {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            val memClassMb = am?.memoryClass ?: 192
            val budgetMb = when {
                memClassMb <= 128 -> 12
                memClassMb <= 256 -> 24
                else -> 36
            }
            return budgetMb * 1024 * 1024
        }
    }
}
