package com.example.listing

import com.example.model.BatchCardItem
import com.example.model.CardCategory
import com.example.model.CardCondition
import com.example.model.formatUsdCents
import java.util.Locale

enum class RecommendedChannel(val label: String, val code: String) {
    EBAY("eBay", "ebay"),
    TCGPLAYER("TCGplayer", "tcgplayer"),
    BOTH("Both (eBay + TCGplayer)", "both"),
    SHOPIFY("Shopify", "shopify"),
    EBAY_AND_SHOPIFY("Both (eBay + Shopify)", "both"),
}

data class PlatformRouting(
    val channel: RecommendedChannel,
    val reason: String,
)

data class ListingExpertInput(
    val name: String,
    val cardSet: String,
    val releaseYear: Int?,
    val cardNumber: String,
    val category: CardCategory,
    val sportOrGame: String,
    val condition: CardCondition,
    val rarity: String = "",
    val variantOrParallel: String = "",
    val edition: String = "",
    val language: String = "English",
    val gradingCompany: String = "Raw",
    val gradeScore: String = "",
    val certNumber: String = "",
    val team: String = "",
    val isRookieOrAuto: Boolean = false,
    val estimatedPriceCents: Long = 0L,
    val priceConfidence: String = "",
) {
    val isGraded: Boolean
        get() {
            val g = gradingCompany.trim().lowercase(Locale.US)
            return g.isNotBlank() && g != "raw" && g != "none" && g != "ungraded"
        }

    val normalizedGradeLabel: String
        get() = if (isGraded) {
            listOf(gradingCompany.trim().uppercase(Locale.US), gradeScore.trim())
                .filter { it.isNotBlank() }
                .joinToString(" ")
        } else {
            ""
        }

    val conditionShortCode: String
        get() = when (condition) {
            CardCondition.MINT -> "Mint"
            CardCondition.NEAR_MINT -> "NM"
            CardCondition.LIGHTLY_PLAYED -> "LP"
            CardCondition.MODERATELY_PLAYED -> "MP"
            CardCondition.HEAVILY_PLAYED -> "HP"
            CardCondition.DAMAGED -> "Damaged"
        }
}

/**
 * Pure-Kotlin implementation of CardSync's Trading Card & TCG listing expert rules:
 * strict ≤80-char title formulas, hype/emoji stripping, conservative condition notes,
 * platform routing, missing-field flagging, and bulk review JSON report export.
 */
object ListingExpertRules {

    const val MAX_TITLE_LENGTH = 80

    private val hypeWordRegex = Regex(
        """(?i)(?<!\w)(?:l@@k|must\s+see|investment|rare|hot|wow|steal|fire|grail|bang(?:er)?|1/1\s+look)(?!\w)""",
    )
    private val emojiOrSymbolRegex = Regex("""[\p{So}\p{Cs}]""")
    private val multiSpaceRegex = Regex("""\s+""")

    fun sanitizeTitle(raw: String): String {
        val noEmoji = emojiOrSymbolRegex.replace(raw, " ")
        val noHype = hypeWordRegex.replace(noEmoji, " ")
        return multiSpaceRegex.replace(noHype, " ").trim().take(MAX_TITLE_LENGTH).trim()
    }

    /**
     * Checks whether a title violates the listing expert rules (over 80 chars, hype words, or emojis).
     */
    fun needsTitleCleanup(raw: String): Boolean {
        val trimmed = raw.trim()
        if (trimmed.isEmpty() || trimmed.length > MAX_TITLE_LENGTH) return true
        return emojiOrSymbolRegex.containsMatchIn(trimmed) || hypeWordRegex.containsMatchIn(trimmed)
    }

