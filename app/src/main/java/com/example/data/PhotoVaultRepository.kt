package com.example.data

import com.example.firebase.OperationType
import com.example.firebase.handleFirestoreError
import com.example.model.PhotoAssetDirection
import com.example.model.PhotoCloudAsset
import com.example.model.PhotoCloudProvider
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

data class PhotoAssetsWindow(
    val assets: List<PhotoCloudAsset> = emptyList(),
    val lastSnapshot: DocumentSnapshot? = null,
    val hasMore: Boolean = false,
)

/**
 * Paginated Firestore repository for user-scoped photo sync metadata across
 * Google Photos, Device Photos, iCloud Photos, and OneDrive Photos.
 */
class PhotoVaultRepository(
    private val db: FirebaseFirestore,
    private val auth: FirebaseAuth = Firebase.auth,
) {
    private fun requireUserId(): String =
        auth.currentUser?.uid
            ?: throw IllegalStateException("User must be signed in with Google before accessing Firestore.")

    fun observePhotoAssets(
        userId: String,
        provider: PhotoCloudProvider? = null,
        limit: Long = DEFAULT_PAGE_SIZE,
    ): Flow<PhotoAssetsWindow> = flow {
        val path = "users/$userId/photoAssets"
        val boundedLimit = limit.coerceIn(1L, 200L)
        val col = db.collection("users").document(userId).collection("photoAssets")
        val query = if (provider != null) {
            col.whereEqualTo("provider", provider.code)
                .orderBy("updatedAt", Query.Direction.DESCENDING)
                .orderBy(FieldPath.documentId(), Query.Direction.DESCENDING)
                .limit(boundedLimit)
        } else {
            col.orderBy("updatedAt", Query.Direction.DESCENDING)
                .orderBy(FieldPath.documentId(), Query.Direction.DESCENDING)
                .limit(boundedLimit)
        }

        emitAll(
            query.snapshots()
                .map { snapshot ->
                    val docs = snapshot.documents
                    PhotoAssetsWindow(
                        assets = snapshot.toObjects(
                            PhotoCloudAsset::class.java,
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

    suspend fun fetchMorePhotoAssets(
        userId: String,
        provider: PhotoCloudProvider? = null,
        afterSnapshot: DocumentSnapshot,
        pageSize: Long = 50L,
    ): Result<PhotoAssetsWindow> {
        val path = "users/$userId/photoAssets"
        val boundedLimit = pageSize.coerceIn(1L, 200L)
        return try {
            val col = db.collection("users").document(userId).collection("photoAssets")
            var query = if (provider != null) {
                col.whereEqualTo("provider", provider.code)
                    .orderBy("updatedAt", Query.Direction.DESCENDING)
                    .orderBy(FieldPath.documentId(), Query.Direction.DESCENDING)
            } else {
                col.orderBy("updatedAt", Query.Direction.DESCENDING)
                    .orderBy(FieldPath.documentId(), Query.Direction.DESCENDING)
            }
            query = query.startAfter(afterSnapshot).limit(boundedLimit)
            val snap = query.get().await()
            val docs = snap.documents
            Result.success(
                PhotoAssetsWindow(
                    assets = snap.toObjects(
                        PhotoCloudAsset::class.java,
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

    suspend fun recordPhotoAssetsBatch(assets: List<PhotoCloudAsset>): Result<List<String>> {
        if (assets.isEmpty()) return Result.success(emptyList())
        var path = "users/${auth.currentUser?.uid ?: "unauthenticated"}/photoAssets"
        return try {
            val uid = requireUserId()
            val colRef = db.collection("users").document(uid).collection("photoAssets")
            path = colRef.path
            val ids = mutableListOf<String>()
            assets.chunked(450).forEach { chunk ->
                val batch = db.batch()
                chunk.forEach { asset ->
                    val docRef = colRef.document()
                    ids.add(docRef.id)
                    batch.set(docRef, buildCreatePayload(uid, asset))
                }
                batch.commit().await()
            }
            Result.success(ids)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        }
    }

    suspend fun deletePhotoAsset(assetId: String): Result<Unit> {
        var path = "users/${auth.currentUser?.uid ?: "unauthenticated"}/photoAssets/$assetId"
        return try {
            val uid = requireUserId()
            require(assetId.isNotBlank()) { "Asset ID must not be blank." }
            val docRef = db.collection("users").document(uid).collection("photoAssets").document(assetId)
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

    private fun buildCreatePayload(uid: String, asset: PhotoCloudAsset): Map<String, Any> {
        val safeProvider = PhotoCloudProvider.fromCode(asset.provider).code
        val safeDirection = PhotoAssetDirection.fromCode(asset.direction).code
        val safeUrl = asset.remoteUrl.trim().take(1200).takeIf {
            it.isEmpty() || it.startsWith("https://", ignoreCase = true) || it.startsWith("http://", ignoreCase = true)
        }
        return buildMap<String, Any> {
            put("userId", uid)
            put("provider", safeProvider)
            put("direction", safeDirection)
            put("fileName", asset.fileName.trim().take(180).ifBlank { "card_photo.png" })
            asset.cardId.trim().take(128).takeIf { it.isNotBlank() }?.let { put("cardId", it) }
            asset.cardTitle.trim().take(160).takeIf { it.isNotBlank() }?.let { put("cardTitle", it) }
            asset.remoteItemId.trim().take(240).takeIf { it.isNotBlank() }?.let { put("remoteItemId", it) }
            safeUrl?.let { put("remoteUrl", it) }
            asset.albumName.trim().take(120).takeIf { it.isNotBlank() }?.let { put("albumName", it) }
            asset.localPath.trim().take(500).takeIf { it.isNotBlank() }?.let { put("localPath", it) }
            put("mimeType", asset.mimeType.trim().take(60).ifBlank { "image/png" })
            put("width", asset.width.coerceIn(0L, 30000L))
            put("height", asset.height.coerceIn(0L, 30000L))
            put("sizeBytes", asset.sizeBytes.coerceIn(0L, 200_000_000L))
            put("createdAt", FieldValue.serverTimestamp())
            put("updatedAt", FieldValue.serverTimestamp())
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

    companion object {
        const val DEFAULT_PAGE_SIZE = 60L
    }
}
