package ru.chezok.catchess.core.ai

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import ru.chezok.catchess.core.analytics.GamePhase
import ru.chezok.catchess.core.analytics.MoveClassification
import ru.chezok.catchess.core.analytics.ScoreValue
import ru.chezok.catchess.core.analytics.TacticalMotif
import ru.chezok.catchess.core.analytics.WdlStats
import ru.chezok.catchess.core.chess.Color

@Serializable
enum class CoachTone {
    WARM,
    BALANCED,
    STRICT,
    WITTY
}

@Serializable
enum class CoachVerbosity {
    CONCISE,
    STANDARD,
    DEEP
}

@Serializable
enum class CoachToneMood {
    @SerialName("idle")
    IDLE,

    @SerialName("happy")
    HAPPY,

    @SerialName("thinking")
    THINKING,

    @SerialName("warning")
    WARNING,

    @SerialName("alert")
    ALERT
}

@Serializable
enum class ReplySource {
    LLM,
    OFFLINE_TEMPLATE
}

@Serializable
enum class ValidationSeverity {
    ACCEPTED,
    SOFT_FLAGGED,
    HARD_FALLBACK
}

@Serializable
enum class ProviderType {
    GEMINI,
    OPENAI_COMPATIBLE
}

@Serializable
sealed interface CoachAvatarSpec {
    @Serializable
    @SerialName("PRESET")
    data class Preset(val presetId: String) : CoachAvatarSpec

    @Serializable
    @SerialName("CUSTOM_LOCAL_ASSET")
    data class CustomLocalAsset(val relativeAssetPath: String) : CoachAvatarSpec
}

/**
 * Hard Zero-Jump limits guaranteeing the coach banner never expands and shifts the board.
 */
@Serializable
data class CoachLengthLimits(
    val maxHeadlineChars: Int = MAX_HEADLINE_CHARS,
    val maxExplanationChars: Int = 340,
    val maxTakeawayChars: Int = 110,
    val maxFocusChars: Int = 55
) {
    init {
        require(maxHeadlineChars in 20..MAX_HEADLINE_CHARS) {
            "headline limit must fit Zero-Jump container (20..$MAX_HEADLINE_CHARS)"
        }
        require(maxExplanationChars in 120..480) {
            "explanation limit must fit Zero-Jump container (120..480)"
        }
        require(maxTakeawayChars in 40..110) {
            "takeaway limit must be in 40..110"
        }
        require(maxFocusChars in 20..55) {
            "focus limit must be in 20..55"
        }
    }

    companion object {
        const val MAX_HEADLINE_CHARS = 45
        const val SOFT_TRIM_HEADLINE_MAX = 55
    }
}

@Serializable
data class CoachProfile(
    val id: String,
    val name: String,
    val description: String,
    val systemPrompt: String,
    val avatarSpec: CoachAvatarSpec = CoachAvatarSpec.Preset("cat_default"),
    val tone: CoachTone = CoachTone.WITTY,
    val verbosity: CoachVerbosity = CoachVerbosity.CONCISE,
    val lengthLimits: CoachLengthLimits = CoachLengthLimits(),
    val promptVersion: Int = 1,
    val isBuiltIn: Boolean = false
)

@Serializable
data class CoachProfileExportEnvelope(
    val schemaVersion: Int = 1,
    val exportedAt: String,
    val profile: CoachProfile
)

@Serializable
data class TacticalMotifPayload(
    val type: TacticalMotif,
    val involvedSquares: List<String> = emptyList(),
    val attackerSan: String? = null,
    val targetSan: String? = null,
    val valueCp: Int = 0,
    val isRoyalFork: Boolean = false,
    val mateIn: Int? = null
)

/**
 * Deterministic fact payload derived solely from Stockfish and :core:analytics.
 * All scores/deltas are expressed from [sideToMove] perspective.
 */
@Serializable
data class CoachContext(
    val fen: String,
    val moveNumber: Int,
    val sideToMove: Color,
    val phase: GamePhase,
    val ecoCode: String? = null,
    val openingName: String? = null,
    val playedMoveSan: String,
    val playedMoveUci: String,
    val classification: MoveClassification,
    val scoreBefore: ScoreValue,
    val scoreAfter: ScoreValue,
    val wdlBefore: WdlStats? = null,
    val wdlAfter: WdlStats? = null,
    val winPctBefore: Double,
    val winPctAfter: Double,
    val deltaWinPct: Double,
    val moveAccuracy: Double,
    val bestMoveSan: String? = null,
    val pv1San: List<String> = emptyList(),
    val pv2San: List<String> = emptyList(),
    val threatMoveSan: String? = null,
    val threatLineSan: List<String> = emptyList(),
    val seeValue: Int? = null,
    val isSacrifice: Boolean = false,
    val tacticalMotifs: List<TacticalMotifPayload> = emptyList(),
    val materialDelta: Int = 0,
    val isOnlyMove: Boolean = false,
    val playerColor: Color = sideToMove,
    val gameContextSummary: String = ""
)

@Serializable
data class CoachReply(
    val headline: String,
    val explanation: String,
    val keyTakeaway: String,
    val suggestedFocus: String,
    val toneMood: CoachToneMood,
    val referencedMovesSan: List<String> = emptyList()
)

data class ValidationIssue(
    val code: String,
    val detail: String,
    val critical: Boolean
)

data class CoachValidationResult(
    val severity: ValidationSeverity,
    val sanitizedReply: CoachReply?,
    val issues: List<ValidationIssue>
)

data class LlmEndpointConfig(
    val endpointId: String,
    val providerType: ProviderType,
    val baseUrl: String,
    val model: String,
    val keySlotId: String?,
    val connectTimeoutMs: Long = 5_000L,
    val readTimeoutMs: Long = 12_000L,
    val callTimeoutMs: Long = 15_000L,
    val prefetchReadTimeoutMs: Long = 18_000L,
    val prefetchCallTimeoutMs: Long = 22_000L,
    val temperature: Double = 0.35,
    val topP: Double = 0.85,
    val maxOutputTokens: Int = 450,
    val disableThinkingBudget: Boolean = false,
    val supportsJsonSchema: Boolean = true,
    val requiresApiKey: Boolean = true
)

data class CoachRequestResult(
    val reply: CoachReply,
    val source: ReplySource,
    val validationSeverity: ValidationSeverity,
    val providerModel: String?,
    val fromCache: Boolean,
    val latencyMs: Long,
    val isOfflineCircuitOpen: Boolean,
    val issues: List<ValidationIssue> = emptyList()
)

enum class KeySlotStatus {
    MISSING,
    CONFIGURED,
    COOLDOWN,
    INVALID
}

enum class CircuitState {
    CLOSED,
    OPEN,
    HALF_OPEN
}

enum class CoachHealthState {
    ONLINE_PRIMARY,
    ONLINE_DEGRADED,
    OFFLINE_CIRCUIT_OPEN,
    NO_API_KEY
}

data class PrefetchMoveItem(
    val context: CoachContext,
    val priorityRank: Int = defaultPriorityRank(context.classification)
) {
    companion object {
        fun defaultPriorityRank(classification: MoveClassification): Int = when (classification) {
            MoveClassification.BLUNDER -> 0
            MoveClassification.MISS -> 1
            MoveClassification.MISTAKE -> 2
            MoveClassification.BRILLIANT -> 3
            MoveClassification.GREAT -> 4
            MoveClassification.INACCURACY -> 5
            MoveClassification.BEST -> 6
            MoveClassification.EXCELLENT -> 7
            MoveClassification.GOOD -> 8
            MoveClassification.BOOK -> 9
        }
    }
}