    /**
     * Builds a ≤80-char listing title following strict marketplace token ordering:
     * - TCG:    Name Number Set Rarity/Finish Edition Condition [Game if space]
     * - Sports: Year Brand/Set Parallel Player Number Rookie/Auto Team Grade/Condition
     *
     * When over 80 characters, drops minor descriptors, game name, or team name first.
     * Never drops Name, Number, Set, Parallel/Finish, or Grade.
     */
    fun buildOptimizedTitle(input: ListingExpertInput): String {
        val safeName = cleanToken(input.name)
        val safeSet = cleanToken(input.cardSet)
        val safeNumber = cleanToken(input.cardNumber)
        val safeRarity = cleanToken(input.rarity)
        val safeVariant = cleanToken(input.variantOrParallel)
        val safeEdition = cleanToken(input.edition)
        val safeGame = cleanToken(input.sportOrGame)
        val safeTeam = cleanToken(input.team)
        val gradeOrCond = input.normalizedGradeLabel.ifBlank { input.conditionShortCode }

        return if (input.category == CardCategory.SPORTS) {
            val yearToken = input.releaseYear?.takeIf { it in 1850..2100 }?.toString().orEmpty()
            val formattedNum = if (safeNumber.isNotBlank() && !safeNumber.startsWith("#")) "#$safeNumber" else safeNumber
            val rookieToken = if (input.isRookieOrAuto) "Rookie RC" else ""
            val candidates = listOf(
                listOf(yearToken, safeSet, safeVariant, safeName, formattedNum, rookieToken, safeTeam, gradeOrCond),
                listOf(yearToken, safeSet, safeVariant, safeName, formattedNum, rookieToken, gradeOrCond),
                listOf(yearToken, safeSet, safeVariant, safeName, formattedNum, gradeOrCond),
                listOf(safeSet, safeVariant, safeName, formattedNum, gradeOrCond),
            )
            pickFittingTitle(candidates)
        } else {
            val finishToken = listOf(safeRarity, safeVariant).filter { it.isNotBlank() }.distinct().joinToString(" ")
            val candidates = listOf(
                listOf(safeName, safeNumber, safeSet, finishToken, safeEdition, gradeOrCond, safeGame),
                listOf(safeName, safeNumber, safeSet, finishToken, safeEdition, gradeOrCond),
                listOf(safeName, safeNumber, safeSet, finishToken, gradeOrCond),
                listOf(safeName, safeNumber, safeSet, safeVariant.ifBlank { safeRarity }, gradeOrCond),
            )
            pickFittingTitle(candidates)
        }
    }

    private fun pickFittingTitle(candidates: List<List<String>>): String {
        for (tokens in candidates) {
            val joined = joinClean(tokens)
            if (joined.length <= MAX_TITLE_LENGTH && joined.isNotBlank()) return joined
        }
        return joinClean(candidates.last()).take(MAX_TITLE_LENGTH).trim()
    }

    /**
     * Conservative condition language matching photos/grade without overstating defects or reinterpreting slab grades.
     */
    fun conditionNote(input: ListingExpertInput): String {
        if (input.isGraded) {
            val gradeLabel = input.normalizedGradeLabel.ifBlank { input.gradingCompany.trim().uppercase(Locale.US) }
            val certPart = if (input.certNumber.isNotBlank()) " (Cert #${input.certNumber.trim()})" else ""
            return "Professionally graded $gradeLabel$certPart. Exact grade as labeled by the grading company."
        }
        return when (input.condition) {
            CardCondition.MINT ->
                "Clean surface, sharp corners, and crisp edges visible in photos. Please review images closely before purchasing."
            CardCondition.NEAR_MINT ->
                "Light surface wear visible only at angles. Sharp corners. Clean edges. No creases."
            CardCondition.LIGHTLY_PLAYED ->
                "Minor whitening or surface marks. Still presentable. No major defects."
            CardCondition.MODERATELY_PLAYED ->
                "Noticeable wear, possible soft corners or light creasing."
            CardCondition.HEAVILY_PLAYED ->
                "Heavy wear, creases, or significant surface damage."
            CardCondition.DAMAGED ->
                "Major issues present — review all photos carefully as defects are disclosed clearly."
        }
    }

