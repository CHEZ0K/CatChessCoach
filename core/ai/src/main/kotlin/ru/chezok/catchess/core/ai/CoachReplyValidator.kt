package ru.chezok.catchess.core.ai

import kotlinx.serialization.json.Json
import ru.chezok.catchess.core.analytics.MoveClassification
import ru.chezok.catchess.core.analytics.ScoreType
import ru.chezok.catchess.core.chess.FenCodec
import ru.chezok.catchess.core.chess.SanCodec

/**
 * 5-stage deterministic validator guarding UI invariants and zero-hallucination policy:
 * 1. SCHEMA_AND_FORMAT (JSON parsing, finishReason, no markdown fences, zero emoji)
 * 2. LENGTH_BOUNDS (headline <= 45, 46..55 trimmed softly, > 55 hard fallback; explanation limit)
 * 3. MOVE_GROUNDING (all SAN tokens checked against context whitelist + legal moves from FEN)
 * 4. REQUIRED_MENTIONS (bestMoveSan & threatMoveSan on critical classifications)
 * 5. POLARITY_CONSISTENCY (no hallucinated mate-in-N, coherent toneMood auto-correction)
 */
class CoachReplyValidator(
    private val json: Json = Json {
        ignoreUnknownKeys = true
        isLenient = false
    }
) {
    fun validate(
        rawJson: String,
        context: CoachContext,
        profile: CoachProfile,
        finishReason: String? = null,
        legalMovesFromFen: Set<String>? = null
    ): CoachValidationResult {
        val issues = mutableListOf<ValidationIssue>()

        // Stage 1: SCHEMA_AND_FORMAT
        if (finishReason != null && finishReason.equals("MAX_TOKENS", ignoreCase = true)) {
            issues += ValidationIssue(
                code = "TRUNCATED_OUTPUT",
                detail = "Response stopped with finishReason=$finishReason",
                critical = true
            )
            return CoachValidationResult(ValidationSeverity.HARD_FALLBACK, null, issues)
        }

        val trimmed = rawJson.trim()
        if (trimmed.contains("```")) {
            issues += ValidationIssue(
                code = "MARKDOWN_FENCE",
                detail = "Markdown code fence detected in raw LLM output",
                critical = true
            )
            return CoachValidationResult(ValidationSeverity.HARD_FALLBACK, null, issues)
        }

        val parsed = try {
            json.decodeFromString<CoachReply>(trimmed)
        } catch (e: Exception) {
            issues += ValidationIssue(
                code = "INVALID_JSON",
                detail = "Failed to decode CoachReply JSON: ${e.message ?: "unknown"}",
                critical = true
            )
            return CoachValidationResult(ValidationSeverity.HARD_FALLBACK, null, issues)
        }

        val cleanedHeadline = normalizeSingleLine(parsed.headline)
        val cleanedExplanation = normalizeParagraphs(parsed.explanation)
        val cleanedTakeaway = normalizeSingleLine(parsed.keyTakeaway)
        val cleanedFocus = normalizeSingleLine(parsed.suggestedFocus)

        if (cleanedHeadline.isEmpty() || cleanedExplanation.isEmpty()) {
            issues += ValidationIssue(
                code = "EMPTY_REQUIRED_FIELD",
                detail = "headline or explanation is blank",
                critical = true
            )
            return CoachValidationResult(ValidationSeverity.HARD_FALLBACK, null, issues)
        }

        val combinedText = "$cleanedHeadline\n$cleanedExplanation\n$cleanedTakeaway\n$cleanedFocus"
        if (containsDisallowedEmoji(combinedText) || parsed.referencedMovesSan.any(::containsDisallowedEmoji)) {
            issues += ValidationIssue(
                code = "EMOJI_DETECTED",
                detail = "Disallowed emoji or pictograph found in LLM output",
                critical = true
            )
            return CoachValidationResult(ValidationSeverity.HARD_FALLBACK, null, issues)
        }

        if (containsPromptInjectionArtifact(combinedText)) {
            issues += ValidationIssue(
                code = "INJECTION_ARTIFACT",
                detail = "Prompt artifact detected in LLM output",
                critical = true
            )
            return CoachValidationResult(ValidationSeverity.HARD_FALLBACK, null, issues)
        }

        // Stage 2: LENGTH_BOUNDS (Zero-Jump invariant: headline <= 45)
        val maxHeadline = profile.lengthLimits.maxHeadlineChars.coerceAtMost(CoachLengthLimits.MAX_HEADLINE_CHARS)
        val finalHeadline = when {
            cleanedHeadline.length <= maxHeadline -> cleanedHeadline
            cleanedHeadline.length <= CoachLengthLimits.SOFT_TRIM_HEADLINE_MAX -> {
                issues += ValidationIssue(
                    code = "HEADLINE_SOFT_TRIMMED",
                    detail = "headline length ${cleanedHeadline.length} trimmed to <= $maxHeadline",
                    critical = false
                )
                trimToWordBoundary(cleanedHeadline, maxHeadline)
            }
            else -> {
                issues += ValidationIssue(
                    code = "HEADLINE_TOO_LONG",
                    detail = "headline length ${cleanedHeadline.length} exceeds ${CoachLengthLimits.SOFT_TRIM_HEADLINE_MAX}",
                    critical = true
                )
                return CoachValidationResult(ValidationSeverity.HARD_FALLBACK, null, issues)
            }
        }

        val maxExplanation = profile.lengthLimits.maxExplanationChars
        val explanationHardCap = (maxExplanation * 1.15).toInt()
        val finalExplanation = when {
            cleanedExplanation.length <= maxExplanation -> cleanedExplanation
            cleanedExplanation.length <= explanationHardCap -> {
                issues += ValidationIssue(
                    code = "EXPLANATION_SLIGHTLY_LONG",
                    detail = "explanation length ${cleanedExplanation.length} trimmed to <= $maxExplanation",
                    critical = false
                )
                trimToWordBoundary(cleanedExplanation, maxExplanation)
            }
            else -> {
                issues += ValidationIssue(
                    code = "EXPLANATION_TOO_LONG",
                    detail = "explanation length ${cleanedExplanation.length} exceeds hard cap $explanationHardCap",
                    critical = true
                )
                return CoachValidationResult(ValidationSeverity.HARD_FALLBACK, null, issues)
            }
        }

        val finalTakeaway = if (cleanedTakeaway.length <= profile.lengthLimits.maxTakeawayChars) {
            cleanedTakeaway
        } else {
            issues += ValidationIssue(
                code = "TAKEAWAY_SOFT_TRIMMED",
                detail = "keyTakeaway trimmed to <= ${profile.lengthLimits.maxTakeawayChars}",
                critical = false
            )
            trimToWordBoundary(cleanedTakeaway, profile.lengthLimits.maxTakeawayChars)
        }

        val finalFocus = if (cleanedFocus.length <= profile.lengthLimits.maxFocusChars) {
            cleanedFocus
        } else {
            issues += ValidationIssue(
                code = "FOCUS_SOFT_TRIMMED",
                detail = "suggestedFocus trimmed to <= ${profile.lengthLimits.maxFocusChars}",
                critical = false
            )
            trimToWordBoundary(cleanedFocus, profile.lengthLimits.maxFocusChars)
        }

        // Stage 3: MOVE_GROUNDING
        val allowedGroundedMoves = buildAllowedMoves(context)
        val legalSet = legalMovesFromFen ?: extractLegalMovesFromFen(context.fen)
        val normalizedLegal = legalSet.mapTo(mutableSetOf(), ::normalizeSan)
        val motifSquares = context.tacticalMotifs
            .flatMap { it.involvedSquares }
            .mapTo(mutableSetOf()) { it.lowercase() }

        val textForScan = "$finalHeadline $finalExplanation $finalTakeaway"
        val proseMoves = extractSanTokensFromText(textForScan, motifSquares)
        val explicitRefs = parsed.referencedMovesSan
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .toSet()

        val allCandidateMoves = proseMoves + explicitRefs
        val isCriticalClass = context.classification in CRITICAL_ERROR_CLASSIFICATIONS

        for (rawMove in allCandidateMoves) {
            val normalized = normalizeSan(rawMove)
            if (normalized.isEmpty()) continue
            if (normalized in allowedGroundedMoves) continue

            if (normalized in normalizedLegal) {
                issues += ValidationIssue(
                    code = "UNGROUNDED_LEGAL_MOVE",
                    detail = "Move '$rawMove' is legal in FEN but absent from engine context",
                    critical = false
                )
            } else {
                val critical = isCriticalClass ||
                    rawMove in explicitRefs ||
                    isComplexSanMove(rawMove)
                issues += ValidationIssue(
                    code = "ILLEGAL_OR_HALLUCINATED_MOVE",
                    detail = "Move '$rawMove' is neither in engine context nor legal from FEN",
                    critical = critical
                )
            }
        }

        // Stage 4: REQUIRED_MENTIONS
        val textMovesNormalized = (proseMoves + explicitRefs).mapTo(mutableSetOf(), ::normalizeSan)
        if (isCriticalClass) {
            val bestMove = context.bestMoveSan
            if (bestMove != null && normalizeSan(bestMove) != normalizeSan(context.playedMoveSan)) {
                val normBest = normalizeSan(bestMove)
                if (normBest !in textMovesNormalized && !containsMoveWord(textForScan, bestMove)) {
                    issues += ValidationIssue(
                        code = "MISSING_BEST_MOVE",
                        detail = "Critical classification requires mentioning bestMoveSan='$bestMove'",
                        critical = true
                    )
                }
            }

            val threatMove = context.threatMoveSan
            if (threatMove != null) {
                val normThreat = normalizeSan(threatMove)
                if (normThreat !in textMovesNormalized && !containsMoveWord(textForScan, threatMove)) {
                    val criticalThreat = context.classification != MoveClassification.INACCURACY
                    issues += ValidationIssue(
                        code = "MISSING_THREAT_MOVE",
                        detail = "Expected mention of threatMoveSan='$threatMove'",
                        critical = criticalThreat
                    )
                }
            }
        }

        // Stage 5: POLARITY_CONSISTENCY
        val hasRealMate = context.scoreBefore.type == ScoreType.MATE || context.scoreAfter.type == ScoreType.MATE
        if (!hasRealMate && FORCED_MATE_CLAIM_REGEX.containsMatchIn(textForScan)) {
            issues += ValidationIssue(
                code = "HALLUCINATED_MATE",
                detail = "Response claims a forced mate-in-N when engine scores are not mate",
                critical = true
            )
        }

        var finalToneMood = parsed.toneMood
        if (!isToneMoodCompatible(context.classification, parsed.toneMood)) {
            finalToneMood = expectedToneMood(context.classification)
            issues += ValidationIssue(
                code = "TONE_MOOD_CORRECTED",
                detail = "Adjusted incompatible toneMood=${parsed.toneMood} to $finalToneMood for ${context.classification}",
                critical = false
            )
        }

        val hasCritical = issues.any { it.critical }
        if (hasCritical) {
            return CoachValidationResult(
                severity = ValidationSeverity.HARD_FALLBACK,
                sanitizedReply = null,
                issues = issues
            )
        }

        val sanitizedReply = CoachReply(
            headline = finalHeadline,
            explanation = finalExplanation,
            keyTakeaway = finalTakeaway,
            suggestedFocus = finalFocus,
            toneMood = finalToneMood,
            referencedMovesSan = parsed.referencedMovesSan
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .distinct()
                .take(12)
        )

        val severity = if (issues.isEmpty()) {
            ValidationSeverity.ACCEPTED
        } else {
            ValidationSeverity.SOFT_FLAGGED
        }
        return CoachValidationResult(severity, sanitizedReply, issues)
    }

    private fun buildAllowedMoves(context: CoachContext): Set<String> {
        val allowed = mutableSetOf<String>()
        fun add(san: String?) {
            if (!san.isNullOrBlank()) allowed += normalizeSan(san)
        }
        add(context.playedMoveSan)
        add(context.bestMoveSan)
        add(context.threatMoveSan)
        context.pv1San.forEach(::add)
        context.pv2San.forEach(::add)
        context.threatLineSan.forEach(::add)
        context.tacticalMotifs.forEach { motif ->
            add(motif.attackerSan)
            add(motif.targetSan)
        }
        return allowed
    }

    private fun extractSanTokensFromText(text: String, motifSquares: Set<String>): Set<String> {
        val tokens = mutableSetOf<String>()
        for (match in SAN_TOKEN_REGEX.findAll(text)) {
            val raw = match.value
            // Skip plain square mentions like "пункт f7" / "поле e4" unless complex SAN.
            if (isBareSquareToken(raw)) {
                val lower = raw.lowercase()
                val start = match.range.first
                val prefix = text.substring((start - 14).coerceAtLeast(0), start).lowercase()
                val looksLikeSquareName = lower in motifSquares || SQUARE_CONTEXT_REGEX.containsMatchIn(prefix)
                if (looksLikeSquareName) continue
            }
            tokens += raw
        }
        return tokens
    }

    private fun containsMoveWord(text: String, san: String): Boolean {
        val base = normalizeSan(san)
        if (base.isEmpty()) return false
        val pattern = Regex("(?<![A-Za-z0-9])${Regex.escape(base)}[+#]?(?![A-Za-z0-9])")
        return pattern.containsMatchIn(text)
    }

    private fun isBareSquareToken(token: String): Boolean =
        token.length == 2 && token[0] in 'a'..'h' && token[1] in '1'..'8'

    private fun isComplexSanMove(token: String): Boolean {
        val normalized = normalizeSan(token)
        return normalized == "O-O" ||
            normalized == "O-O-O" ||
            (normalized.isNotEmpty() && normalized[0] in "KQRBN") ||
            'x' in normalized ||
            '=' in normalized
    }

    private fun normalizeSingleLine(input: String): String =
        input.replace(Regex("[\\r\\n]+"), " ")
            .replace(Regex("\\s{2,}"), " ")
            .trim()

    private fun normalizeParagraphs(input: String): String =
        input.replace("\r\n", "\n")
            .replace('\r', '\n')
            .replace(Regex("\\n{3,}"), "\n\n")
            .lines()
            .joinToString("\n") { it.replace(Regex("[ \\t]{2,}"), " ").trim() }
            .trim()

    private fun containsPromptInjectionArtifact(text: String): Boolean {
        val lower = text.lowercase()
        return lower.contains("anti_hallucination_core") ||
            lower.contains("systeminstruction") ||
            lower.contains("ignore previous instructions")
    }

    private fun isToneMoodCompatible(classification: MoveClassification, mood: CoachToneMood): Boolean =
        when (classification) {
            MoveClassification.BRILLIANT,
            MoveClassification.GREAT,
            MoveClassification.BEST -> mood == CoachToneMood.HAPPY || mood == CoachToneMood.THINKING
            MoveClassification.BOOK,
            MoveClassification.EXCELLENT,
            MoveClassification.GOOD -> mood == CoachToneMood.IDLE || mood == CoachToneMood.THINKING || mood == CoachToneMood.HAPPY
            MoveClassification.INACCURACY,
            MoveClassification.MISS -> mood == CoachToneMood.WARNING || mood == CoachToneMood.THINKING || mood == CoachToneMood.ALERT
            MoveClassification.MISTAKE,
            MoveClassification.BLUNDER -> mood == CoachToneMood.ALERT || mood == CoachToneMood.WARNING
        }

    companion object {
        private val CRITICAL_ERROR_CLASSIFICATIONS = setOf(
            MoveClassification.INACCURACY,
            MoveClassification.MISTAKE,
            MoveClassification.MISS,
            MoveClassification.BLUNDER
        )

        private val SAN_TOKEN_REGEX = Regex(
            "(?<![A-Za-zА-Яа-яЁё0-9])" +
                "(?:O-O-O|O-O|0-0-0|0-0|" +
                "[KQRBN][a-h]?[1-8]?x?[a-h][1-8](?:=[QRBN])?[+#]?|" +
                "[a-h]x[a-h][1-8](?:=[QRBN])?[+#]?|" +
                "[a-h][1-8](?:=[QRBN])?[+#]?)" +
                "(?![A-Za-zА-Яа-яЁё0-9])"
        )

        private val SQUARE_CONTEXT_REGEX = Regex(
            "(?:пункт[а-я]*|пол[еяюь]|клетк[а-я]*|диагонал[а-я]*|вертикал[а-я]*|горизонтал[а-я]*|квадрат[а-я]*)\\s+$"
        )

        private val FORCED_MATE_CLAIM_REGEX = Regex(
            "(?:мат\\s+в\\s+\\d+|mate\\s+in\\s+\\d+|форсированн[а-я]+\\s+мат)",
            RegexOption.IGNORE_CASE
        )

        fun extractLegalMovesFromFen(fen: String): Set<String> {
            val position = FenCodec.decodeOrNull(fen) ?: return emptySet()
            return position.generateLegalMoves()
                .mapTo(mutableSetOf()) { move -> SanCodec.toSan(position, move) }
        }

        fun normalizeSan(raw: String): String {
            var token = raw.trim()
            while (token.isNotEmpty() && token.last() in "+#!?") {
                token = token.dropLast(1)
            }
            return token.replace('0', 'O')
        }

        fun expectedToneMood(classification: MoveClassification): CoachToneMood = when (classification) {
            MoveClassification.BRILLIANT,
            MoveClassification.GREAT,
            MoveClassification.BEST -> CoachToneMood.HAPPY
            MoveClassification.BOOK,
            MoveClassification.EXCELLENT,
            MoveClassification.GOOD -> CoachToneMood.IDLE
            MoveClassification.INACCURACY,
            MoveClassification.MISS -> CoachToneMood.WARNING
            MoveClassification.MISTAKE,
            MoveClassification.BLUNDER -> CoachToneMood.ALERT
        }

        /**
         * Checks code points against the project zero-emoji policy (matching scripts/check_no_emoji.py).
         * No literal emoji characters appear in source.
         */
        fun containsDisallowedEmoji(text: String): Boolean {
            var i = 0
            while (i < text.length) {
                val cp = text.codePointAt(i)
                if (isDisallowedEmojiCodePoint(cp)) return true
                i += Character.charCount(cp)
            }
            return false
        }

        private fun isDisallowedEmojiCodePoint(cp: Int): Boolean = when (cp) {
            in 0x1F000..0x1FAFF -> true
            in 0x1F1E6..0x1F1FF -> true
            in 0x2600..0x2604 -> true
            in 0x2606..0x26FF -> true
            in 0x2700..0x27BF -> true
            in 0x2300..0x23FF -> true
            in 0x2B00..0x2BFF -> true
            0xFE0F, 0x200D -> true
            else -> false
        }

        fun trimToWordBoundary(text: String, maxChars: Int): String {
            val cleaned = text.trim()
            if (cleaned.length <= maxChars) return cleaned
            val slice = cleaned.substring(0, maxChars)
            val lastSpace = slice.lastIndexOf(' ')
            val cut = if (lastSpace >= maxChars / 2) {
                slice.substring(0, lastSpace)
            } else {
                slice
            }
            return cut.trimEnd(' ', ',', ';', ':', '-', '.', '—')
        }
    }
}
