package com.example.model

import androidx.annotation.Keep
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp
import java.text.NumberFormat
import java.util.Locale

enum class MarketplacePlatform(
    val code: String,
    val displayName: String,
    val subtitle: String,
    val supportsDirectApi: Boolean,
    val supportsSports: Boolean,
    val supportsTcg: Boolean,
    val webUrl: String,
) {
    SHOPIFY("SHOPIFY", "Shopify", "Store Inventory Sync (Direct API)", true, true, true, "https://admin.shopify.com"),
    EBAY("EBAY", "eBay", "Sell Inventory API & Sold Comps", true, true, true, "https://www.ebay.com/sl/sell"),
    TCGPLAYER("TCGPLAYER", "TCGPlayer", "Store Inventory API & Comps", true, false, true, "https://seller.tcgplayer.com"),
    MERCARI("MERCARI", "Mercari", "Direct Listing API", true, true, true, "https://www.mercari.com/sell/"),
    OFFERUP("OFFERUP", "OfferUp", "Local & Shipping", false, true, true, "https://offerup.com/post/"),
    FACEBOOK_MARKETPLACE("FACEBOOK_MARKETPLACE", "FB Marketplace", "Meta Commerce Catalog API", true, true, true, "https://www.facebook.com/marketplace/create/item"),
    WHATNOT("WHATNOT", "Whatnot", "Live & Buy-It-Now", false, true, true, "https://www.whatnot.com/seller"),
    STOCKX("STOCKX", "StockX", "Sealed & Graded Slabs", false, true, true, "https://stockx.com/sell"),
    COMC("COMC", "COMC", "Sports & Non-Sports", false, true, true, "https://www.comc.com"),
    MYSLABS("MYSLABS", "MySlabs", "Graded Card Slabs", false, true, true, "https://www.myslabs.com"),
    CARDMARKET("CARDMARKET", "Cardmarket", "European TCG Exchange", false, false, true, "https://www.cardmarket.com"),
    ALT("ALT", "Alt", "Graded Asset Vault", false, true, true, "https://www.alt.xyz");

    companion object {
        fun fromCode(code: String): MarketplacePlatform? =
            entries.firstOrNull { it.code == code }
    }
}

enum class CardCondition(val label: String) {
    MINT("Mint"),
    NEAR_MINT("Near Mint"),
    LIGHTLY_PLAYED("Lightly Played"),
    MODERATELY_PLAYED("Moderately Played"),
    HEAVILY_PLAYED("Heavily Played"),
    DAMAGED("Damaged");

    companion object {
        fun fromLabel(raw: String?): CardCondition =
            entries.firstOrNull { it.label.equals(raw?.trim(), ignoreCase = true) } ?: NEAR_MINT
    }
}

enum class CardCategory(val label: String) {
    TCG("TCG"),
    SPORTS("Sports");

    companion object {
        fun fromLabel(raw: String?): CardCategory =
            entries.firstOrNull { it.label.equals(raw?.trim(), ignoreCase = true) } ?: TCG
    }
}

enum class ListingStatus {
    DRAFT,
    ACTIVE,
    SOLD;

    companion object {
        fun fromName(raw: String?): ListingStatus =
            entries.firstOrNull { it.name.equals(raw?.trim(), ignoreCase = true) } ?: DRAFT
    }
}

@Keep
@IgnoreExtraProperties
data class UserProfile(
    @DocumentId val id: String = "",
    val userId: String = "",
    val displayName: String = "",
    val shopifyDomain: String = "",
    val dailySyncEnabled: Boolean = true,
    val defaultMarginPercent: Long = 10L,
    @ServerTimestamp val lastGlobalSyncAt: Timestamp? = null,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null,
)