    /**
     * Platform routing based on graded status, era, category, and value:
     * - Graded (any value) → eBay
     * - Vintage (year < 2000) or high-value raw (> $150) → eBay
     * - Raw $50–$150 → Both (eBay + TCGplayer for TCG; eBay + Shopify for Sports)
     * - Modern raw under $50 → TCGplayer for TCG (Shopify for Sports, since TCGplayer is TCG-only)
     * - Bulk / very low value (< $5) → TCGplayer (or lots on eBay)
     */
    fun recommendPlatform(input: ListingExpertInput): PlatformRouting {
        val valueDollars = input.estimatedPriceCents / 100.0
        val isVintage = input.releaseYear != null && input.releaseYear in 1850..1999
        val isSports = input.category == CardCategory.SPORTS

        return when {
            input.isGraded -> PlatformRouting(
                channel = RecommendedChannel.EBAY,
                reason = "Graded slab — best visibility and buyer protection on eBay.",
            )
            valueDollars > 150.0 -> PlatformRouting(
                channel = RecommendedChannel.EBAY,
                reason = "High-value raw card (>${formatUsdCents(15_000)}) — photo-verified listing on eBay.",
            )
            isVintage && valueDollars >= 50.0 -> PlatformRouting(
                channel = RecommendedChannel.EBAY,
                reason = "Vintage raw single (pre-2000) — eBay supports condition photos best.",
            )
            valueDollars in 50.0..150.0 -> PlatformRouting(
                channel = if (isSports) RecommendedChannel.EBAY_AND_SHOPIFY else RecommendedChannel.BOTH,
                reason = if (isSports) {
                    "Mid-tier raw sports card (\$50–\$150) — list on eBay and Shopify."
                } else {
                    "Modern raw single (\$50–\$150) — dual-list on eBay and TCGplayer."
                },
            )
            isSports -> PlatformRouting(
                channel = RecommendedChannel.SHOPIFY,
                reason = if (valueDollars in 0.01..49.99) {
                    "Raw sports card under \$50 — lower fees on Shopify (TCGplayer is TCG-only)."
                } else {
                    "Sports card — add price to confirm Shopify vs eBay routing."
                },
            )
            valueDollars in 0.01..4.99 -> PlatformRouting(
                channel = RecommendedChannel.TCGPLAYER,
                reason = "Low-value/bulk raw TCG card — list individually on TCGplayer or in lots on eBay.",
            )
            valueDollars > 0.0 -> PlatformRouting(
                channel = RecommendedChannel.TCGPLAYER,
                reason = "Modern raw TCG single under \$50 — fastest sell-through on TCGplayer.",
            )
            else -> PlatformRouting(
                channel = RecommendedChannel.TCGPLAYER,
                reason = "Price missing — confirm market value before finalizing platform routing.",
            )
        }
    }

    /**
     * Lists missing or uncertain critical fields so the UI flags the card for review instead of guessing.
     */
    fun findMissingCriticalFields(input: ListingExpertInput): List<String> = buildList {
        val nameClean = input.name.trim()
        if (nameClean.isBlank() || nameClean.equals("Unknown Card", ignoreCase = true)) {
            add("Card Name / Player")
        }
        if (input.cardSet.trim().isBlank()) {
            add("Set")
        }
        if (input.cardNumber.trim().isBlank()) {
            add("Card Number")
        }
        if (input.releaseYear == null || input.releaseYear !in 1850..2100) {
            add("Year")
        }
        if (input.isGraded && input.gradeScore.trim().isBlank()) {
            add("Grade Score")
        }
        if (input.estimatedPriceCents <= 0L) {
            add("Price")
        }
        if (input.priceConfidence.equals("Low", ignoreCase = true)) {
            add("Low Price Confidence")
        }
    }

    fun formatListingExpertSheet(input: ListingExpertInput): String {
        val title = buildOptimizedTitle(input)
        val routing = recommendPlatform(input)
        val missing = findMissingCriticalFields(input)
        return buildString {
            appendLine("TITLE:")
            appendLine(title.ifBlank { "[Missing critical card fields]" })
            appendLine()
            appendLine("ITEM SPECIFICS:")
            appendLine("- Game/Sport: ${input.sportOrGame.ifBlank { "—" }}")
            appendLine("- Set: ${input.cardSet.ifBlank { "—" }}")
            appendLine("- Card Name / Player: ${input.name.ifBlank { "—" }}")
            appendLine("- Card Number: ${input.cardNumber.ifBlank { "—" }}")
            appendLine("- Rarity: ${input.rarity.ifBlank { "—" }}")
            appendLine("- Finish/Parallel: ${input.variantOrParallel.ifBlank { "—" }}")
            appendLine("- Condition or Grade: ${input.normalizedGradeLabel.ifBlank { input.condition.label }}")
            appendLine("- Grader: ${if (input.isGraded) input.gradingCompany.uppercase(Locale.US) else "Raw"}")
            appendLine("- Certification Number: ${input.certNumber.ifBlank { "—" }}")
            appendLine("- Language: ${input.language.ifBlank { "English" }}")
            if (input.category == CardCategory.SPORTS && input.team.isNotBlank()) {
                appendLine("- Team: ${input.team}")
            }
            appendLine()
            appendLine("CONDITION NOTES:")
            appendLine(conditionNote(input))
            appendLine()
            appendLine("PLATFORM RECOMMENDATION:")
            appendLine("${routing.channel.label} — ${routing.reason}")
            if (missing.isNotEmpty()) {
                appendLine()
                appendLine("NEEDS REVIEW:")
                appendLine("Confirm missing/uncertain details: ${missing.joinToString(", ")}")
            }
        }.trim()
    }

