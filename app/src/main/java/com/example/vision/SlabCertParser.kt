package com.example.vision

import java.net.URI
import java.util.Locale

enum class SlabGrader(
    val code: String,
    val displayName: String,
    val tag: String,
) {
    PSA("PSA", "PSA", "psa"),
    BGS("BGS", "Beckett (BGS)", "bgs"),
    CGC("CGC", "CGC Cards", "cgc"),
    SGC("SGC", "SGC", "sgc");

    fun verificationUrl(certDigits: String): String {
        val clean = certDigits.filter(Char::isDigit)
        return when (this) {
            PSA -> "https://www.psacard.com/cert/$clean"
            BGS -> "https://www.beckett.com/grading/card-lookup?item_id=$clean&item_type=BGS"
            CGC -> "https://www.cgccards.com/certlookup/$clean/"
            SGC -> "https://www.gosgc.com/cert-code-lookup?code=$clean"
        }
    }
}

data class ParsedSlabCert(
    val grader: SlabGrader,
    val certNumber: String,
    val verifyUrl: String,
    val suggestedSku: String,
    val suggestedTags: List<String>,
    val rawValue: String,
) {
    val displayLabel: String
        get() = "${grader.code} #$certNumber"
}

/**
 * Pure-Kotlin parser for PSA, BGS (Beckett), CGC, and SGC graded slab QR codes, barcodes,
 * and manually entered certification numbers. Produces canonical HTTPS verification links
 * without fabricating card names, grades, or prices.
 */
object SlabCertParser {
    private val psaCertPathRegex = Regex("""^/cert/(\d{5,14})(?:/.*)?$""", RegexOption.IGNORE_CASE)
    private val cgcCertPathRegex = Regex("""^/certlookup/(\d{5,14})(?:/.*)?$""", RegexOption.IGNORE_CASE)
    private val sgcCertPathRegex = Regex("""^/cert-code-lookup/(\d{5,14})(?:/.*)?$""", RegexOption.IGNORE_CASE)
    private val prefixedCertRegex = Regex(
        """^\s*(PSA|BGS|BECKETT|CGC|SGC)[\s#\-:/]*(\d{5,14})\s*$""",
        RegexOption.IGNORE_CASE,
    )
    private val bareDigitsRegex = Regex("""^\d{6,14}$""")
    private val trailingDigitsRegex = Regex("""(?:cert|item_id|code|id)[=:/\s]+(\d{5,14})""", RegexOption.IGNORE_CASE)

    fun parse(
        rawInput: String,
        fallbackGrader: SlabGrader? = null,
    ): ParsedSlabCert? {
        val trimmed = rawInput.trim()
        if (trimmed.isEmpty() || trimmed.length > 512) return null

        // Reject dangerous URL schemes explicitly.
        val lower = trimmed.lowercase(Locale.US)
        if (lower.startsWith("javascript:") ||
            lower.startsWith("data:") ||
            lower.startsWith("file:") ||
            lower.startsWith("content:") ||
            lower.startsWith("intent:")
        ) {
            return null
        }

        // 1. Try URL parsing (with or without scheme for common cert domains).
        val urlCandidate = if (lower.startsWith("http://") || lower.startsWith("https://")) {
            trimmed
        } else if (looksLikeKnownHost(lower)) {
            "https://$trimmed"
        } else {
            null
        }

        if (urlCandidate != null) {
            parseUrl(urlCandidate, rawInput)?.let { return it }
            return null
        }

        // 2. Prefixed slab strings like "PSA 12345678", "BGS-0012345678", "CGC#1234567890".
        prefixedCertRegex.matchEntire(trimmed)?.let { match ->
            val graderToken = match.groupValues[1].uppercase(Locale.US)
            val digits = match.groupValues[2]
            val grader = when (graderToken) {
                "PSA" -> SlabGrader.PSA
                "BGS", "BECKETT" -> SlabGrader.BGS
                "CGC" -> SlabGrader.CGC
                "SGC" -> SlabGrader.SGC
                else -> return null
            }
            return buildResult(grader, digits, trimmed)
        }

        // 3. Key-value barcode payloads (e.g. "cert=12345678").
        if (fallbackGrader != null) {
            trailingDigitsRegex.find(trimmed)?.let { match ->
                return buildResult(fallbackGrader, match.groupValues[1], trimmed)
            }
        }

        // 4. Bare numeric barcode (e.g. Code 128 on PSA/BGS/CGC/SGC label).
        if (bareDigitsRegex.matches(trimmed)) {
            val grader = fallbackGrader ?: return null
            return buildResult(grader, trimmed, trimmed)
        }

        return null
    }