@Keep
@IgnoreExtraProperties
data class TradingCard(
    @DocumentId val id: String = "",
    val userId: String = "",
    val title: String = "",
    val characterOrPlayer: String = "",
    val cardSet: String = "",
    val releaseYear: Long = 2024L,
    val cardNumber: String = "",
    val condition: String = CardCondition.NEAR_MINT.label,
    val category: String = CardCategory.TCG.label,
    val sportOrGame: String = "Pokemon",
    val formattedDescription: String = "",
    val tags: List<String> = emptyList(),
    val sku: String = "",
    val quantity: Long = 1L,
    val costBasisCents: Long = 0L,
    val medianPriceCents: Long = 0L,
    val ebayMedianCents: Long = 0L,
    val tcgPlayerMedianCents: Long = 0L,
    val previousMedianCents: Long = 0L,
    val listedPriceCents: Long = 0L,
    val imageLocalPath: String = "",
    val thumbnailBase64: String = "",
    val shopifyProductId: String = "",
    val listedPlatforms: List<String> = emptyList(),
    val recentHistoryCents: List<Long> = emptyList(),
    val recentHistoryDates: List<String> = emptyList(),
    val listingStatus: String = ListingStatus.DRAFT.name,
    val listingUrl: String = "",
    val cellFormulas: Map<String, String> = emptyMap(),
    val customCells: Map<String, String> = emptyMap(),
    @ServerTimestamp val lastPriceSyncAt: Timestamp? = null,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null,
) {
    fun dailyChangePercent(): Double {
        if (previousMedianCents <= 0L || medianPriceCents <= 0L) return 0.0
        return ((medianPriceCents - previousMedianCents).toDouble() / previousMedianCents.toDouble()) * 100.0
    }

    fun totalHistoryChangePercent(): Double {
        if (recentHistoryCents.size < 2) return dailyChangePercent()
        val first = recentHistoryCents.firstOrNull() ?: return 0.0
        val last = recentHistoryCents.lastOrNull() ?: return 0.0
        if (first <= 0L) return 0.0
        return ((last - first).toDouble() / first.toDouble()) * 100.0
    }
}

@Keep
@IgnoreExtraProperties
data class PriceSnapshot(
    @DocumentId val id: String = "",
    val userId: String = "",
    val cardId: String = "",
    val dateKey: String = "",
    val medianPriceCents: Long = 0L,
    val ebayMedianCents: Long = 0L,
    val tcgPlayerMedianCents: Long = 0L,
    val ebaySalesCents: List<Long> = emptyList(),
    val tcgPlayerSalesCents: List<Long> = emptyList(),
    val sourceLabel: String = "MANUAL_COMPS",
    @ServerTimestamp val createdAt: Timestamp? = null,
)

@Keep
@IgnoreExtraProperties
data class CrossListingRecord(
    @DocumentId val id: String = "",
    val userId: String = "",
    val cardId: String = "",
    val cardTitle: String = "",
    val platform: String = "",
    val externalListingId: String = "",
    val externalUrl: String = "",
    val listedPriceCents: Long = 0L,
    val status: String = "EXPORTED",
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null,
)

data class AiCardAnalysis(
    val characterOrPlayer: String,
    val cardSet: String,
    val releaseYear: Int,
    val cardNumber: String,
    val condition: CardCondition,
    val category: CardCategory,
    val sportOrGame: String,
    val formattedDescription: String,
    val tags: List<String>,
    val estimatedPriceCents: Long = 0L,
    val estimatedLowCents: Long = 0L,
    val estimatedHighCents: Long = 0L,
    val priceConfidence: String = "",
    val listingTitle: String = "",
    val variant: String = "",
    val rarity: String = "",
    val language: String = "English",
    val gradingCompany: String = "Raw",
    val gradeScore: String = "",
    val team: String = "",
    val isRookieOrAuto: Boolean = false,
)

data class MarketValuationResult(
    val medianPriceCents: Long,
    val ebayMedianCents: Long,
    val tcgPlayerMedianCents: Long,
    val ebaySalesCents: List<Long>,
    val tcgPlayerSalesCents: List<Long>,
    val sourceLabel: String,
    val statusMessage: String,
)

fun formatUsdCents(cents: Long): String {
    val formatter = NumberFormat.getCurrencyInstance(Locale.US)
    return formatter.format(cents / 100.0)
}

fun buildStandardDescription(
    characterOrPlayer: String,
    cardSet: String,
    releaseYear: Int,
    condition: String,
): String {
    val namePart = characterOrPlayer.trim().ifBlank { "Trading Card" }
    val setPart = cardSet.trim().ifBlank { "Base Set" }
    val condPart = condition.trim().ifBlank { "Near Mint" }
    return "$namePart $releaseYear $setPart edition in $condPart condition"
}

enum class SheetColumnFormat(val code: String, val label: String) {
    TEXT("TEXT", "Text"),
    NUMBER("NUMBER", "Number"),
    CURRENCY("CURRENCY", "Currency ($)"),
    PERCENT("PERCENT", "Percent (%)"),
    URL("URL", "Link URL");

    companion object {
        fun fromCode(raw: String?): SheetColumnFormat =
            entries.firstOrNull { it.code.equals(raw?.trim(), ignoreCase = true) } ?: TEXT
    }
}

