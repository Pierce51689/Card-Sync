package com.example.data

import com.example.firebase.OperationType
import com.example.firebase.handleFirestoreError
import com.example.model.CardCategory
import com.example.model.CardCondition
import com.example.model.LinkedInventoryUrl
import com.example.model.LinkedUrlStatus
import com.example.model.ListingStatus
import com.example.model.SheetWorkspaceConfig
import com.example.model.TradingCard
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldPath
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await

data class LinkedUrlsWindow(
    val urls: List<LinkedInventoryUrl> = emptyList(),
    val lastSnapshot: DocumentSnapshot? = null,
    val hasMore: Boolean = false,
)

/**
 * Firestore repository for spreadsheet inline edits, workspace config (custom columns & named
 * formula variables), and tracked external storefront / Google Sheets URLs.
 */
class SpreadsheetRepository(
    private val db: FirebaseFirestore,
    private val auth: FirebaseAuth = Firebase.auth,
) {
    private fun requireUserId(): String =
        auth.currentUser?.uid
            ?: throw IllegalStateException("User must be signed in with Google before accessing Firestore.")

    fun observeSheetConfig(userId: String): Flow<SheetWorkspaceConfig> = flow {
        val path = "users/$userId/sheetConfig/${SheetWorkspaceConfig.DEFAULT_DOC_ID}"
        emitAll(
            db.collection("users").document(userId)
                .collection("sheetConfig").document(SheetWorkspaceConfig.DEFAULT_DOC_ID)
                .snapshots()
                .map { snap ->
                    snap.toObject(
                        SheetWorkspaceConfig::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE,
                    ) ?: SheetWorkspaceConfig(
                        id = SheetWorkspaceConfig.DEFAULT_DOC_ID,
                        userId = userId,
                    )
                }
                .catch { error ->
                    unwrapAndLog(error, OperationType.GET, path, userId)
                    throw error
                }
        )
    }

    fun observeLinkedUrlsWindow(
        userId: String,
        limit: Long = DEFAULT_LINKED_URLS_LIMIT,
    ): Flow<LinkedUrlsWindow> = flow {
        val path = "users/$userId/linkedUrls"
        val boundedLimit = limit.coerceIn(1L, MAX_QUERY_LIMIT)
        emitAll(
            db.collection("users").document(userId)
                .collection("linkedUrls")
                .orderBy("updatedAt", Query.Direction.DESCENDING)
                .orderBy(FieldPath.documentId(), Query.Direction.DESCENDING)
                .limit(boundedLimit)
                .snapshots()
                .map { snap ->
                    val docs = snap.documents
                    LinkedUrlsWindow(
                        urls = snap.toObjects(
                            LinkedInventoryUrl::class.java,
                            DocumentSnapshot.ServerTimestampBehavior.ESTIMATE,
                        ),
                        lastSnapshot = docs.lastOrNull(),
                        hasMore = docs.size.toLong() >= boundedLimit,
                    )
                }
                .catch { error ->
                    unwrapAndLog(error, OperationType.LIST, path, userId)
                    throw error
                }
        )
    }

    fun observeLinkedUrls(
        userId: String,
        limit: Long = DEFAULT_LINKED_URLS_LIMIT,
    ): Flow<List<LinkedInventoryUrl>> = observeLinkedUrlsWindow(userId, limit).map { it.urls }

    suspend fun fetchMoreLinkedUrls(
        userId: String,
        afterSnapshot: DocumentSnapshot,
        pageSize: Long = 50L,
    ): Result<LinkedUrlsWindow> {
        val path = "users/$userId/linkedUrls"
        val boundedLimit = pageSize.coerceIn(1L, MAX_QUERY_LIMIT)
        return try {
            val snap = db.collection("users").document(userId)
                .collection("linkedUrls")
                .orderBy("updatedAt", Query.Direction.DESCENDING)
                .orderBy(FieldPath.documentId(), Query.Direction.DESCENDING)
                .startAfter(afterSnapshot)
                .limit(boundedLimit)
                .get()
                .await()
            val docs = snap.documents
            Result.success(
                LinkedUrlsWindow(
                    urls = snap.toObjects(
                        LinkedInventoryUrl::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE,
                    ),
                    lastSnapshot = docs.lastOrNull(),
                    hasMore = docs.size.toLong() >= boundedLimit,
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.LIST, path)
            Result.failure(e)
        }
    }

    suspend fun saveSheetConfig(
        customColumns: List<String>,
        namedVariables: Map<String, String>,
    ): Result<Unit> {
        var path = "users/${auth.currentUser?.uid ?: "unauthenticated"}/sheetConfig/${SheetWorkspaceConfig.DEFAULT_DOC_ID}"
        return try {
            val uid = requireUserId()
            val docRef = db.collection("users").document(uid)
                .collection("sheetConfig").document(SheetWorkspaceConfig.DEFAULT_DOC_ID)
            path = docRef.path

            val safeCols = customColumns
                .map { it.trim().take(120) }
                .filter { it.isNotBlank() }
                .distinct()
                .take(20)
            val safeVars = namedVariables.entries
                .map { (k, v) ->
                    k.trim().uppercase().replace(Regex("[^A-Z0-9_]"), "_").take(32) to v.trim().take(160)
                }
                .filter { (k, v) -> k.isNotBlank() && v.isNotBlank() && k.first().isLetter() }
                .take(40)
                .toMap()

            val snap = docRef.get().await()
            if (snap.exists()) {
                docRef.update(
                    mapOf(
                        "customColumns" to safeCols,
                        "namedVariables" to safeVars,
                        "updatedAt" to FieldValue.serverTimestamp(),
                    )
                ).await()
            } else {
                docRef.set(
                    mapOf(
                        "userId" to uid,
                        "customColumns" to safeCols,
                        "namedVariables" to safeVars,
                        "createdAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp(),
                    )
                ).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    suspend fun upsertLinkedUrlsBatch(items: List<LinkedInventoryUrl>): Result<Int> {
        val validItems = items.mapNotNull { item ->
            val cleanUrl = item.url.trim().take(600)
            if (cleanUrl.length >= 8 && isHttpOrHttps(cleanUrl)) item else null
        }
        if (validItems.isEmpty()) return Result.success(0)
        var path = "users/${auth.currentUser?.uid ?: "unauthenticated"}/linkedUrls"
        return try {
            val uid = requireUserId()
            val colRef = db.collection("users").document(uid).collection("linkedUrls")
            path = colRef.path
            validItems.chunked(450).forEach { chunk ->
                val batch = db.batch()
                chunk.forEach { item ->
                    val cleanUrl = item.url.trim().take(600)
                    val cleanLabel = item.label.trim().take(100).ifBlank { "Linked Inventory" }
                    val cleanHint = item.platformHint.trim().take(40).ifBlank { "Custom" }
                    val cleanStatus = LinkedUrlStatus.fromName(item.lastStatus).name
                    if (item.id.isNotBlank()) {
                        val docRef = colRef.document(item.id)
                        val updates = mutableMapOf<String, Any?>(
                            "label" to cleanLabel,
                            "url" to cleanUrl,
                            "platformHint" to cleanHint,
                            "notes" to item.notes.trim().take(400),
                            "linkedCardId" to item.linkedCardId.trim().take(128).ifBlank { null },
                            "trackedQuantity" to item.trackedQuantity.coerceIn(0L, 1_000_000L),
                            "trackedPriceCents" to item.trackedPriceCents.coerceIn(0L, 1_000_000_000L),
                            "lastStatus" to cleanStatus,
                            "lastSummary" to item.lastSummary.trim().take(240),
                            "updatedAt" to FieldValue.serverTimestamp(),
                        ).filterNonNullValues()
                        batch.update(docRef, updates)
                    } else {
                        val docRef = colRef.document()
                        val payload = mutableMapOf<String, Any?>(
                            "userId" to uid,
                            "label" to cleanLabel,
                            "url" to cleanUrl,
                            "platformHint" to cleanHint,
                            "notes" to item.notes.trim().take(400).ifBlank { null },
                            "linkedCardId" to item.linkedCardId.trim().take(128).ifBlank { null },
                            "trackedQuantity" to item.trackedQuantity.coerceIn(0L, 1_000_000L),
                            "trackedPriceCents" to item.trackedPriceCents.coerceIn(0L, 1_000_000_000L),
                            "lastStatus" to cleanStatus,
                            "lastSummary" to item.lastSummary.trim().take(240).ifBlank { null },
                            "createdAt" to FieldValue.serverTimestamp(),
                            "updatedAt" to FieldValue.serverTimestamp(),
                        ).filterNonNullValues()
                        batch.set(docRef, payload)
                    }
                }
                batch.commit().await()
            }
            Result.success(validItems.size)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    suspend fun updateCardSpreadsheetFields(
        card: TradingCard,
        title: String? = null,
        characterOrPlayer: String? = null,
        cardSet: String? = null,
        releaseYear: Long? = null,
        cardNumber: String? = null,
        condition: String? = null,
        category: String? = null,
        sportOrGame: String? = null,
        formattedDescription: String? = null,
        tags: List<String>? = null,
        sku: String? = null,
        quantity: Long? = null,
        costBasisCents: Long? = null,
        medianPriceCents: Long? = null,
        listedPriceCents: Long? = null,
        imageLocalPath: String? = null,
        thumbnailBase64: String? = null,
        listingStatus: String? = null,
        listingUrl: String? = null,
        cellFormulas: Map<String, String>? = null,
        customCells: Map<String, String>? = null,
    ): Result<Unit> {
        var path = "users/${auth.currentUser?.uid ?: "unauthenticated"}/cards/${card.id}"
        return try {
            val uid = requireUserId()
            require(card.id.isNotBlank()) { "Card ID is required." }
            val docRef = db.collection("users").document(uid).collection("cards").document(card.id)
            path = docRef.path

            val updates = mutableMapOf<String, Any>(
                "updatedAt" to FieldValue.serverTimestamp(),
            )
            title?.let { updates["title"] = it.trim().take(160).ifBlank { "Trading Card" } }
            characterOrPlayer?.let { updates["characterOrPlayer"] = it.trim().take(120).ifBlank { "Card" } }
            cardSet?.let { updates["cardSet"] = it.trim().take(120).ifBlank { "Base Set" } }
            releaseYear?.let { updates["releaseYear"] = it.coerceIn(1850L, 2100L) }
            cardNumber?.let { updates["cardNumber"] = it.trim().take(40) }
            condition?.let { updates["condition"] = CardCondition.fromLabel(it).label }
            category?.let { updates["category"] = CardCategory.fromLabel(it).label }
            sportOrGame?.let { updates["sportOrGame"] = it.trim().take(60).ifBlank { "Pokemon" } }
            formattedDescription?.let {
                updates["formattedDescription"] = it.trim().take(1200).ifBlank {
                    "${characterOrPlayer ?: card.characterOrPlayer} ${releaseYear ?: card.releaseYear} ${cardSet ?: card.cardSet}".trim()
                        .ifBlank { "Trading Card" }
                }
            }
            tags?.let { list ->
                updates["tags"] = list.map { it.trim().lowercase() }.filter { it.isNotBlank() }.distinct().take(15)
            }
            sku?.let { updates["sku"] = it.trim().take(80) }
            quantity?.let { updates["quantity"] = it.coerceIn(0L, 100_000L) }
            costBasisCents?.let { updates["costBasisCents"] = it.coerceIn(0L, 1_000_000_000L) }
            medianPriceCents?.let { updates["medianPriceCents"] = it.coerceIn(0L, 1_000_000_000L) }
            listedPriceCents?.let { updates["listedPriceCents"] = it.coerceIn(0L, 1_000_000_000L) }
            imageLocalPath?.let { updates["imageLocalPath"] = it.trim().take(500) }
            thumbnailBase64?.let { updates["thumbnailBase64"] = it.trim().take(58_000) }
            listingStatus?.let { updates["listingStatus"] = ListingStatus.fromName(it).name }
            listingUrl?.let { raw ->
                val trimmed = raw.trim().take(600)
                if (trimmed.isEmpty() || isHttpOrHttps(trimmed)) {
                    updates["listingUrl"] = trimmed
                } else {
                    throw IllegalArgumentException("URL must start with http:// or https://")
                }
            }
            cellFormulas?.let { map ->
                updates["cellFormulas"] = map.entries
                    .filter { it.key.isNotBlank() && it.value.isNotBlank() }
                    .take(30)
                    .associate { it.key.trim().take(40) to it.value.trim().take(500) }
            }
            customCells?.let { map ->
                updates["customCells"] = map.entries
                    .filter { it.key.isNotBlank() && it.value.isNotBlank() }
                    .take(30)
                    .associate { it.key.trim().take(40) to it.value.trim().take(500) }
            }

            if (updates.size > 1) {
                docRef.update(updates).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun upsertLinkedUrl(item: LinkedInventoryUrl): Result<String> {
        var path = "users/${auth.currentUser?.uid ?: "unauthenticated"}/linkedUrls"
        return try {
            val uid = requireUserId()
            val cleanUrl = item.url.trim().take(600)
            require(cleanUrl.length >= 8 && isHttpOrHttps(cleanUrl)) {
                "Enter a valid http:// or https:// URL."
            }
            val cleanLabel = item.label.trim().take(100).ifBlank { "Linked Inventory" }
            val cleanHint = item.platformHint.trim().take(40).ifBlank { "Custom" }
            val cleanStatus = LinkedUrlStatus.fromName(item.lastStatus).name
            val colRef = db.collection("users").document(uid).collection("linkedUrls")

            if (item.id.isNotBlank()) {
                val docRef = colRef.document(item.id)
                path = docRef.path
                val updates = mutableMapOf<String, Any?>(
                    "label" to cleanLabel,
                    "url" to cleanUrl,
                    "platformHint" to cleanHint,
                    "notes" to item.notes.trim().take(400),
                    "linkedCardId" to item.linkedCardId.trim().take(128).ifBlank { null },
                    "trackedQuantity" to item.trackedQuantity.coerceIn(0L, 1_000_000L),
                    "trackedPriceCents" to item.trackedPriceCents.coerceIn(0L, 1_000_000_000L),
                    "lastStatus" to cleanStatus,
                    "lastSummary" to item.lastSummary.trim().take(240),
                    "updatedAt" to FieldValue.serverTimestamp(),
                ).filterNonNullValues()
                docRef.update(updates).await()
                Result.success(item.id)
            } else {
                val docRef = colRef.document()
                path = docRef.path
                val payload = mutableMapOf<String, Any?>(
                    "userId" to uid,
                    "label" to cleanLabel,
                    "url" to cleanUrl,
                    "platformHint" to cleanHint,
                    "notes" to item.notes.trim().take(400).ifBlank { null },
                    "linkedCardId" to item.linkedCardId.trim().take(128).ifBlank { null },
                    "trackedQuantity" to item.trackedQuantity.coerceIn(0L, 1_000_000L),
                    "trackedPriceCents" to item.trackedPriceCents.coerceIn(0L, 1_000_000_000L),
                    "lastStatus" to cleanStatus,
                    "lastSummary" to item.lastSummary.trim().take(240).ifBlank { null },
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp(),
                ).filterNonNullValues()
                docRef.set(payload).await()
                Result.success(docRef.id)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    suspend fun recordLinkedUrlCheck(
        linkId: String,
        status: LinkedUrlStatus,
        summary: String,
        detectedPriceCents: Long? = null,
        detectedQuantity: Long? = null,
        detectedLabel: String? = null,
    ): Result<Unit> {
        var path = "users/${auth.currentUser?.uid ?: "unauthenticated"}/linkedUrls/$linkId"
        return try {
            val uid = requireUserId()
            require(linkId.isNotBlank())
            val docRef = db.collection("users").document(uid).collection("linkedUrls").document(linkId)
            path = docRef.path
            val updates = mutableMapOf<String, Any>(
                "lastStatus" to status.name,
                "lastSummary" to summary.trim().take(240),
                "lastCheckedAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp(),
            )
            detectedPriceCents?.let { updates["trackedPriceCents"] = it.coerceIn(0L, 1_000_000_000L) }
            detectedQuantity?.let { updates["trackedQuantity"] = it.coerceIn(0L, 1_000_000L) }
            detectedLabel?.trim()?.take(100)?.takeIf { it.isNotBlank() }?.let { updates["label"] = it }
            docRef.update(updates).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun deleteLinkedUrl(linkId: String): Result<Unit> {
        var path = "users/${auth.currentUser?.uid ?: "unauthenticated"}/linkedUrls/$linkId"
        return try {
            val uid = requireUserId()
            require(linkId.isNotBlank())
            val docRef = db.collection("users").document(uid).collection("linkedUrls").document(linkId)
            path = docRef.path
            docRef.delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, path)
            Result.failure(e)
        }
    }

    private fun unwrapAndLog(error: Throwable, op: OperationType, path: String, expectedUid: String) {
        val firestoreError = generateSequence(error) { it.cause }
            .filterIsInstance<FirebaseFirestoreException>()
            .firstOrNull()
        if (firestoreError == null && error is CancellationException) throw error
        val exceptionToLog = firestoreError ?: (error as? Exception)
        if (exceptionToLog != null && auth.currentUser?.uid == expectedUid) {
            handleFirestoreError(exceptionToLog, op, path)
        }
    }

    private fun Map<String, Any?>.filterNonNullValues(): Map<String, Any> = buildMap {
        for ((k, v) in this@filterNonNullValues) {
            if (v != null) put(k, v)
        }
    }

    companion object {
        const val DEFAULT_LINKED_URLS_LIMIT = 100L
        private const val MAX_QUERY_LIMIT = 200L

        fun isHttpOrHttps(url: String): Boolean =
            url.startsWith("https://", ignoreCase = true) || url.startsWith("http://", ignoreCase = true)
    }
}
