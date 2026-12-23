package com.example.data

import android.content.Context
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
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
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
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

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
                .map { snapshot ->
                    snapshot.toObject(UserProfile::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                }
                .catch { error ->
                    unwrapAndLog(error, OperationType.GET, path, userId)
                    throw error
                }
        )
    }

    fun observeCards(userId: String): Flow<List<TradingCard>> = flow {
        val path = "users/$userId/cards"
        emitAll(
            db.collection("users").document(userId).collection("cards")
                .orderBy("updatedAt", Query.Direction.DESCENDING)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(TradingCard::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                }
                .catch { error ->
                    unwrapAndLog(error, OperationType.LIST, path, userId)
                    throw error
                }
        )
    }

    fun observePriceHistory(userId: String, cardId: String): Flow<List<PriceSnapshot>> = flow {
        val path = "users/$userId/cards/$cardId/priceHistory"
        emitAll(
            db.collection("users").document(userId)
                .collection("cards").document(cardId)
                .collection("priceHistory")
                .orderBy("dateKey", Query.Direction.ASCENDING)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(PriceSnapshot::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                }
                .catch { error ->
                    unwrapAndLog(error, OperationType.LIST, path, userId)
                    throw error
                }
        )
    }

    fun observeCrossListings(userId: String): Flow<List<CrossListingRecord>> = flow {
        val path = "users/$userId/crossListings"
        emitAll(
            db.collection("users").document(userId)
                .collection("crossListings")
                .orderBy("updatedAt", Query.Direction.DESCENDING)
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
            val historyCents = if (card.medianPriceCents > 0L) listOf(card.medianPriceCents) else emptyList()
            val historyDates = if (card.medianPriceCents > 0L) listOf(todayKey) else emptyList()

            val safeYear = card.releaseYear.coerceIn(1850L, 2100L)
            val safeCondition = CardCondition.fromLabel(card.condition).label
            val safeTags = card.tags.map { it.trim().lowercase() }.filter { it.isNotBlank() }.distinct().take(15)
            val safePlatforms = card.listedPlatforms.map { it.trim().uppercase() }.filter { it.isNotBlank() }.distinct().take(20)

            val payload = mutableMapOf<String, Any?>(
                "userId" to uid,
                "title" to card.title.trim().take(160).ifBlank { "Trading Card" },
                "characterOrPlayer" to card.characterOrPlayer.trim().take(120).ifBlank { card.title.trim().take(120).ifBlank { "Card" } },
                "cardSet" to card.cardSet.trim().take(120).ifBlank { "Base Set" },
                "releaseYear" to safeYear,
                "cardNumber" to card.cardNumber.trim().take(40).ifBlank { null },
                "condition" to safeCondition,
                "category" to if (card.category == "Sports") "Sports" else "TCG",
                "sportOrGame" to card.sportOrGame.trim().take(60).ifBlank { "Pokemon" },
                "formattedDescription" to card.formattedDescription.trim().take(1200).ifBlank { "${card.characterOrPlayer.trim()} $safeYear ${card.cardSet.trim()}".trim() },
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

            docRef.set(payload).await()

            if (initialValuation != null && initialValuation.medianPriceCents > 0L) {
                writePriceSnapshotInternal(uid, docRef.id, todayKey, initialValuation)
            }

            Result.success(docRef.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docPath)
            Result.failure(e)
        }
    }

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

            if (newValuation != null && newValuation.medianPriceCents > 0L) {
                val todayKey = currentDateKey()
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

                writePriceSnapshotInternal(uid, card.id, todayKey, newValuation)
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

            docRef.update(updates).await()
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
    ): Result<Unit> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/crossListings"
        return try {
            val uid = requireUserId()
            require(card.id.isNotBlank()) { "Card ID must not be blank" }
            val recordId = "${card.id}_${platformCode}".replace(Regex("[^a-zA-Z0-9_\\-]"), "_").take(128)
            val docRef = db.collection("users").document(uid).collection("crossListings").document(recordId)
            docPath = docRef.path

            val safeStatus = status.uppercase().takeIf { it in setOf("LISTED", "EXPORTED", "SYNCED", "ERROR") } ?: "ERROR"
            val safeExternalUrl = externalUrl.trim().take(500).takeIf {
                it.startsWith("https://", ignoreCase = true) || it.startsWith("http://", ignoreCase = true)
            }

            val snap = docRef.get().await()
            if (snap.exists()) {
                val updates = mutableMapOf<String, Any?>(
                    "cardTitle" to card.title.trim().take(160).ifBlank { "Trading Card" },
                    "listedPriceCents" to card.listedPriceCents.coerceIn(0L, 1000000000L),
                    "status" to safeStatus,
                    "externalListingId" to externalListingId.trim().take(160).ifBlank { null },
                    "externalUrl" to safeExternalUrl,
                    "updatedAt" to FieldValue.serverTimestamp(),
                ).filterNonNullValues()
                docRef.update(updates).await()
            } else {
                val payload = mapOf<String, Any?>(
                    "userId" to uid,
                    "cardId" to card.id,
                    "cardTitle" to card.title.trim().take(160).ifBlank { "Trading Card" },
                    "platform" to platformCode.take(40),
                    "externalListingId" to externalListingId.trim().take(160).ifBlank { null },
                    "externalUrl" to safeExternalUrl,
                    "listedPriceCents" to card.listedPriceCents.coerceIn(0L, 1000000000L),
                    "status" to safeStatus,
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp(),
                ).filterNonNullValues()
                docRef.set(payload).await()
            }

            // Also append platform code to card.listedPlatforms if succeeded/listed & not ERROR
            val isSuccessfulStatus = safeStatus != "ERROR"
            val needsPlatformAppend = isSuccessfulStatus && (platformCode !in card.listedPlatforms)
            val newStatus = if (isSuccessfulStatus && card.listingStatus == ListingStatus.DRAFT.name) {
                ListingStatus.ACTIVE
            } else {
                null
            }
            if (needsPlatformAppend || newStatus != null) {
                val updatedPlatforms = (card.listedPlatforms + platformCode).distinct().take(20)
                updateCardPriceAndListings(
                    card = card,
                    updatedPlatforms = if (needsPlatformAppend) updatedPlatforms else null,
                    newStatus = newStatus,
                )
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, docPath)
            Result.failure(e)
        }
    }

    suspend fun deleteCard(cardId: String): Result<Unit> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/cards/$cardId"
        return try {
            val uid = requireUserId()
            require(cardId.isNotBlank()) { "Card ID must not be blank" }
            val docRef = db.collection("users").document(uid).collection("cards").document(cardId)
            docPath = docRef.path
            docRef.delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, docPath)
            Result.failure(e)
        }
    }

    suspend fun getActiveCardsOnce(userId: String): List<TradingCard> {
        val path = "users/$userId/cards"
        return try {
            db.collection("users").document(userId).collection("cards")
                .get()
                .await()
                .toObjects(TradingCard::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.LIST, path)
            throw e
        }
    }

    private suspend fun writePriceSnapshotInternal(
        uid: String,
        cardId: String,
        dateKey: String,
        valuation: MarketValuationResult,
    ) {
        val snapRef = db.collection("users").document(uid)
            .collection("cards").document(cardId)
            .collection("priceHistory").document(dateKey)

        val existingSnap = snapRef.get().await()
        if (existingSnap.exists()) {
            snapRef.update(
                mapOf(
                    "medianPriceCents" to valuation.medianPriceCents,
                    "ebayMedianCents" to valuation.ebayMedianCents,
                    "tcgPlayerMedianCents" to valuation.tcgPlayerMedianCents,
                    "ebaySalesCents" to valuation.ebaySalesCents.take(10),
                    "tcgPlayerSalesCents" to valuation.tcgPlayerSalesCents.take(10),
                    "sourceLabel" to valuation.sourceLabel.take(40),
                )
            ).await()
        } else {
            snapRef.set(
                mapOf(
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
            ).await()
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
        for ((key, value) in this@filterNonNullValues) {
            if (value != null) put(key, value)
        }
    }

    companion object {
        fun currentDateKey(): String =
            SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
    }
}
