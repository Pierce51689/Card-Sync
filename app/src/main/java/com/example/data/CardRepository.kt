package com.example.data

import android.content.Context
import android.util.Log
import com.example.R
import com.example.firebase.OperationType
import com.example.firebase.handleFirestoreError
import com.example.model.CardCondition
import com.example.model.CrossListingRecord
import com.example.model.ListingStatus
import com.example.model.MarketValuationResult
import com.example.model.PriceSnapshot
import com.example.model.TradingCard
import com.example.model.UserProfile
import com.google.firebase.Firebase
import com.google.firebase.Timestamp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.AggregateSource
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldPath
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.WriteBatch
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class CardsWindow(
    val cards: List<TradingCard> = emptyList(),
    val lastSnapshot: DocumentSnapshot? = null,
    val hasMore: Boolean = false,
)

data class CrossListingWriteEntry(
    val platformCode: String,
    val status: String,
    val externalListingId: String = "",
    val externalUrl: String = "",
)

class CardRepository(
    private val db: FirebaseFirestore,
    private val auth: FirebaseAuth = Firebase.auth,
) {
    constructor(context: Context) : this(
        FirebaseFirestore.getInstance(
            context.applicationContext.getString(R.string.firestore_database_id)
        )
    )

    private fun requireUserId(): String {
        return auth.currentUser?.uid
            ?: throw IllegalStateException("User must be signed in with Google before accessing Firestore.")
    }

    fun observeUserProfile(userId: String): Flow<UserProfile?> = flow {
        val path = "users/$userId"
        emitAll(
            db.collection("users").document(userId)
                .snapshots()
                .map { snapshot -> parseUserProfile(snapshot) }
                .catch { error ->
                    unwrapAndLog(error, OperationType.GET, path, userId)
                    throw error
                }
        )
    }

    private fun parseUserProfile(snapshot: DocumentSnapshot): UserProfile? {
        if (!snapshot.exists()) return null
        return try {
            snapshot.toObject(UserProfile::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
        } catch (e: RuntimeException) {
            val raw = snapshot.getData(DocumentSnapshot.ServerTimestampBehavior.ESTIMATE) ?: return null
            runCatching {
                Log.w("CardRepository", "Coerced legacy UserProfile field on users/${snapshot.id}: ${e.message}")
            }
            mapUserProfileFromData(snapshot.id, raw)
        }
    }

    /**
     * Observes the newest [limit] inventory cards so initial load and listener reconnects never
     * download an unbounded collection. Use [fetchMoreCards] for older cursor pages.
     */
    fun observeCardsWindow(
        userId: String,
        limit: Long = DEFAULT_CARDS_PAGE_SIZE,
    ): Flow<CardsWindow> = flow {
        val path = "users/$userId/cards"
        val boundedLimit = limit.coerceIn(1L, MAX_QUERY_LIMIT)
        emitAll(
            db.collection("users").document(userId).collection("cards")
                .orderBy("updatedAt", Query.Direction.DESCENDING)
                .orderBy(FieldPath.documentId(), Query.Direction.DESCENDING)
                .limit(boundedLimit)
                .snapshots()
                .map { snapshot ->
                    val docs = snapshot.documents
                    val items = snapshot.toObjects(
                        TradingCard::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE,
                    )
                    CardsWindow(
                        cards = items,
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

    fun observeCards(
        userId: String,
        limit: Long = DEFAULT_CARDS_PAGE_SIZE,
    ): Flow<List<TradingCard>> = observeCardsWindow(userId, limit).map { it.cards }

    suspend fun fetchMoreCards(
        userId: String,
        afterSnapshot: DocumentSnapshot,
        pageSize: Long = DEFAULT_CARDS_SUBPAGE_SIZE,
    ): Result<CardsWindow> {
        val path = "users/$userId/cards"
        val boundedLimit = pageSize.coerceIn(1L, MAX_QUERY_LIMIT)
        return try {
            val snap = db.collection("users").document(userId).collection("cards")
                .orderBy("updatedAt", Query.Direction.DESCENDING)
                .orderBy(FieldPath.documentId(), Query.Direction.DESCENDING)
                .startAfter(afterSnapshot)
                .limit(boundedLimit)
                .get()
                .await()
            val docs = snap.documents
            val items = snap.toObjects(
                TradingCard::class.java,
                DocumentSnapshot.ServerTimestampBehavior.ESTIMATE,
            )
            Result.success(
                CardsWindow(
                    cards = items,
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

    /**
     * Reads only the server-side document count for the user's inventory so the UI can show
     * the true total card count without downloading every document.
     */
    suspend fun fetchCardCount(userId: String): Result<Long> {
        val path = "users/$userId/cards"
        return try {
            val count = db.collection("users").document(userId).collection("cards")
                .count()
                .get(AggregateSource.SERVER)
                .await()
                .count
            Result.success(count)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.LIST, path)
            Result.failure(e)
        }
    }

    /**
     * Reads only the newest [limit] price snapshots (reversed to chronological order for charts).
     */
    fun observePriceHistory(
        userId: String,
        cardId: String,
        limit: Long = DEFAULT_PRICE_HISTORY_LIMIT,
    ): Flow<List<PriceSnapshot>> = flow {
        val path = "users/$userId/cards/$cardId/priceHistory"
        val boundedLimit = limit.coerceIn(1L, MAX_QUERY_LIMIT)
        emitAll(
            db.collection("users").document(userId)
                .collection("cards").document(cardId)
                .collection("priceHistory")
                .orderBy("dateKey", Query.Direction.DESCENDING)
                .limit(boundedLimit)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        PriceSnapshot::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE,
                    ).reversed()
                }
                .catch { error ->
                    unwrapAndLog(error, OperationType.LIST, path, userId)
                    throw error
                }
        )
    }

    /**
     * Bounds the cross-listings listener to the most recent [limit] updates.
     */
    fun observeCrossListings(
        userId: String,
        limit: Long = DEFAULT_CROSS_LISTINGS_LIMIT,
    ): Flow<List<CrossListingRecord>> = flow {
        val path = "users/$userId/crossListings"
        val boundedLimit = limit.coerceIn(1L, MAX_QUERY_LIMIT)
        emitAll(
            db.collection("users").document(userId)
                .collection("crossListings")
                .orderBy("updatedAt", Query.Direction.DESCENDING)
                .orderBy(FieldPath.documentId(), Query.Direction.DESCENDING)
                .limit(boundedLimit)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(CrossListingRecord::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                }
                .catch { error ->
                    unwrapAndLog(error, OperationType.LIST, path, userId)
                    throw error
                }
        )
    }

    /**
     * Scopes cross-listing observations to a single selected card (backed by composite index
     * `(cardId ASC, updatedAt DESC, __name__ DESC)`).
     */
    fun observeCrossListingsForCard(
        userId: String,
        cardId: String,
        limit: Long = 25L,
    ): Flow<List<CrossListingRecord>> = flow {
        val path = "users/$userId/crossListings"
        val boundedLimit = limit.coerceIn(1L, MAX_QUERY_LIMIT)
        emitAll(
            db.collection("users").document(userId)
                .collection("crossListings")
                .whereEqualTo("cardId", cardId)
                .orderBy("updatedAt", Query.Direction.DESCENDING)
                .orderBy(FieldPath.documentId(), Query.Direction.DESCENDING)
                .limit(boundedLimit)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(CrossListingRecord::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                }
                .catch { error ->
                    unwrapAndLog(error, OperationType.LIST, path, userId)
                    throw error
                }
        )
    }

    suspend fun ensureUserProfile(displayName: String): Result<Unit> {
        val uid = auth.currentUser?.uid
            ?: return Result.failure(IllegalStateException("Not authenticated"))
        val path = "users/$uid"
        return try {
            val docRef = db.collection("users").document(uid)
            val snap = docRef.get().await()
            if (!snap.exists()) {
                val payload = mapOf(
                    "userId" to uid,
                    "displayName" to displayName.take(100).ifBlank { "Collector" },
                    "dailySyncEnabled" to true,
                    "defaultMarginPercent" to 10L,
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp(),
                )
                docRef.set(payload).await()
            } else {
                val rawSync = snap.get("dailySyncEnabled")
                if (rawSync !is Boolean) {
                    val coerced = coerceLegacyBoolean(rawSync, defaultValue = true)
                    try {
                        docRef.update(
                            mapOf(
                                "dailySyncEnabled" to coerced,
                                "updatedAt" to FieldValue.serverTimestamp(),
                            )
                        ).await()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        runCatching {
                            Log.w("CardRepository", "Unable to repair legacy dailySyncEnabled field on $path", e)
                        }
                    }
                }
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    suspend fun updateDailySyncPreference(enabled: Boolean): Result<Unit> {
        val uid = auth.currentUser?.uid ?: return Result.failure(IllegalStateException("Not authenticated"))
        val path = "users/$uid"
        return try {
            val docRef = db.collection("users").document(uid)
            val snap = docRef.get().await()
            if (!snap.exists()) {
                docRef.set(
                    mapOf(
                        "userId" to uid,
                        "displayName" to "Collector",
                        "dailySyncEnabled" to enabled,
                        "defaultMarginPercent" to 10L,
                        "createdAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp(),
                    )
                ).await()
            } else {
                docRef.update(
                    mapOf(
                        "dailySyncEnabled" to enabled,
                        "updatedAt" to FieldValue.serverTimestamp(),
                    )
                ).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    /**
     * Atomically creates the [TradingCard] document and its initial [PriceSnapshot] in a single
     * [WriteBatch] (no extra pre-read required).
     */
    suspend fun addCard(
        card: TradingCard,
        initialValuation: MarketValuationResult? = null,
    ): Result<String> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/cards"
        return try {
            val uid = requireUserId()
            val colRef = db.collection("users").document(uid).collection("cards")
            val docRef = colRef.document()
            docPath = docRef.path

            val todayKey = currentDateKey()
            val payload = buildCardCreatePayload(uid, card, todayKey)
            val batch = db.batch()
            batch.set(docRef, payload)

            if (initialValuation != null && initialValuation.medianPriceCents > 0L) {
                val snapRef = docRef.collection("priceHistory").document(todayKey)
                batch.set(snapRef, buildPriceSnapshotCreatePayload(uid, docRef.id, todayKey, initialValuation))
            }

            batch.commit().await()
            Result.success(docRef.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docPath)
            Result.failure(e)
        }
    }

    /**
     * Batches imported or bulk cards into chunked [WriteBatch] commits (max 450 ops per batch)
     * to minimize round-trips and keep bulk CSV/XLSX imports atomic per chunk.
     */
    suspend fun addCardsBatch(cards: List<TradingCard>): Result<List<String>> {
        if (cards.isEmpty()) return Result.success(emptyList())
        var path = "users/${auth.currentUser?.uid ?: "unauthenticated"}/cards"
        return try {
            val uid = requireUserId()
            val colRef = db.collection("users").document(uid).collection("cards")
            path = colRef.path
            val todayKey = currentDateKey()
            val createdIds = mutableListOf<String>()

            cards.chunked(MAX_BATCH_OPS).forEach { chunk ->
                val batch = db.batch()
                chunk.forEach { card ->
                    val docRef = colRef.document()
                    createdIds.add(docRef.id)
                    batch.set(docRef, buildCardCreatePayload(uid, card, todayKey))
                }
                batch.commit().await()
            }
            Result.success(createdIds)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        }
    }

    /**
     * Atomically updates the card document and its daily [PriceSnapshot]. Uses a Firestore
     * transaction when upserting today's snapshot to prevent concurrent create/update races.
     */
    suspend fun updateCardPriceAndListings(
        card: TradingCard,
        newValuation: MarketValuationResult? = null,
        updatedPlatforms: List<String>? = null,
        newListedPriceCents: Long? = null,
        newStatus: ListingStatus? = null,
        newTags: List<String>? = null,
    ): Result<Unit> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/cards/${card.id}"
        return try {
            val uid = requireUserId()
            require(card.id.isNotBlank()) { "Card ID required for update" }
            val docRef = db.collection("users").document(uid).collection("cards").document(card.id)
            docPath = docRef.path

            val updates = mutableMapOf<String, Any>(
                "updatedAt" to FieldValue.serverTimestamp(),
            )
            val todayKey = currentDateKey()
            val hasValuation = newValuation != null && newValuation.medianPriceCents > 0L

            if (hasValuation) {
                val existingHistory = card.recentHistoryCents.toMutableList()
                val existingDates = card.recentHistoryDates.toMutableList()
                val todayIndex = existingDates.indexOf(todayKey)
                if (todayIndex >= 0 && todayIndex < existingHistory.size) {
                    existingHistory[todayIndex] = newValuation.medianPriceCents
                } else {
                    existingDates.add(todayKey)
                    existingHistory.add(newValuation.medianPriceCents)
                    while (existingDates.size > 30) existingDates.removeAt(0)
                    while (existingHistory.size > 30) existingHistory.removeAt(0)
                }

                updates["previousMedianCents"] = card.medianPriceCents.coerceAtLeast(0L)
                updates["medianPriceCents"] = newValuation.medianPriceCents
                updates["ebayMedianCents"] = newValuation.ebayMedianCents
                updates["tcgPlayerMedianCents"] = newValuation.tcgPlayerMedianCents
                updates["recentHistoryCents"] = existingHistory
                updates["recentHistoryDates"] = existingDates
                updates["lastPriceSyncAt"] = FieldValue.serverTimestamp()
                if (newListedPriceCents == null && card.listedPriceCents == 0L) {
                    updates["listedPriceCents"] = newValuation.medianPriceCents
                }
            }

            if (updatedPlatforms != null) {
                updates["listedPlatforms"] = updatedPlatforms.distinct().take(20)
            }
            if (newListedPriceCents != null) {
                updates["listedPriceCents"] = newListedPriceCents.coerceIn(0L, 1000000000L)
            }
            if (newStatus != null) {
                updates["listingStatus"] = newStatus.name
            }
            if (newTags != null) {
                updates["tags"] = newTags.map { it.trim().lowercase() }.filter { it.isNotBlank() }.distinct().take(15)
            }

            if (hasValuation) {
                val snapRef = docRef.collection("priceHistory").document(todayKey)
                db.runTransaction { tx ->
                    val exists = tx.get(snapRef).exists()
                    tx.update(docRef, updates)
                    if (exists) {
                        tx.update(snapRef, buildPriceSnapshotUpdatePayload(newValuation))
                    } else {
                        tx.set(snapRef, buildPriceSnapshotCreatePayload(uid, card.id, todayKey, newValuation))
                    }
                    null
                }.await()
            } else {
                docRef.update(updates).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun recordCrossListing(
        card: TradingCard,
        platformCode: String,
        status: String,
        externalListingId: String = "",
        externalUrl: String = "",
    ): Result<Unit> = recordCrossListingsBatch(
        card = card,
        entries = listOf(
            CrossListingWriteEntry(
                platformCode = platformCode,
                status = status,
                externalListingId = externalListingId,
                externalUrl = externalUrl,
            )
        ),
    )

    /**
     * Records multiple marketplace cross-listing outcomes for a single [card] inside a single
     * Firestore transaction that reads only the exact deterministic document IDs being written
     * (avoiding unrelated cross-listing reads and create/update race conditions).
     */
    suspend fun recordCrossListingsBatch(
        card: TradingCard,
        entries: List<CrossListingWriteEntry>,
    ): Result<Unit> {
        if (entries.isEmpty()) return Result.success(Unit)
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/crossListings"
        return try {
            val uid = requireUserId()
            require(card.id.isNotBlank()) { "Card ID must not be blank" }
            val crossCol = db.collection("users").document(uid).collection("crossListings")
            val cardRef = db.collection("users").document(uid).collection("cards").document(card.id)
            docPath = crossCol.path

            val dedupedEntries = entries
                .associateBy { entry ->
                    "${card.id}_${entry.platformCode}"
                        .replace(Regex("[^a-zA-Z0-9_\\-]"), "_")
                        .take(128)
                }
                .entries
                .take(MAX_CROSS_LISTINGS_PER_CARD.toInt())

            val successfulPlatforms = dedupedEntries.mapNotNull { (_, entry) ->
                val safeStatus = entry.status.uppercase()
                    .takeIf { it in setOf("LISTED", "EXPORTED", "SYNCED", "ERROR") }
                    ?: "ERROR"
                if (safeStatus != "ERROR") entry.platformCode else null
            }
            val mergedPlatforms = (card.listedPlatforms + successfulPlatforms).distinct().take(20)
            val needsPlatformAppend = successfulPlatforms.isNotEmpty() && mergedPlatforms != card.listedPlatforms
            val promoteActive = successfulPlatforms.isNotEmpty() && card.listingStatus == ListingStatus.DRAFT.name

            db.runTransaction { tx ->
                // Read all target docs before performing any writes in the transaction.
                val existsMap = dedupedEntries.associate { (recordId, _) ->
                    val docRef = crossCol.document(recordId)
                    recordId to tx.get(docRef).exists()
                }

                dedupedEntries.forEach { (recordId, entry) ->
                    val docRef = crossCol.document(recordId)
                    val safeStatus = entry.status.uppercase()
                        .takeIf { it in setOf("LISTED", "EXPORTED", "SYNCED", "ERROR") }
                        ?: "ERROR"
                    val safeExternalUrl = entry.externalUrl.trim().take(500).takeIf {
                        it.startsWith("https://", ignoreCase = true) || it.startsWith("http://", ignoreCase = true)
                    }

                    if (existsMap[recordId] == true) {
                        val updates = mutableMapOf<String, Any?>(
                            "cardTitle" to card.title.trim().take(160).ifBlank { "Trading Card" },
                            "listedPriceCents" to card.listedPriceCents.coerceIn(0L, 1000000000L),
                            "status" to safeStatus,
                            "externalListingId" to entry.externalListingId.trim().take(160).ifBlank { null },
                            "externalUrl" to safeExternalUrl,
                            "updatedAt" to FieldValue.serverTimestamp(),
                        ).filterNonNullValues()
                        tx.update(docRef, updates)
                    } else {
                        val payload = mapOf<String, Any?>(
                            "userId" to uid,
                            "cardId" to card.id,
                            "cardTitle" to card.title.trim().take(160).ifBlank { "Trading Card" },
                            "platform" to entry.platformCode.take(40),
                            "externalListingId" to entry.externalListingId.trim().take(160).ifBlank { null },
                            "externalUrl" to safeExternalUrl,
                            "listedPriceCents" to card.listedPriceCents.coerceIn(0L, 1000000000L),
                            "status" to safeStatus,
                            "createdAt" to FieldValue.serverTimestamp(),
                            "updatedAt" to FieldValue.serverTimestamp(),
                        ).filterNonNullValues()
                        tx.set(docRef, payload)
                    }
                }

                if (needsPlatformAppend || promoteActive) {
                    val cardUpdates = mutableMapOf<String, Any>(
                        "updatedAt" to FieldValue.serverTimestamp(),
                    )
                    if (needsPlatformAppend) cardUpdates["listedPlatforms"] = mergedPlatforms
                    if (promoteActive) cardUpdates["listingStatus"] = ListingStatus.ACTIVE.name
                    tx.update(cardRef, cardUpdates)
                }
                null
            }.await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, docPath)
            Result.failure(e)
        }
    }

    /**
     * Atomically deletes the card together with its `/priceHistory` subcollection and matching
     * `/crossListings` records so deleting a card leaves zero orphaned documents.
     */
    suspend fun deleteCard(cardId: String): Result<Unit> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/cards/$cardId"
        return try {
            val uid = requireUserId()
            require(cardId.isNotBlank()) { "Card ID must not be blank" }
            val userRef = db.collection("users").document(uid)
            val cardRef = userRef.collection("cards").document(cardId)
            docPath = cardRef.path

            // Drain subcollections in bounded pages so deletions never run unbounded reads.
            while (true) {
                val page = cardRef.collection("priceHistory")
                    .limit(MAX_QUERY_LIMIT)
                    .get()
                    .await()
                    .documents
                if (page.isEmpty()) break
                val ops: List<(WriteBatch) -> Unit> = page.map { doc -> { b: WriteBatch -> b.delete(doc.reference) } }
                commitOperationsInBatches(ops)
                if (page.size.toLong() < MAX_QUERY_LIMIT) break
            }

            while (true) {
                val page = userRef.collection("crossListings")
                    .whereEqualTo("cardId", cardId)
                    .limit(MAX_QUERY_LIMIT)
                    .get()
                    .await()
                    .documents
                if (page.isEmpty()) break
                val ops: List<(WriteBatch) -> Unit> = page.map { doc -> { b: WriteBatch -> b.delete(doc.reference) } }
                commitOperationsInBatches(ops)
                if (page.size.toLong() < MAX_QUERY_LIMIT) break
            }

            // Delete the parent card last so a partial network failure leaves it visible for retry.
            cardRef.delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, docPath)
            Result.failure(e)
        }
    }

    /**
     * Paginated query scoped strictly to non-SOLD cards (`DRAFT` or `ACTIVE`), backed by the
     * composite index `(listingStatus ASC, updatedAt DESC)` so `DailyPriceSyncWorker` never downloads
     * sold inventory.
     */
    suspend fun getActiveCardsOnce(
        userId: String,
        pageSize: Long = DEFAULT_CARDS_SUBPAGE_SIZE,
    ): List<TradingCard> {
        val path = "users/$userId/cards"
        val boundedPageSize = pageSize.coerceIn(1L, MAX_QUERY_LIMIT)
        return try {
            val colRef = db.collection("users").document(userId).collection("cards")
            val activeStatuses = listOf(ListingStatus.DRAFT.name, ListingStatus.ACTIVE.name)
            val collected = mutableListOf<TradingCard>()
            var cursor: DocumentSnapshot? = null

            do {
                var query = colRef
                    .whereIn("listingStatus", activeStatuses)
                    .orderBy("updatedAt", Query.Direction.DESCENDING)
                    .orderBy(FieldPath.documentId(), Query.Direction.DESCENDING)
                    .limit(boundedPageSize)
                if (cursor != null) {
                    query = query.startAfter(cursor)
                }
                val snap = query.get().await()
                collected.addAll(
                    snap.toObjects(TradingCard::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                )
                cursor = snap.documents.lastOrNull()
            } while (snap.documents.size.toLong() >= boundedPageSize && cursor != null)

            collected
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.LIST, path)
            throw e
        }
    }

    private suspend fun commitOperationsInBatches(operations: List<(WriteBatch) -> Unit>) {
        operations.chunked(MAX_BATCH_OPS).forEach { chunk ->
            val batch = db.batch()
            chunk.forEach { applyOp -> applyOp(batch) }
            batch.commit().await()
        }
    }

    private fun buildCardCreatePayload(
        uid: String,
        card: TradingCard,
        todayKey: String,
    ): Map<String, Any> {
        val historyCents = if (card.medianPriceCents > 0L) listOf(card.medianPriceCents) else emptyList()
        val historyDates = if (card.medianPriceCents > 0L) listOf(todayKey) else emptyList()

        val safeYear = card.releaseYear.coerceIn(1850L, 2100L)
        val safeCondition = CardCondition.fromLabel(card.condition).label
        val safeTags = card.tags.map { it.trim().lowercase() }.filter { it.isNotBlank() }.distinct().take(15)
        val safePlatforms = card.listedPlatforms.map { it.trim().uppercase() }.filter { it.isNotBlank() }.distinct().take(20)

        return mutableMapOf<String, Any?>(
            "userId" to uid,
            "title" to card.title.trim().take(160).ifBlank { "Trading Card" },
            "characterOrPlayer" to card.characterOrPlayer.trim().take(120).ifBlank { card.title.trim().take(120).ifBlank { "Card" } },
            "cardSet" to card.cardSet.trim().take(120).ifBlank { "Base Set" },
            "releaseYear" to safeYear,
            "cardNumber" to card.cardNumber.trim().take(40).ifBlank { null },
            "condition" to safeCondition,
            "category" to if (card.category == "Sports") "Sports" else "TCG",
            "sportOrGame" to card.sportOrGame.trim().take(60).ifBlank { "Pokemon" },
            "formattedDescription" to card.formattedDescription.trim().take(1200).ifBlank {
                "${card.characterOrPlayer.trim()} $safeYear ${card.cardSet.trim()}".trim().ifBlank { "Trading Card" }
            },
            "tags" to safeTags,
            "sku" to card.sku.take(80).ifBlank { null },
            "quantity" to card.quantity.coerceIn(0L, 100000L),
            "costBasisCents" to card.costBasisCents.coerceIn(0L, 1000000000L),
            "medianPriceCents" to card.medianPriceCents.coerceIn(0L, 1000000000L),
            "ebayMedianCents" to card.ebayMedianCents.coerceIn(0L, 1000000000L),
            "tcgPlayerMedianCents" to card.tcgPlayerMedianCents.coerceIn(0L, 1000000000L),
            "previousMedianCents" to card.previousMedianCents.coerceIn(0L, 1000000000L),
            "listedPriceCents" to card.listedPriceCents.coerceIn(0L, 1000000000L),
            "imageLocalPath" to card.imageLocalPath.take(500).ifBlank { null },
            "thumbnailBase64" to card.thumbnailBase64.take(58000).ifBlank { null },
            "shopifyProductId" to card.shopifyProductId.take(120).ifBlank { null },
            "listedPlatforms" to safePlatforms,
            "recentHistoryCents" to historyCents,
            "recentHistoryDates" to historyDates,
            "listingStatus" to ListingStatus.fromName(card.listingStatus).name,
            "listingUrl" to card.listingUrl.trim().take(600).takeIf {
                it.startsWith("https://", ignoreCase = true) || it.startsWith("http://", ignoreCase = true)
            },
            "cellFormulas" to card.cellFormulas.entries
                .filter { it.key.isNotBlank() && it.value.isNotBlank() }
                .take(30)
                .associate { it.key.trim().take(40) to it.value.trim().take(500) }
                .takeIf { it.isNotEmpty() },
            "customCells" to card.customCells.entries
                .filter { it.key.isNotBlank() && it.value.isNotBlank() }
                .take(30)
                .associate { it.key.trim().take(40) to it.value.trim().take(500) }
                .takeIf { it.isNotEmpty() },
            "lastPriceSyncAt" to FieldValue.serverTimestamp(),
            "createdAt" to FieldValue.serverTimestamp(),
            "updatedAt" to FieldValue.serverTimestamp(),
        ).filterNonNullValues()
    }

    private fun buildPriceSnapshotCreatePayload(
        uid: String,
        cardId: String,
        dateKey: String,
        valuation: MarketValuationResult,
    ): Map<String, Any> = mapOf(
        "userId" to uid,
        "cardId" to cardId,
        "dateKey" to dateKey,
        "medianPriceCents" to valuation.medianPriceCents,
        "ebayMedianCents" to valuation.ebayMedianCents,
        "tcgPlayerMedianCents" to valuation.tcgPlayerMedianCents,
        "ebaySalesCents" to valuation.ebaySalesCents.take(10),
        "tcgPlayerSalesCents" to valuation.tcgPlayerSalesCents.take(10),
        "sourceLabel" to valuation.sourceLabel.take(40),
        "createdAt" to FieldValue.serverTimestamp(),
    )

    private fun buildPriceSnapshotUpdatePayload(
        valuation: MarketValuationResult,
    ): Map<String, Any> = mapOf(
        "medianPriceCents" to valuation.medianPriceCents,
        "ebayMedianCents" to valuation.ebayMedianCents,
        "tcgPlayerMedianCents" to valuation.tcgPlayerMedianCents,
        "ebaySalesCents" to valuation.ebaySalesCents.take(10),
        "tcgPlayerSalesCents" to valuation.tcgPlayerSalesCents.take(10),
        "sourceLabel" to valuation.sourceLabel.take(40),
    )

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
        for ((key, value) in this@filterNonNullValues) {
            if (value != null) put(key, value)
        }
    }

    companion object {
        const val DEFAULT_CARDS_PAGE_SIZE = 60L
        const val DEFAULT_CARDS_SUBPAGE_SIZE = 50L
        const val DEFAULT_PRICE_HISTORY_LIMIT = 90L
        const val DEFAULT_CROSS_LISTINGS_LIMIT = 100L
        private const val MAX_QUERY_LIMIT = 200L
        private const val MAX_CROSS_LISTINGS_PER_CARD = 20L
        private const val MAX_BATCH_OPS = 450

        fun currentDateKey(): String =
            SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())

        internal fun coerceLegacyBoolean(raw: Any?, defaultValue: Boolean): Boolean = when (raw) {
            is Boolean -> raw
            is String -> when (raw.trim().lowercase(Locale.US)) {
                "true", "1", "yes", "on" -> true
                "false", "0", "no", "off" -> false
                else -> defaultValue
            }
            is Number -> raw.toDouble() != 0.0
            else -> defaultValue
        }

        internal fun mapUserProfileFromData(id: String, data: Map<String, Any?>): UserProfile =
            UserProfile(
                id = id,
                userId = (data["userId"] as? String).orEmpty(),
                displayName = (data["displayName"] as? String).orEmpty(),
                shopifyDomain = (data["shopifyDomain"] as? String).orEmpty(),
                dailySyncEnabled = coerceLegacyBoolean(data["dailySyncEnabled"], defaultValue = true),
                defaultMarginPercent = (data["defaultMarginPercent"] as? Number)?.toLong()
                    ?: (data["defaultMarginPercent"] as? String)?.trim()?.toLongOrNull()
                    ?: 10L,
                lastGlobalSyncAt = data["lastGlobalSyncAt"] as? Timestamp,
                createdAt = data["createdAt"] as? Timestamp,
                updatedAt = data["updatedAt"] as? Timestamp,
            )
    }
}