    /**
     * Generates a structured JSON bulk review report mirroring bulk_cards.py so users can inspect
     * flagged items, routes, confidence, and errors before publishing.
     */
    fun buildBulkReviewJson(items: List<BatchCardItem>): String = buildString {
        append('[')
        items.forEachIndexed { idx, item ->
            if (idx > 0) append(',')
            append('\n')
            val priceCents = item.parsedAskingCents()
            val sourceName = item.displayName.ifBlank { item.sourceUriString.substringAfterLast('/') }.ifBlank { item.id }
            val input = item.toListingExpertInput()
            val routing = recommendPlatform(input)
            val missing = findMissingCriticalFields(input)
            val priceFormatted = String.format(Locale.US, "%.2f", priceCents / 100.0)
            append("  {\n")
            append("    \"file\": ${jsonStr(sourceName)},\n")
            if (item.hasBackPhoto) {
                val backName = item.backDisplayName.ifBlank { item.backSourceUriString.substringAfterLast('/') }
                if (backName.isNotBlank()) {
                    append("    \"backFile\": ${jsonStr(backName)},\n")
                }
            }
            append("    \"hasBackPhoto\": ${item.hasBackPhoto},\n")
            append("    \"player\": ${jsonStr(item.characterOrPlayer)},\n")
            append("    \"title\": ${jsonStr(item.title.ifBlank { buildOptimizedTitle(input) })},\n")
            append("    \"set\": ${jsonStr(item.cardSet)},\n")
            append("    \"cardNumber\": ${jsonStr(item.cardNumber)},\n")
            append("    \"condition\": ${jsonStr(item.condition.label)},\n")
            append("    \"gradingCompany\": ${jsonStr(item.gradingCompany.ifBlank { "Raw" })},\n")
            append("    \"gradeScore\": ${jsonStr(item.gradeScore)},\n")
            append("    \"price\": $priceFormatted,\n")
            append("    \"route\": ${jsonStr(routing.channel.code)},\n")
            append("    \"routeLabel\": ${jsonStr(routing.channel.label)},\n")
            append("    \"routeReason\": ${jsonStr(routing.reason)},\n")
            append("    \"confidence\": ${jsonStr(item.priceConfidence)},\n")
            append("    \"needsReview\": ${item.needsReview || missing.isNotEmpty()},\n")
            append("    \"missingFields\": [${missing.joinToString(", ") { jsonStr(it) }}],\n")
            append("    \"status\": ${jsonStr(item.stage.name)}")
            if (!item.errorMessage.isNullOrBlank()) {
                append(",\n    \"error\": ${jsonStr(item.errorMessage)}")
            }
            append("\n  }")
        }
        if (items.isNotEmpty()) append('\n')
        append(']')
    }

    private fun jsonStr(value: String): String = buildString {
        append('"')
        for (ch in value) {
            when (ch) {
                '\\' -> append("\\\\")
                '"' -> append("\\\"")
                '\b' -> append("\\b")
                '\u000C' -> append("\\f")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> if (ch.code < 0x20) append(String.format(Locale.US, "\\u%04x", ch.code)) else append(ch)
            }
        }
        append('"')
    }

    fun BatchCardItem.toListingExpertInput(): ListingExpertInput = ListingExpertInput(
        name = characterOrPlayer,
        cardSet = cardSet,
        releaseYear = releaseYear.toIntOrNull(),
        cardNumber = cardNumber,
        category = category,
        sportOrGame = sportOrGame,
        condition = condition,
        rarity = rarity,
        variantOrParallel = variant,
        language = language.ifBlank { "English" },
        gradingCompany = gradingCompany.ifBlank { "Raw" },
        gradeScore = gradeScore,
        team = team,
        isRookieOrAuto = isRookieOrAuto,
        estimatedPriceCents = parsedAskingCents(),
        priceConfidence = priceConfidence,
    )

    private fun cleanToken(raw: String): String {
        val noEmoji = emojiOrSymbolRegex.replace(raw, " ")
        val noHype = hypeWordRegex.replace(noEmoji, " ")
        return multiSpaceRegex.replace(noHype, " ").trim()
    }

    private fun joinClean(tokens: List<String>): String =
        multiSpaceRegex.replace(
            tokens.map { it.trim() }.filter { it.isNotBlank() }.joinToString(" "),
            " ",
        ).trim()
}
