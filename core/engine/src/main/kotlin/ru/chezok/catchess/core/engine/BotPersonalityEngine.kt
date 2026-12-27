package ru.chezok.catchess.core.engine

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * Three-tier hybrid strength calibration covering 400..3500+ Elo.
 */
enum class BotTier {
    /** 400..1319 Elo: external softmax in Win% space + calibrated blunder injection. */
    EXTERNAL_SOFTMAX,
    /** 1320..3190 Elo: native Stockfish UCI_LimitStrength + UCI_Elo (+ optional style layer). */
    NATIVE_UCI_ELO,
    /** 3200+ Elo: unrestricted full strength (Skill Level 20, MultiPV 1). */
    MAX_STRENGTH,
}

data class BotStyle(
    val aggression: Float = 0.0f,
    val tradeAffinity: Float = 0.0f,
    val tacticalSharpness: Float = 0.0f,
    val kingSafetyBias: Float = 0.0f,
    val bookDepthPly: Int = 8,
    val bookTemperature: Double = 1.2,
    val styleActiveMaxPly: Int = 30,
) {
    val isNeutral: Boolean
        get() = abs(aggression) < 0.05f &&
            abs(tradeAffinity) < 0.05f &&
            abs(tacticalSharpness) < 0.05f &&
            abs(kingSafetyBias) < 0.05f
}

data class BotProfile(
    val id: String,
    val displayNameRu: String,
    val displayNameEn: String,
    val targetElo: Int,
    val style: BotStyle = BotStyle(),
    val baseThinkMsUnlimited: Long = 1400L,
    val timeJitterSigma: Double = 0.28,
    val useOpeningBook: Boolean = true,
    val bookId: String? = null,
) {
    val tier: BotTier
        get() = when {
            targetElo < NATIVE_MIN_ELO -> BotTier.EXTERNAL_SOFTMAX
            targetElo <= NATIVE_MAX_ELO -> BotTier.NATIVE_UCI_ELO
            else -> BotTier.MAX_STRENGTH
        }

    companion object {
        const val MIN_ELO = 400
        const val NATIVE_MIN_ELO = 1320
        const val NATIVE_MAX_ELO = 3190
        const val MAX_STRENGTH_ELO = 3200
    }
}

data class MoveStyleFeatures(
    val advancesForward: Float = 0f,
    val isCapture: Boolean = false,
    val isCheck: Boolean = false,
    val isTradeCandidate: Boolean = false,
    val isCastling: Boolean = false,
    val isImmediateBacktrack: Boolean = false,
    val hangsQueenWithoutComp: Boolean = false,
    val allowsMateInOne: Boolean = false,
    val deliversMateInOne: Boolean = false,
    val seeGainCp: Int = 0,
)

data class BotCandidateMove(
    val multiPvIndex: Int,
    val uci: String,
    val cpScore: Int?,
    val mateIn: Int?,
    val isTablebaseWin: Boolean = false,
    val isTablebaseLoss: Boolean = false,
    val styleFeatures: MoveStyleFeatures = MoveStyleFeatures(),
)

data class BotEngineCommand(
    val uciLimitStrength: Boolean,
    val uciElo: Int?,
    val skillLevel: Int,
    val multiPv: Int,
    val depthCap: Int?,
    val nodesCap: Long?,
) {
    fun toUciOptions(): Map<String, String> = linkedMapOf<String, String>().apply {
        put("UCI_LimitStrength", uciLimitStrength.toString())
        if (uciLimitStrength && uciElo != null) {
            put("UCI_Elo", uciElo.toString())
        } else {
            put("Skill Level", skillLevel.toString())
        }
        put("MultiPV", multiPv.toString())
    }

    fun toGoParams(
        remainingClockMs: Long? = null,
        opponentClockMs: Long? = null,
        incrementMs: Long = 0L,
        whiteToMove: Boolean = true,
        fallbackMoveTimeMs: Long = 1000L,
    ): GoParams = when {
        depthCap != null || nodesCap != null -> GoParams(
            depth = depthCap,
            nodes = nodesCap,
        )
        remainingClockMs != null -> {
            val opp = opponentClockMs ?: remainingClockMs
            GoParams(
                wtimeMs = if (whiteToMove) remainingClockMs else opp,
                btimeMs = if (whiteToMove) opp else remainingClockMs,
                wincMs = incrementMs,
                bincMs = incrementMs,
            )
        }
        else -> GoParams(moveTimeMs = fallbackMoveTimeMs.coerceAtLeast(50L))
    }
}