    /**
     * Convenience helper for manual form input where the user has explicitly picked a grader chip.
     */
    fun fromManualEntry(grader: SlabGrader, rawCert: String): ParsedSlabCert? {
        val cleaned = rawCert.trim()
        if (cleaned.isEmpty()) return null
        val parsed = parse(cleaned, fallbackGrader = grader)
        if (parsed != null) return parsed
        val digits = cleaned.filter(Char::isDigit)
        if (digits.length in 5..14 && digits == cleaned.replace(Regex("[\\s-]"), "")) {
            return buildResult(grader, digits, cleaned)
        }
        return null
    }

    /**
     * Merges slab tags into a comma-separated tag input string while avoiding duplicates
     * and keeping the total count within CardSync's Firestore limit of 15 tags.
     */
    fun mergeTags(existingCsv: String, additions: List<String>, maxTags: Int = 15): String {
        val existing = existingCsv.split(",")
            .map { it.trim().lowercase(Locale.US) }
            .filter { it.isNotBlank() }
        val normalizedAdditions = additions
            .map { it.trim().lowercase(Locale.US) }
            .filter { it.isNotBlank() }
        return (existing + normalizedAdditions)
            .distinct()
            .take(maxTags)
            .joinToString(", ")
    }

    private fun parseUrl(candidate: String, original: String): ParsedSlabCert? {
        val uri = runCatching { URI(candidate) }.getOrNull() ?: return null
        val scheme = uri.scheme?.lowercase(Locale.US) ?: return null
        if (scheme != "http" && scheme != "https") return null
        val host = uri.host?.lowercase(Locale.US)?.removePrefix("www.") ?: return null
        val path = uri.rawPath.orEmpty()
        val queryParams = parseQueryParams(uri.rawQuery)

        return when {
            host == "psacard.com" || host.endsWith(".psacard.com") -> {
                val digits = psaCertPathRegex.matchEntire(path)?.groupValues?.get(1)
                    ?: queryParams["certnumber"]?.filter(Char::isDigit)?.takeIf { it.length in 5..14 }
                    ?: return null
                buildResult(SlabGrader.PSA, digits, original.trim())
            }
            host == "beckett.com" || host.endsWith(".beckett.com") -> {
                val digits = queryParams["item_id"]?.filter(Char::isDigit)?.takeIf { it.length in 5..14 }
                    ?: queryParams["cert"]?.filter(Char::isDigit)?.takeIf { it.length in 5..14 }
                    ?: return null
                buildResult(SlabGrader.BGS, digits, original.trim())
            }
            host == "cgccards.com" || host.endsWith(".cgccards.com") ||
                host == "cgccomics.com" || host.endsWith(".cgccomics.com") ||
                host == "cgcgrading.com" || host.endsWith(".cgcgrading.com") -> {
                val digits = cgcCertPathRegex.matchEntire(path)?.groupValues?.get(1)
                    ?: queryParams["certnumber"]?.filter(Char::isDigit)?.takeIf { it.length in 5..14 }
                    ?: return null
                buildResult(SlabGrader.CGC, digits, original.trim())
            }
            host == "gosgc.com" || host.endsWith(".gosgc.com") -> {
                val digits = queryParams["code"]?.filter(Char::isDigit)?.takeIf { it.length in 5..14 }
                    ?: sgcCertPathRegex.matchEntire(path)?.groupValues?.get(1)
                    ?: return null
                buildResult(SlabGrader.SGC, digits, original.trim())
            }
            else -> null
        }
    }

    private fun looksLikeKnownHost(lower: String): Boolean =
        lower.startsWith("psacard.com/") || lower.startsWith("www.psacard.com/") ||
            lower.startsWith("beckett.com/") || lower.startsWith("www.beckett.com/") ||
            lower.startsWith("cgccards.com/") || lower.startsWith("www.cgccards.com/") ||
            lower.startsWith("cgccomics.com/") || lower.startsWith("www.cgccomics.com/") ||
            lower.startsWith("cgcgrading.com/") || lower.startsWith("www.cgcgrading.com/") ||
            lower.startsWith("gosgc.com/") || lower.startsWith("www.gosgc.com/")

    private fun parseQueryParams(rawQuery: String?): Map<String, String> {
        if (rawQuery.isNullOrBlank()) return emptyMap()
        return rawQuery.split("&")
            .mapNotNull { pair ->
                val idx = pair.indexOf('=')
                if (idx <= 0) null
                else pair.substring(0, idx).lowercase(Locale.US) to pair.substring(idx + 1)
            }
            .toMap()
    }

    private fun buildResult(
        grader: SlabGrader,
        certDigits: String,
        rawValue: String,
    ): ParsedSlabCert {
        val cleanDigits = certDigits.filter(Char::isDigit)
        val sku = "${grader.code}-$cleanDigits".take(80)
        val tags = listOf("graded", "slab", grader.tag, "cert-$cleanDigits")
        return ParsedSlabCert(
            grader = grader,
            certNumber = cleanDigits,
            verifyUrl = grader.verificationUrl(cleanDigits),
            suggestedSku = sku,
            suggestedTags = tags,
            rawValue = rawValue,
        )
    }
}
