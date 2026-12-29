package com.example.network

import com.example.export.CsvAndShareExporter
import com.example.export.ImportedWorkbookData
import com.example.util.SafeFileReader
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.ByteArrayOutputStream
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.URI
import java.util.Locale
import java.util.concurrent.TimeUnit

private const val MAX_RESPONSE_BYTES = 1024 * 1024 // 1 MB
private const val MAX_REDIRECTS = 3

sealed interface UrlSyncResult {
    data class CsvFeed(
        val imported: ImportedWorkbookData,
        val summary: String,
    ) : UrlSyncResult

    data class PageSnapshot(
        val title: String?,
        val priceCents: Long?,
        val quantityHint: Long?,
        val summary: String,
    ) : UrlSyncResult
}

/**
 * Validates and inspects public HTTP/HTTPS storefront, marketplace, and published Google Sheets
 * CSV URLs to track inventory status or import spreadsheet rows into CardSync.
 */
class UrlInventorySyncService {

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(12, TimeUnit.SECONDS)
            .followRedirects(false)
            .followSslRedirects(false)
            .build()
    }

    suspend fun fetchAndInspect(rawUrl: String, userId: String): Result<UrlSyncResult> = withContext(Dispatchers.IO) {
        runCatching {
            val validated = validatePublicHttpUrl(rawUrl).getOrThrow()
            val sheetCsv = normalizeGoogleSheetsCsvUrl(validated)
            val targetUrl = sheetCsv ?: validated

            val (contentType, bodyText, statusCode) = executeSafeGet(targetUrl)
            if (statusCode !in 200..299) {
                throw IllegalStateException("Server returned HTTP $statusCode.")
            }

            val looksCsv = sheetCsv != null ||
                contentType.contains("text/csv", ignoreCase = true) ||
                contentType.contains("text/tab-separated-values", ignoreCase = true) ||
                targetUrl.substringBefore('?').endsWith(".csv", ignoreCase = true)

            if (looksCsv && !bodyText.trimStart().startsWith("<!DOCTYPE html", ignoreCase = true)) {
                val imported = CsvAndShareExporter.parseCsvToWorkbook(bodyText, userId)
                return@runCatching UrlSyncResult.CsvFeed(
                    imported = imported,
                    summary = "Synced CSV • ${imported.cards.size} card row(s) detected",
                )
            }

            val title = extractHtmlTitle(bodyText)
            val priceCents = extractPriceCents(bodyText)
            val qtyHint = extractAvailabilityQtyHint(bodyText)
            val summaryParts = buildList {
                add("HTTP $statusCode")
                if (!title.isNullOrBlank()) add(title.take(70))
                if (priceCents != null && priceCents > 0L) {
                    add(String.format(Locale.US, "$%.2f", priceCents / 100.0))
                }
                if (qtyHint != null) {
                    add(if (qtyHint > 0L) "In stock" else "Out of stock")
                }
            }
            UrlSyncResult.PageSnapshot(
                title = title,
                priceCents = priceCents,
                quantityHint = qtyHint,
                summary = summaryParts.joinToString(" • ").take(240),
            )
        }.onFailure { if (it is CancellationException) throw it }
    }

    private fun executeSafeGet(initialUrl: String): Triple<String, String, Int> {
        var currentUrl = initialUrl
        repeat(MAX_REDIRECTS + 1) { hop ->
            val validated = validatePublicHttpUrl(currentUrl).getOrThrow()
            val host = URI(validated).host ?: throw SecurityException("URL has no host.")
            if (!resolveAndVerifyPublicHost(host)) {
                throw SecurityException("Blocked private or local network address.")
            }
            val request = Request.Builder()
                .url(validated)
                .header("User-Agent", "CardSync-InventoryTracker/1.0")
                .header("Accept", "text/csv,text/html,application/xhtml+xml;q=0.9,*/*;q=0.8")
                .get()
                .build()
            client.newCall(request).execute().use { resp ->
                if (resp.code in 300..399) {
                    val location = resp.header("Location")
                        ?: throw IllegalStateException("Redirect missing Location header.")
                    if (hop == MAX_REDIRECTS) throw IllegalStateException("Too many redirects.")
                    currentUrl = URI(validated).resolve(location).toString()
                    return@repeat
                }
                val contentType = resp.header("Content-Type").orEmpty()
                val bodyBytes = resp.body?.byteStream()?.use { stream ->
                    val out = ByteArrayOutputStream()
                    val buf = ByteArray(8192)
                    var total = 0
                    while (total < MAX_RESPONSE_BYTES) {
                        val n = stream.read(buf, 0, minOf(buf.size, MAX_RESPONSE_BYTES - total))
                        if (n < 0) break
                        if (n == 0) continue
                        out.write(buf, 0, n)
                        total += n
                    }
                    out.toByteArray()
                } ?: ByteArray(0)
                return Triple(contentType, SafeFileReader.decodeTextBytes(bodyBytes), resp.code)
            }
        }
        throw IllegalStateException("Too many redirects.")
    }

    companion object {
        private val GSHEET_REGEX = Regex(
            "^https?://docs\\.google\\.com/spreadsheets/d/([a-zA-Z0-9_\\-]+)(?:/[^?#]*)?(?:\\?([^#]*))?(?:#(.*))?$",
            RegexOption.IGNORE_CASE,
        )
        private val GID_REGEX = Regex("(?:^|[&#?])gid=([0-9]+)")
        private val OG_TITLE_REGEX = Regex("""<meta[^>]+property=["']og:title["'][^>]+content=["']([^"']{1,200})["']""", RegexOption.IGNORE_CASE)
        private val TITLE_TAG_REGEX = Regex("""<title[^>]*>([^<]{1,200})</title>""", RegexOption.IGNORE_CASE)
        private val META_PRICE_REGEX = Regex("""<meta[^>]+(?:property|name)=["'](?:product:price:amount|og:price:amount|price)["'][^>]+content=["']\$?([0-9]+(?:\.[0-9]{1,2})?)["']""", RegexOption.IGNORE_CASE)
        private val JSONLD_PRICE_REGEX = Regex(""""price"\s*:\s*"?([0-9]+(?:\.[0-9]{1,2})?)"?""", RegexOption.IGNORE_CASE)
        private val OUT_OF_STOCK_REGEX = Regex("""OutOfStock|SoldOut|"availability"\s*:\s*"[^"]*out""", RegexOption.IGNORE_CASE)
        private val IN_STOCK_REGEX = Regex("""InStock|"availability"\s*:\s*"[^"]*in.?stock""", RegexOption.IGNORE_CASE)

        fun validatePublicHttpUrl(rawUrl: String): Result<String> = runCatching {
            val trimmed = rawUrl.trim()
            require(trimmed.length in 8..600) { "Enter a valid URL (8–600 characters)." }
            val uri = URI(trimmed)
            val scheme = uri.scheme?.lowercase(Locale.US)
            require(scheme == "https" || scheme == "http") { "Only http:// and https:// URLs are allowed." }
            require(uri.userInfo.isNullOrBlank()) { "Embedded credentials in URLs are not allowed." }
            val host = uri.host?.lowercase(Locale.US)?.trimEnd('.')
                ?: throw IllegalArgumentException("URL must include a domain name.")
            require(host.isNotBlank()) { "URL must include a domain name." }
            require(host != "localhost" && !host.endsWith(".localhost") && !host.endsWith(".local") && !host.endsWith(".internal")) {
                "Local or private network addresses are not allowed."
            }
            if (isIpLiteral(host)) {
                val addr = InetAddress.getByName(host)
                require(isPublicInetAddress(addr)) { "Private or local IP addresses are not allowed." }
            }
            trimmed
        }

        fun resolveAndVerifyPublicHost(host: String): Boolean = runCatching {
            val addrs = InetAddress.getAllByName(host)
            addrs.isNotEmpty() && addrs.all { isPublicInetAddress(it) }
        }.getOrDefault(false)

        fun isPublicInetAddress(addr: InetAddress): Boolean {
            if (addr.isAnyLocalAddress || addr.isLoopbackAddress || addr.isLinkLocalAddress ||
                addr.isSiteLocalAddress || addr.isMulticastAddress
            ) return false
            val bytes = addr.address
            if (addr is Inet4Address && bytes.size == 4) {
                val b0 = bytes[0].toInt() and 0xFF
                val b1 = bytes[1].toInt() and 0xFF
                if (b0 == 0 || b0 == 10 || b0 == 127) return false
                if (b0 == 100 && b1 in 64..127) return false // CGNAT 100.64.0.0/10
                if (b0 == 169 && b1 == 254) return false
                if (b0 == 172 && b1 in 16..31) return false
                if (b0 == 192 && b1 == 168) return false
                if (b0 == 198 && (b1 == 18 || b1 == 19)) return false
            }
            if (addr is Inet6Address && bytes.size == 16) {
                val first = bytes[0].toInt() and 0xFF
                if ((first and 0xFE) == 0xFC) return false // fc00::/7 unique local
            }
            return true
        }

        private fun isIpLiteral(host: String): Boolean {
            val clean = host.removePrefix("[").removeSuffix("]")
            return clean.all { it.isDigit() || it == '.' } || clean.contains(':')
        }

        fun normalizeGoogleSheetsCsvUrl(rawUrl: String): String? {
            val trimmed = rawUrl.trim()
            if (trimmed.contains("docs.google.com/spreadsheets/d/e/", ignoreCase = true) &&
                trimmed.contains("output=csv", ignoreCase = true)
            ) return trimmed
            val match = GSHEET_REGEX.matchEntire(trimmed) ?: return null
            val sheetId = match.groupValues[1]
            if (sheetId.equals("e", ignoreCase = true)) return null
            val queryAndFrag = "${match.groupValues[2]}&${match.groupValues[3]}"
            val gid = GID_REGEX.find(queryAndFrag)?.groupValues?.getOrNull(1) ?: "0"
            return "https://docs.google.com/spreadsheets/d/$sheetId/export?format=csv&gid=$gid"
        }

        fun detectPlatformHint(rawUrl: String): String {
            val host = runCatching { URI(rawUrl.trim()).host.orEmpty().lowercase(Locale.US) }.getOrDefault("")
            return when {
                "docs.google.com" in host -> "Google Sheets"
                "ebay." in host -> "eBay"
                "tcgplayer." in host -> "TCGPlayer"
                "shopify" in host || "myshopify" in host -> "Shopify"
                "mercari." in host -> "Mercari"
                "facebook." in host -> "FB Marketplace"
                "whatnot." in host -> "Whatnot"
                "stockx." in host -> "StockX"
                "comc." in host -> "COMC"
                "cardmarket." in host -> "Cardmarket"
                "offerup." in host -> "OfferUp"
                host.isNotBlank() -> host.removePrefix("www.").substringBefore('.').replaceFirstChar { it.titlecase(Locale.US) }.take(32)
                else -> "Custom"
            }
        }

        private fun extractHtmlTitle(html: String): String? {
            val raw = OG_TITLE_REGEX.find(html)?.groupValues?.getOrNull(1)
                ?: TITLE_TAG_REGEX.find(html)?.groupValues?.getOrNull(1)
                ?: return null
            return raw.replace("&amp;", "&").replace("&quot;", "\"").replace("&#39;", "'")
                .replace(Regex("\\s+"), " ").trim().takeIf { it.isNotBlank() }
        }

        private fun extractPriceCents(html: String): Long? {
            val raw = META_PRICE_REGEX.find(html)?.groupValues?.getOrNull(1)
                ?: JSONLD_PRICE_REGEX.find(html)?.groupValues?.getOrNull(1)
                ?: return null
            return raw.toDoubleOrNull()?.let { Math.round(it * 100.0) }?.takeIf { it in 1L..1_000_000_000L }
        }

        private fun extractAvailabilityQtyHint(html: String): Long? = when {
            OUT_OF_STOCK_REGEX.containsMatchIn(html) -> 0L
            IN_STOCK_REGEX.containsMatchIn(html) -> 1L
            else -> null
        }
    }
}