data class ThinkTimeContext(
    val ply: Int,
    val pieceCount: Int,
    val legalMoveCount: Int,
    val isBookMove: Boolean,
    val isInCheck: Boolean,
    val selectedIsCapture: Boolean,
    val topGapWinPercent: Double,
    val evalSwingWinPercent: Double,
    val remainingClockMs: Long?,
    val incrementMs: Long = 0L,
)

data class BotMoveDecision(
    val uci: String,
    val fromBook: Boolean,
    val selectedMultiPvIndex: Int,
    val winPercentLoss: Double,
    val targetThinkTimeMs: Long,
    val usedAntiBlunderFilter: Boolean,
)

interface BotPersonalityEngine {
    fun buildSearchCommand(
        profile: BotProfile,
        ply: Int,
        isTacticalTension: Boolean,
    ): BotEngineCommand

    fun selectMove(
        profile: BotProfile,
        candidates: List<BotCandidateMove>,
        complexityFactor: Double = 1.0,
        random: Random = Random.Default,
    ): BotMoveDecision

    fun computeThinkTimeMs(
        profile: BotProfile,
        context: ThinkTimeContext,
        random: Random = Random.Default,
    ): Long
}

/**
 * Default implementation of [BotPersonalityEngine] using Win%-space softmax,
 * anti-artificial-blunder filtering, and log-normal human think-time simulation.
 */
class DefaultBotPersonalityEngine : BotPersonalityEngine {

    override fun buildSearchCommand(
        profile: BotProfile,
        ply: Int,
        isTacticalTension: Boolean,
    ): BotEngineCommand {
        val elo = profile.targetElo.coerceAtLeast(BotProfile.MIN_ELO)
        return when (profile.tier) {
            BotTier.EXTERNAL_SOFTMAX -> {
                val multiPv = when {
                    elo <= 650 -> 8
                    elo <= 950 -> 6
                    else -> 5
                }
                val depthCap = (2.0 + (elo - 400) / 140.0).roundToInt().coerceIn(2, 9)
                val baseNodes = 150.0 * exp(0.0042 * (elo - 400))
                val scaledNodes = (baseNodes * (multiPv / 2.0)).roundToLong().coerceAtLeast(150L)
                BotEngineCommand(
                    uciLimitStrength = false,
                    uciElo = null,
                    skillLevel = 20,
                    multiPv = multiPv,
                    depthCap = depthCap,
                    nodesCap = scaledNodes,
                )
            }
            BotTier.NATIVE_UCI_ELO -> {
                val useStyleLayer = !profile.style.isNeutral &&
                    ply <= profile.style.styleActiveMaxPly &&
                    !isTacticalTension &&
                    elo <= 2700
                BotEngineCommand(
                    uciLimitStrength = true,
                    uciElo = elo.coerceIn(BotProfile.NATIVE_MIN_ELO, BotProfile.NATIVE_MAX_ELO),
                    skillLevel = 20,
                    multiPv = if (useStyleLayer) 3 else 1,
                    depthCap = null,
                    nodesCap = null,
                )
            }
            BotTier.MAX_STRENGTH -> BotEngineCommand(
                uciLimitStrength = false,
                uciElo = null,
                skillLevel = 20,
                multiPv = 1,
                depthCap = null,
                nodesCap = null,
            )
        }
    }

