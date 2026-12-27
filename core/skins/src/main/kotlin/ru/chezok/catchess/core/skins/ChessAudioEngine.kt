package ru.chezok.catchess.core.skins

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.SoundPool
import android.os.Build
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.compose.runtime.Immutable
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

enum class AudioMixPolicy {
    SINGLE_HIGHEST,
    LAYERED_CHECK
}

@Immutable
data class MoveSoundFlags(
    val isOpponentMove: Boolean = false,
    val isCapture: Boolean = false,
    val isCastle: Boolean = false,
    val isPromotion: Boolean = false,
    val isCheck: Boolean = false,
    val isIllegal: Boolean = false,
    val isGameEnd: Boolean = false
)

@Immutable
data class AudioEngineState(
    val activeSoundPackId: String = BuiltInSkins.DEFAULT_SKIN_ID,
    val isPreloading: Boolean = false,
    val loadedCount: Int = 0,
    val totalCount: Int = 0,
    val volume: Float = 0.85f,
    val isMuted: Boolean = false,
    val hapticEnabled: Boolean = true,
    val respectSilentMode: Boolean = true,
    val mixPolicy: AudioMixPolicy = AudioMixPolicy.SINGLE_HIGHEST,
    val isReleased: Boolean = false
)

/**
 * Low-latency chess SFX engine backed by [SoundPool] (`USAGE_GAME`, `CONTENT_TYPE_SONIFICATION`,
 * `maxStreams = 6`).
 *
 * Features generation-guarded async loading, fallback asset deduplication, single-move event
 * arbitration, per-event cooldown throttling, ringer-mode awareness (NORMAL / VIBRATE / SILENT),
 * and safe lifecycle release. Does not request AudioFocus so background music keeps playing.
 */