data class SheetColumnSpec(
    val id: String,
    val label: String,
    val widthDp: Int = 130,
    val format: SheetColumnFormat = SheetColumnFormat.TEXT,
) {
    fun encode(): String {
        val safeId = id.replace("|", "_").trim().take(32)
        val safeLabel = label.replace("|", "/").trim().take(40)
        val safeWidth = widthDp.coerceIn(72, 360)
        return "$safeId|$safeLabel|$safeWidth|${format.code}"
    }

    companion object {
        fun decode(raw: String): SheetColumnSpec? {
            val parts = raw.split("|")
            if (parts.size < 2) return null
            val id = parts[0].trim().take(32)
            val label = parts[1].trim().take(40)
            if (id.isBlank() || label.isBlank()) return null
            val width = parts.getOrNull(2)?.toIntOrNull()?.coerceIn(72, 360) ?: 130
            val format = SheetColumnFormat.fromCode(parts.getOrNull(3))
            return SheetColumnSpec(id = id, label = label, widthDp = width, format = format)
        }
    }
}

@Keep
@IgnoreExtraProperties
data class SheetWorkspaceConfig(
    @DocumentId val id: String = "",
    val userId: String = "",
    val customColumns: List<String> = emptyList(),
    val namedVariables: Map<String, String> = DEFAULT_VARIABLES,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null,
) {
    fun parsedCustomColumns(): List<SheetColumnSpec> =
        customColumns.mapNotNull { SheetColumnSpec.decode(it) }.distinctBy { it.id }.take(20)

    fun effectiveVariables(): Map<String, String> =
        DEFAULT_VARIABLES + namedVariables

    companion object {
        const val DEFAULT_DOC_ID = "default"
        val DEFAULT_VARIABLES: Map<String, String> = linkedMapOf(
            "FEE_RATE" to "0.1325",
            "SHIPPING" to "1.25",
            "TAX_RATE" to "0.08",
            "TARGET_MARKUP" to "1.15",
            "TCG_FEE_RATE" to "0.1025",
            "MERCARI_FEE_RATE" to "0.10",
            "PAYMENT_FIXED" to "0.30",
        )
    }
}

enum class LinkedUrlStatus(val label: String) {
    UNCHECKED("Unchecked"),
    SYNCED("Synced"),
    ERROR("Error");

    companion object {
        fun fromName(raw: String?): LinkedUrlStatus =
            entries.firstOrNull { it.name.equals(raw?.trim(), ignoreCase = true) } ?: UNCHECKED
    }
}

@Keep
@IgnoreExtraProperties
data class LinkedInventoryUrl(
    @DocumentId val id: String = "",
    val userId: String = "",
    val label: String = "",
    val url: String = "",
    val platformHint: String = "Custom",
    val notes: String = "",
    val linkedCardId: String = "",
    val trackedQuantity: Long = 0L,
    val trackedPriceCents: Long = 0L,
    val lastStatus: String = LinkedUrlStatus.UNCHECKED.name,
    val lastSummary: String = "",
    @ServerTimestamp val lastCheckedAt: Timestamp? = null,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null,
)

enum class PhotoCloudProvider(
    val code: String,
    val displayName: String,
    val defaultAlbum: String,
) {
    GOOGLE_PHOTOS("GOOGLE_PHOTOS", "Google Photos", "CardSync Studio"),
    DEVICE_PHOTOS("DEVICE_PHOTOS", "Device Photos", "Pictures/CardSync"),
    ICLOUD_PHOTOS("ICLOUD_PHOTOS", "iCloud Photos", "CardSync Studio"),
    ONEDRIVE_PHOTOS("ONEDRIVE_PHOTOS", "OneDrive Photos", "Pictures/CardSync");

    companion object {
        fun fromCode(raw: String?): PhotoCloudProvider =
            entries.firstOrNull { it.code.equals(raw?.trim(), ignoreCase = true) } ?: DEVICE_PHOTOS
    }
}

enum class PhotoAssetDirection(val code: String, val label: String) {
    IMPORTED("IMPORTED", "Imported"),
    UPLOADED("UPLOADED", "Stored"),
    BIDIRECTIONAL("BIDIRECTIONAL", "Synced");

    companion object {
        fun fromCode(raw: String?): PhotoAssetDirection =
            entries.firstOrNull { it.code.equals(raw?.trim(), ignoreCase = true) } ?: IMPORTED
    }
}

@Keep
@IgnoreExtraProperties
data class PhotoCloudAsset(
    @DocumentId val id: String = "",
    val userId: String = "",
    val provider: String = PhotoCloudProvider.DEVICE_PHOTOS.code,
    val direction: String = PhotoAssetDirection.UPLOADED.code,
    val fileName: String = "",
    val cardId: String = "",
    val cardTitle: String = "",
    val remoteItemId: String = "",
    val remoteUrl: String = "",
    val albumName: String = "",
    val localPath: String = "",
    val mimeType: String = "image/png",
    val width: Long = 0L,
    val height: Long = 0L,
    val sizeBytes: Long = 0L,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null,
)