    override fun selectMove(
        profile: BotProfile,
        candidates: List<BotCandidateMove>,
        complexityFactor: Double,
        random: Random,
    ): BotMoveDecision {
        require(candidates.isNotEmpty()) { "candidates must not be empty" }
        val sorted = candidates.sortedBy { it.multiPvIndex }
        val top = sorted.first()
        val elo = profile.targetElo.coerceAtLeast(BotProfile.MIN_ELO)

        if (sorted.size == 1 || profile.tier == BotTier.MAX_STRENGTH) {
            return BotMoveDecision(
                uci = top.uci,
                fromBook = false,
                selectedMultiPvIndex = top.multiPvIndex,
                winPercentLoss = 0.0,
                targetThinkTimeMs = 0L,
                usedAntiBlunderFilter = false,
            )
        }

        val winPcts = DoubleArray(sorted.size) { i -> scoreToWinPercent(sorted[i]) }
        val bestWin = winPcts[0]

        if (profile.tier == BotTier.NATIVE_UCI_ELO) {
            // Optional gentle style layer for quiet positions when MultiPV > 1.
            if (profile.style.isNeutral || elo > 2700) {
                return BotMoveDecision(top.uci, false, top.multiPvIndex, 0.0, 0L, false)
            }
            val topGap = abs(winPcts[0] - winPcts[1])
            val hasMate = sorted.any { it.mateIn != null }
            if (topGap > 6.0 || hasMate) {
                return BotMoveDecision(top.uci, false, top.multiPvIndex, 0.0, 0L, false)
            }
            val maxShift = styleMaxWinLossForNative(elo)
            var bestIdx = 0
            var bestEffective = winPcts[0] + computeStyleBonus(sorted[0], profile.style, maxShift)
            for (i in 1 until sorted.size) {
                if (bestWin - winPcts[i] <= maxShift) {
                    val eff = winPcts[i] + computeStyleBonus(sorted[i], profile.style, maxShift)
                    if (eff > bestEffective) {
                        bestEffective = eff
                        bestIdx = i
                    }
                }
            }
            val picked = sorted[bestIdx]
            return BotMoveDecision(
                uci = picked.uci,
                fromBook = false,
                selectedMultiPvIndex = picked.multiPvIndex,
                winPercentLoss = (bestWin - winPcts[bestIdx]).coerceAtLeast(0.0),
                targetThinkTimeMs = 0L,
                usedAntiBlunderFilter = false,
            )
        }

        // Tier A: EXTERNAL_SOFTMAX (400..1319 Elo)
        var usedAntiBlunder = false

        // 1. Own mate-in-1 detection.
        val mateInOneIdx = sorted.indexOfFirst { it.styleFeatures.deliversMateInOne || it.mateIn == 1 }
        if (mateInOneIdx >= 0) {
            val takeProb = when {
                elo >= 800 -> 1.0
                else -> 0.85 + 0.10 * ((elo - 400) / 400.0)
            }
            if (random.nextDouble() < takeProb) {
                val chosen = sorted[mateInOneIdx]
                return BotMoveDecision(
                    uci = chosen.uci,
                    fromBook = false,
                    selectedMultiPvIndex = chosen.multiPvIndex,
                    winPercentLoss = (bestWin - winPcts[mateInOneIdx]).coerceAtLeast(0.0),
                    targetThinkTimeMs = 0L,
                    usedAntiBlunderFilter = true,
                )
            }
        }

        // 2. Hanging queen capture detection (SEE >= +700).
        val hangingQueenIdx = sorted.indexOfFirst {
            it.styleFeatures.hangsQueenWithoutComp || (it.styleFeatures.isCapture && it.styleFeatures.seeGainCp >= 700)
        }
        if (hangingQueenIdx >= 0) {
            val captureProb = when {
                elo < 600 -> 0.75
                elo < 800 -> 0.92
                else -> 0.99
            }
            if (random.nextDouble() < captureProb) {
                val chosen = sorted[hangingQueenIdx]
                return BotMoveDecision(
                    uci = chosen.uci,
                    fromBook = false,
                    selectedMultiPvIndex = chosen.multiPvIndex,
                    winPercentLoss = (bestWin - winPcts[hangingQueenIdx]).coerceAtLeast(0.0),
                    targetThinkTimeMs = 0L,
                    usedAntiBlunderFilter = true,
                )
            }
        }

        // 3. Anti-mate-in-1 filter for opponent replies.
        val nonMateIndices = sorted.indices.filter { !sorted[it].styleFeatures.allowsMateInOne }
        val allowedMatePassProb = when {
            elo < 600 -> 0.12
            elo < 1000 -> 0.03
            else -> 0.0
        }
        val poolIndices = if (nonMateIndices.isNotEmpty() &&
            nonMateIndices.size < sorted.size &&
            random.nextDouble() >= allowedMatePassProb
        ) {
            usedAntiBlunder = true
            nonMateIndices
        } else {
            sorted.indices.toList()
        }

        // 4. Calibrated target Win% loss and temperature softmax.
        val clampedComplexity = complexityFactor.coerceIn(0.6, 1.5)
        val muWin = 1.2 + 17.5 * exp(-(elo - 400.0) / 340.0)
        val temperature = max(0.6, muWin * clampedComplexity * 0.85)
        val maxStyleShift = (7.0 - (elo - 400.0) / 800.0 * 3.5).coerceIn(3.5, 7.0)

        val maxAllowedLoss = when {
            elo <= 650 -> 45.0
            elo <= 950 -> 28.0
            else -> 18.0
        }

        // Optional rare blunder injection within maxAllowedLoss.
        val blunderProb = 0.015 + 0.16 * exp(-(elo - 400.0) / 280.0)
        if (poolIndices.size > 1 && random.nextDouble() < blunderProb) {
            val blunderCandidates = poolIndices.filter { idx ->
                val loss = bestWin - winPcts[idx]
                loss in 4.0..maxAllowedLoss
            }
            if (blunderCandidates.isNotEmpty()) {
                val chosenIdx = blunderCandidates[random.nextInt(blunderCandidates.size)]
                val chosen = sorted[chosenIdx]
                return BotMoveDecision(
                    uci = chosen.uci,
                    fromBook = false,
                    selectedMultiPvIndex = chosen.multiPvIndex,
                    winPercentLoss = (bestWin - winPcts[chosenIdx]).coerceAtLeast(0.0),
                    targetThinkTimeMs = 0L,
                    usedAntiBlunderFilter = usedAntiBlunder,
                )
            }
        }

        val effectiveScores = DoubleArray(poolIndices.size) { k ->
            val idx = poolIndices[k]
            val candidate = sorted[idx]
            val backtrackPenalty = if (candidate.styleFeatures.isImmediateBacktrack) -3.0 else 0.0
            winPcts[idx] + computeStyleBonus(candidate, profile.style, maxStyleShift) + backtrackPenalty
        }
        val maxEff = effectiveScores.maxOrNull() ?: 0.0
        val expWeights = DoubleArray(poolIndices.size) { k ->
            exp((effectiveScores[k] - maxEff) / temperature)
        }
        val sumExp = expWeights.sum()
        var chosenPoolPos = 0
        if (sumExp > 0.0 && sumExp.isFinite()) {
            val roll = random.nextDouble() * sumExp
            var acc = 0.0
            for (k in expWeights.indices) {
                acc += expWeights[k]
                if (roll <= acc || k == expWeights.lastIndex) {
                    chosenPoolPos = k
                    break
                }
            }
        }

        val chosenIdx = poolIndices[chosenPoolPos]
        val chosen = sorted[chosenIdx]
        return BotMoveDecision(
            uci = chosen.uci,
            fromBook = false,
            selectedMultiPvIndex = chosen.multiPvIndex,
            winPercentLoss = (bestWin - winPcts[chosenIdx]).coerceAtLeast(0.0),
            targetThinkTimeMs = 0L,
            usedAntiBlunderFilter = usedAntiBlunder,
        )
    }