class ChessAudioEngine(
    private val context: Context,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) {
    private enum class LoadState {
        LOADING,
        READY,
        FAILED
    }

    private val appContext = context.applicationContext
    private val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    private val scope = CoroutineScope(SupervisorJob() + ioDispatcher)

    private val released = AtomicBoolean(false)
    private val generationId = AtomicLong(0L)
    private val sampleGenerations = ConcurrentHashMap<Int, Long>()
    private val loadStates = ConcurrentHashMap<Int, LoadState>()
    private val pendingDeferreds = ConcurrentHashMap<Int, CompletableDeferred<Boolean>>()
    private val activeSoundMap = AtomicReference<Map<SoundEvent, Int>>(emptyMap())
    private val lastPlayedElapsedMs = ConcurrentHashMap<SoundEvent, Long>()

    @Volatile
    private var activeVolumeGain: Float = 1.0f

    @Volatile
    private var cachedRingerMode: Int = audioManager?.ringerMode ?: AudioManager.RINGER_MODE_NORMAL

    private val _state = MutableStateFlow(AudioEngineState())
    val state: StateFlow<AudioEngineState> = _state.asStateFlow()

    private val soundPool: SoundPool = SoundPool.Builder()
        .setMaxStreams(MAX_STREAMS)
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_GAME)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
        )
        .build()
        .also { pool ->
            pool.setOnLoadCompleteListener { sp, sampleId, status ->
                val sampleGen = sampleGenerations[sampleId]
                val currentGen = generationId.get()
                if (sampleGen != null && sampleGen < currentGen) {
                    sampleGenerations.remove(sampleId)
                    loadStates.remove(sampleId)
                    pendingDeferreds.remove(sampleId)?.complete(false)
                    safeUnload(sp, sampleId)
                    return@setOnLoadCompleteListener
                }

                val ready = status == 0
                loadStates[sampleId] = if (ready) LoadState.READY else LoadState.FAILED
                pendingDeferreds.remove(sampleId)?.complete(ready)
            }
        }

    private val ringerModeReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == AudioManager.RINGER_MODE_CHANGED_ACTION) {
                cachedRingerMode = audioManager?.ringerMode ?: AudioManager.RINGER_MODE_NORMAL
            }
        }
    }

    init {
        try {
            ContextCompat.registerReceiver(
                appContext,
                ringerModeReceiver,
                IntentFilter(AudioManager.RINGER_MODE_CHANGED_ACTION),
                ContextCompat.RECEIVER_NOT_EXPORTED
            )
        } catch (_: Exception) {
            // If receiver registration fails in restricted environments, fallback reads AudioManager directly.
        }
    }

    /**
     * Preloads a [SoundPack] with fallback deduplication and generation guarding.
     * Swaps [activeSoundMap] atomically once ready (or after timeout with ready subset),
     * then unloads previous generation samples after a short tail delay.
     */
    suspend fun preload(soundPack: SoundPack, revision: Long = 0L) {
        if (released.get()) return
        val myGeneration = generationId.incrementAndGet()
        val uniqueRefs = LinkedHashMap<AssetRef, Int>()
        val eventToSampleId = HashMap<SoundEvent, Int>()
        val deferreds = ArrayList<CompletableDeferred<Boolean>>()

        _state.update {
            it.copy(
                activeSoundPackId = soundPack.id,
                isPreloading = true,
                loadedCount = 0,
                totalCount = 0
            )
        }

        // Load each physical asset only once even when multiple events share a fallback.
        for ((event, soundRef) in soundPack.sounds) {
            if (myGeneration != generationId.get() || released.get()) break

            val existingSampleId = uniqueRefs[soundRef.ref]
            if (existingSampleId != null) {
                eventToSampleId[event] = existingSampleId
                continue
            }

            val sampleId = loadAssetRef(soundRef.ref)
            if (sampleId <= 0) {
                continue
            }

            uniqueRefs[soundRef.ref] = sampleId
            eventToSampleId[event] = sampleId
            sampleGenerations[sampleId] = myGeneration
            loadStates[sampleId] = LoadState.LOADING

            val deferred = CompletableDeferred<Boolean>()
            pendingDeferreds[sampleId] = deferred
            deferreds.add(deferred)
        }

        _state.update { it.copy(totalCount = uniqueRefs.size) }

        if (myGeneration != generationId.get() || released.get()) {
            uniqueRefs.values.forEach { id ->
                sampleGenerations.remove(id)
                loadStates.remove(id)
                pendingDeferreds.remove(id)?.complete(false)
                safeUnload(soundPool, id)
            }
            return
        }

        withTimeoutOrNull(PRELOAD_TIMEOUT_MS) {
            deferreds.awaitAll()
        }

        if (myGeneration != generationId.get() || released.get()) {
            uniqueRefs.values.forEach { id ->
                sampleGenerations.remove(id)
                loadStates.remove(id)
                pendingDeferreds.remove(id)?.complete(false)
                safeUnload(soundPool, id)
            }
            return
        }

        val readyMap = eventToSampleId.filterValues { loadStates[it] == LoadState.READY }
        val readyUniqueCount = uniqueRefs.values.count { loadStates[it] == LoadState.READY }
        val previousIds = activeSoundMap.getAndSet(readyMap).values.toSet()
        activeVolumeGain = soundPack.volumeGain.coerceIn(0.25f, 2.0f)

        _state.update {
            it.copy(
                activeSoundPackId = soundPack.id,
                isPreloading = false,
                loadedCount = readyUniqueCount,
                totalCount = uniqueRefs.size
            )
        }

        val currentIds = readyMap.values.toSet()
        val staleIds = previousIds - currentIds
        if (staleIds.isNotEmpty()) {
            scope.launch {
                delay(UNLOAD_TAIL_DELAY_MS)
                staleIds.forEach { id ->
                    sampleGenerations.remove(id)
                    loadStates.remove(id)
                    safeUnload(soundPool, id)
                }
            }
        }
    }

    /**
     * Deterministic single-move sound arbitration following spec priority order:
     * GAME_END (100) > ILLEGAL (90) > MOVE_CHECK (80) > PROMOTE (70) >
     * CASTLE (60) > CAPTURE (50) > MOVE_OPPONENT / MOVE_SELF (40).
     */
    fun resolveMoveEvent(flags: MoveSoundFlags): SoundEvent {
        return when {
            flags.isGameEnd -> SoundEvent.GAME_END
            flags.isIllegal -> SoundEvent.ILLEGAL
            flags.isCheck -> SoundEvent.MOVE_CHECK
            flags.isPromotion -> SoundEvent.PROMOTE
            flags.isCastle -> SoundEvent.CASTLE
            flags.isCapture -> SoundEvent.CAPTURE
            flags.isOpponentMove -> SoundEvent.MOVE_OPPONENT
            else -> SoundEvent.MOVE_SELF
        }
    }

    fun playMove(flags: MoveSoundFlags, hapticAnchor: View? = null) {
        if (released.get()) return
        val current = _state.value
        if (current.mixPolicy == AudioMixPolicy.LAYERED_CHECK && flags.isCapture && flags.isCheck) {
            playEventInternal(SoundEvent.CAPTURE, volumeScaleOverride = 0.7f, hapticAnchor = null)
            scope.launch {
                delay(LAYERED_CHECK_DELAY_MS)
                playEventInternal(SoundEvent.MOVE_CHECK, volumeScaleOverride = 1.0f, hapticAnchor = hapticAnchor)
            }
            return
        }
        playEvent(resolveMoveEvent(flags), hapticAnchor)
    }

    fun playEvent(event: SoundEvent, hapticAnchor: View? = null) {
        playEventInternal(event, volumeScaleOverride = null, hapticAnchor = hapticAnchor)
    }

    fun setVolume(volume: Float) {
        _state.update { it.copy(volume = volume.coerceIn(0f, 1f)) }
    }

    fun setMuted(muted: Boolean) {
        _state.update { it.copy(isMuted = muted) }
    }

    fun setHapticsEnabled(enabled: Boolean) {
        _state.update { it.copy(hapticEnabled = enabled) }
    }

    fun setRespectSilentMode(respect: Boolean) {
        _state.update { it.copy(respectSilentMode = respect) }
    }

    fun setMixPolicy(policy: AudioMixPolicy) {
        _state.update { it.copy(mixPolicy = policy) }
    }

    fun release() {
        if (!released.compareAndSet(false, true)) return
        generationId.incrementAndGet()
        scope.cancel()
        try {
            appContext.unregisterReceiver(ringerModeReceiver)
        } catch (_: Exception) {
            // Receiver may already be unregistered.
        }
        activeSoundMap.set(emptyMap())
        sampleGenerations.clear()
        loadStates.clear()
        pendingDeferreds.values.forEach { it.complete(false) }
        pendingDeferreds.clear()
        lastPlayedElapsedMs.clear()
        try {
            soundPool.release()
        } catch (_: Exception) {
            // Ignore release errors.
        }
        _state.update { it.copy(isReleased = true, isPreloading = false) }
    }

    private fun playEventInternal(
        event: SoundEvent,
        volumeScaleOverride: Float?,
        hapticAnchor: View?
    ) {
        if (released.get()) return

        val now = SystemClock.elapsedRealtime()
        val prev = lastPlayedElapsedMs[event] ?: 0L
        if (now - prev < event.cooldownMs) {
            return
        }
        lastPlayedElapsedMs[event] = now

        val cfg = _state.value
        val ringerMode = if (cfg.respectSilentMode) {
            cachedRingerMode
        } else {
            AudioManager.RINGER_MODE_NORMAL
        }

        val allowSound = !cfg.isMuted && ringerMode == AudioManager.RINGER_MODE_NORMAL
        val allowHaptic = cfg.hapticEnabled && ringerMode != AudioManager.RINGER_MODE_SILENT

        if (allowHaptic) {
            triggerHaptic(event, hapticAnchor)
        }

        if (!allowSound) return

        val sampleId = activeSoundMap.get()[event] ?: return
        if (loadStates[sampleId] != LoadState.READY) return

        val scale = volumeScaleOverride ?: event.defaultVolumeScale
        val finalVolume = (cfg.volume * activeVolumeGain * scale).coerceIn(0f, 1f)
        if (finalVolume <= 0f) return

        try {
            soundPool.play(sampleId, finalVolume, finalVolume, event.priority, 0, 1.0f)
        } catch (_: Exception) {
            // Never crash UI on transient audio HAL errors.
        }
    }

    private fun loadAssetRef(ref: AssetRef): Int {
        return try {
            when (ref) {
                is AssetRef.BundledAsset -> {
                    appContext.assets.openFd(ref.assetPath).use { afd ->
                        soundPool.load(afd, 1)
                    }
                }
                is AssetRef.LocalFile -> {
                    soundPool.load(ref.absolutePath, 1)
                }
            }
        } catch (_: Exception) {
            0
        }
    }

    private fun safeUnload(pool: SoundPool, sampleId: Int) {
        try {
            pool.unload(sampleId)
        } catch (_: Exception) {
            // Ignore unload errors on shutdown.
        }
    }

    private fun triggerHaptic(event: SoundEvent, anchor: View?) {
        if (anchor != null) {
            val constant = when (event) {
                SoundEvent.MOVE_SELF, SoundEvent.MOVE_OPPONENT, SoundEvent.PREMOVE ->
                    HapticFeedbackConstants.CLOCK_TICK
                SoundEvent.CAPTURE, SoundEvent.CASTLE, SoundEvent.PROMOTE ->
                    HapticFeedbackConstants.VIRTUAL_KEY
                SoundEvent.MOVE_CHECK, SoundEvent.GAME_END, SoundEvent.ILLEGAL ->
                    HapticFeedbackConstants.LONG_PRESS
                SoundEvent.GAME_START, SoundEvent.TENSECONDS ->
                    HapticFeedbackConstants.CLOCK_TICK
            }
            if (anchor.performHapticFeedback(constant)) {
                return
            }
        }

        val vibrator = resolveVibrator() ?: return
        if (!vibrator.hasVibrator()) return
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val effectId = when (event) {
                    SoundEvent.MOVE_SELF, SoundEvent.MOVE_OPPONENT, SoundEvent.PREMOVE, SoundEvent.TENSECONDS ->
                        VibrationEffect.EFFECT_TICK
                    SoundEvent.CAPTURE, SoundEvent.CASTLE, SoundEvent.PROMOTE, SoundEvent.GAME_START ->
                        VibrationEffect.EFFECT_CLICK
                    SoundEvent.MOVE_CHECK, SoundEvent.GAME_END, SoundEvent.ILLEGAL ->
                        VibrationEffect.EFFECT_HEAVY_CLICK
                }
                vibrator.vibrate(VibrationEffect.createPredefined(effectId))
            } else {
                val durationMs = when (event) {
                    SoundEvent.MOVE_SELF, SoundEvent.MOVE_OPPONENT, SoundEvent.PREMOVE -> 12L
                    SoundEvent.CAPTURE, SoundEvent.CASTLE, SoundEvent.PROMOTE -> 20L
                    SoundEvent.MOVE_CHECK, SoundEvent.GAME_END, SoundEvent.ILLEGAL -> 35L
                    SoundEvent.GAME_START, SoundEvent.TENSECONDS -> 15L
                }
                vibrator.vibrate(
                    VibrationEffect.createOneShot(durationMs, VibrationEffect.DEFAULT_AMPLITUDE)
                )
            }
        } catch (_: Exception) {
            // Ignore vibration failures on devices without haptic actuators.
        }
    }

    @Suppress("DEPRECATION")
    private fun resolveVibrator(): Vibrator? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val manager = appContext.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
            manager?.defaultVibrator
        } else {
            appContext.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
        }
    }

    companion object {
        private const val MAX_STREAMS = 6
        private const val PRELOAD_TIMEOUT_MS = 2_000L
        private const val UNLOAD_TAIL_DELAY_MS = 600L
        private const val LAYERED_CHECK_DELAY_MS = 45L
    }
}