    override fun computeThinkTimeMs(
        profile: BotProfile,
        context: ThinkTimeContext,
        random: Random,
    ): Long {
        val jitter = sampleLogNormalJitter(profile.timeJitterSigma, random)

        if (context.isBookMove) {
            val rawBook = (450.0 + 25.0 * context.ply.coerceAtLeast(0)) * jitter
            return rawBook.roundToLong().coerceIn(400L, 1200L)
        }

        val estMovesLeft = when {
            context.ply < 16 -> 32.0
            context.ply < 60 -> 24.0
            else -> 16.0
        }

        val baseTimeMs = if (context.remainingClockMs != null) {
            val rem = context.remainingClockMs.coerceAtLeast(0L).toDouble()
            (rem / estMovesLeft) + 0.75 * context.incrementMs.coerceAtLeast(0L)
        } else {
            profile.baseThinkMsUnlimited.coerceAtLeast(400L).toDouble()
        }

        val phaseFactor = when {
            context.pieceCount <= 7 -> 1.05
            context.ply < 16 -> 0.75
            context.ply < 60 -> 1.15
            else -> 0.90
        }

        var complexityFactor = when {
            context.legalMoveCount <= 1 -> 0.20
            context.topGapWinPercent >= 22.0 && context.selectedIsCapture -> 0.35
            context.topGapWinPercent >= 12.0 -> 0.65
            context.topGapWinPercent < 3.0 && context.ply < 60 -> 1.45
            else -> 1.00
        }
        if (context.isInCheck || context.evalSwingWinPercent >= 8.0) {
            complexityFactor *= 1.25
        }

        val rawTime = baseTimeMs * phaseFactor * complexityFactor * jitter
        val remaining = context.remainingClockMs

        if (remaining == null) {
            return rawTime.roundToLong().coerceIn(300L, 8_000L)
        }

        val minMoveMs = if (remaining < 5_000L) 120L else 300L
        val maxAllowedMs = if (remaining < 10_000L) {
            (remaining * 0.12).roundToLong().coerceAtLeast(minMoveMs)
        } else {
            min(remaining * 0.22, baseTimeMs * 2.8).roundToLong().coerceAtLeast(minMoveMs)
        }
        return rawTime.roundToLong().coerceIn(minMoveMs, maxAllowedMs)
    }

    private fun styleMaxWinLossForNative(elo: Int): Double = when {
        elo <= 1500 -> 2.5
        elo <= 2000 -> 1.2
        elo <= 2500 -> 0.4
        else -> 0.0
    }

    private fun computeStyleBonus(
        candidate: BotCandidateMove,
        style: BotStyle,
        maxShift: Double,
    ): Double {
        if (style.isNeutral) return 0.0
        val f = candidate.styleFeatures
        val fAggr = (f.advancesForward * 0.6f + (if (f.isCheck) 0.4f else 0f)).coerceIn(-1f, 1f)
        val fTrade = if (f.isTradeCandidate) 1f else 0f
        val fSharp = if (f.isCapture || f.isCheck) 0.8f else -0.2f
        val fKing = if (f.isCastling) 1f else 0f

        val raw = style.aggression * fAggr +
            style.tradeAffinity * fTrade +
            style.tacticalSharpness * fSharp +
            style.kingSafetyBias * fKing
        return (raw.toDouble() * 1.5).coerceIn(-maxShift, maxShift)
    }

    private fun sampleLogNormalJitter(sigma: Double, random: Random): Double {
        val safeSigma = sigma.coerceIn(0.0, 0.8)
        if (safeSigma == 0.0) return 1.0
        val u1 = random.nextDouble().coerceAtLeast(1e-9)
        val u2 = random.nextDouble()
        val z = sqrt(-2.0 * ln(u1)) * cos(2.0 * Math.PI * u2)
        return exp(z * safeSigma).coerceIn(0.55, 1.85)
    }

    companion object {
        const val WIN_PCT_COEFFICIENT = -0.00368208

        fun scoreToWinPercent(candidate: BotCandidateMove): Double = when {
            candidate.mateIn != null -> when {
                candidate.mateIn > 0 -> 100.0
                candidate.mateIn < 0 -> 0.0
                else -> 50.0
            }
            candidate.isTablebaseWin -> 99.9
            candidate.isTablebaseLoss -> 0.1
            candidate.cpScore != null -> {
                100.0 / (1.0 + exp(WIN_PCT_COEFFICIENT * candidate.cpScore.toDouble()))
            }
            else -> 50.0
        }
    }
}

/**
 * Built-in CatChessCoach bot roster (450..3500 Elo).
 */
object BotPresets {
    val ALL: List<BotProfile> = listOf(
        BotProfile(
            id = "kitten_450",
            displayNameRu = "Котенок Пушок",
            displayNameEn = "Fluffy Kitten",
            targetElo = 450,
            style = BotStyle(bookDepthPly = 2),
            baseThinkMsUnlimited = 1100L,
        ),
        BotProfile(
            id = "rookie_700",
            displayNameRu = "Дворовый Барсик",
            displayNameEn = "Street Barsik",
            targetElo = 700,
            style = BotStyle(aggression = 0.35f, bookDepthPly = 4),
            baseThinkMsUnlimited = 1200L,
        ),
        BotProfile(
            id = "casual_950",
            displayNameRu = "Любитель Мурзик",
            displayNameEn = "Casual Murzik",
            targetElo = 950,
            style = BotStyle(bookDepthPly = 6),
            baseThinkMsUnlimited = 1300L,
        ),
        BotProfile(
            id = "club_1200",
            displayNameRu = "Клубный Феликс",
            displayNameEn = "Club Felix",
            targetElo = 1200,
            style = BotStyle(kingSafetyBias = 0.3f, bookDepthPly = 8),
            baseThinkMsUnlimited = 1400L,
        ),
        BotProfile(
            id = "player_1450",
            displayNameRu = "Разрядник Тайгер",
            displayNameEn = "Tactical Tiger",
            targetElo = 1450,
            style = BotStyle(aggression = 0.5f, tacticalSharpness = 0.4f, bookDepthPly = 10),
            baseThinkMsUnlimited = 1500L,
        ),
        BotProfile(
            id = "strong_1750",
            displayNameRu = "Ветеран Лео",
            displayNameEn = "Veteran Leo",
            targetElo = 1750,
            style = BotStyle(tradeAffinity = 0.55f, bookDepthPly = 12),
            baseThinkMsUnlimited = 1700L,
        ),
        BotProfile(
            id = "cms_2050",
            displayNameRu = "Кандидат Кот",
            displayNameEn = "Candidate Cat",
            targetElo = 2050,
            style = BotStyle(kingSafetyBias = 0.5f, bookDepthPly = 16),
            baseThinkMsUnlimited = 1900L,
        ),
        BotProfile(
            id = "master_2400",
            displayNameRu = "Мастер Багира",
            displayNameEn = "Master Bagira",
            targetElo = 2400,
            style = BotStyle(aggression = 0.25f, tacticalSharpness = 0.3f, bookDepthPly = 20),
            baseThinkMsUnlimited = 2100L,
        ),
        BotProfile(
            id = "gm_2800",
            displayNameRu = "Гроссмейстер Орион",
            displayNameEn = "Grandmaster Orion",
            targetElo = 2800,
            style = BotStyle(bookDepthPly = 24),
            baseThinkMsUnlimited = 2300L,
        ),
        BotProfile(
            id = "champ_3150",
            displayNameRu = "Чемпион Атлас",
            displayNameEn = "Champion Atlas",
            targetElo = 3150,
            style = BotStyle(bookDepthPly = 26),
            baseThinkMsUnlimited = 2500L,
        ),
        BotProfile(
            id = "sf_max",
            displayNameRu = "Stockfish Max",
            displayNameEn = "Stockfish Max",
            targetElo = 3500,
            style = BotStyle(bookDepthPly = 20),
            baseThinkMsUnlimited = 2600L,
        ),
    )

    fun byId(id: String): BotProfile? = ALL.firstOrNull { it.id == id }
}
