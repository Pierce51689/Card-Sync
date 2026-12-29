package com.example.network

import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import com.example.model.PhotoCloudProvider
import com.example.util.SafeFileReader
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.URLEncoder
import java.util.UUID
import java.util.concurrent.TimeUnit

data class RemoteCloudPhoto(
    val remoteItemId: String,
    val provider: PhotoCloudProvider,
    val fileName: String,
    val downloadUrl: String,
    val previewUrl: String,
    val webUrl: String = "",
    val albumName: String = "",
    val mimeType: String = "image/jpeg",
    val width: Long = 0L,
    val height: Long = 0L,
    val sizeBytes: Long = 0L,
    val requiresBearerToken: Boolean = false,
)

data class CloudUploadOutcome(
    val provider: PhotoCloudProvider,
    val fileName: String,
    val remoteItemId: String,
    val remoteUrl: String,
    val albumName: String,
    val localPath: String,
    val width: Long,
    val height: Long,
    val sizeBytes: Long,
)

data class StagedLocalPhoto(
    val localUri: Uri,
    val localPath: String,
    val fileName: String,
    val mimeType: String,
    val width: Long,
    val height: Long,
    val sizeBytes: Long,
)

interface CloudPhotoHttpTransport {
    fun execute(request: Request): HttpResponseSnapshot
}

data class HttpResponseSnapshot(
    val code: Int,
    val bodyText: String,
    val bodyBytes: ByteArray = ByteArray(0),
    val headers: Map<String, String> = emptyMap(),
)

private class OkHttpCloudPhotoTransport(
    private val client: OkHttpClient,
) : CloudPhotoHttpTransport {
    override fun execute(request: Request): HttpResponseSnapshot {
        client.newCall(request).execute().use { response ->
            val rawBytes = response.body?.bytes() ?: ByteArray(0)
            val hdrs = buildMap<String, String> {
                for (i in 0 until response.headers.size) {
                    put(response.headers.name(i).lowercase(), response.headers.value(i))
                }
            }
            return HttpResponseSnapshot(
                code = response.code,
                bodyText = rawBytes.toString(Charsets.UTF_8),
                bodyBytes = rawBytes,
                headers = hdrs,
            )
        }
    }
}

/**
 * Multi-provider photo bridge supporting:
 * - Google Photos Library API (upload + app-created album/library browse)
 * - Device Photos (zero-permission MediaStore `Pictures/CardSync` + Photo Picker)
 * - iCloud Photos (Apple Shared Album live stream + webasseturls resolution, plus SAF iCloud Drive)
 * - OneDrive Photos (Microsoft Graph `/me/drive/special/photos` + `/Pictures/CardSync` PUT upload)
 */
class CloudPhotoSyncService(
    private val transport: CloudPhotoHttpTransport = OkHttpCloudPhotoTransport(defaultClient()),
) {

    // -------------------------------------------------------------------------
    // Google Photos Library API
    // -------------------------------------------------------------------------

    suspend fun listGooglePhotos(
        accessToken: String,
        pageSize: Int = 30,
    ): Result<List<RemoteCloudPhoto>> = withContext(Dispatchers.IO) {
        runCatching {
            val token = accessToken.trim()
            require(token.isNotBlank()) { "Connect Google Photos or add GOOGLE_PHOTOS_ACCESS_TOKEN first." }

            val request = Request.Builder()
                .url("https://photoslibrary.googleapis.com/v1/mediaItems?pageSize=${pageSize.coerceIn(1, 50)}")
                .header("Authorization", "Bearer $token")
                .get()
                .build()

            val resp = transport.execute(request)
            if (resp.code !in 200..299) {
                throw IllegalStateException("Google Photos error (${resp.code}): ${extractJsonError(resp.bodyText)}")
            }
            parseGooglePhotosList(resp.bodyText)
        }.onFailure { if (it is CancellationException) throw it }
    }

    suspend fun uploadToGooglePhotos(
        accessToken: String,
        sourceFile: File,
        fileName: String,
        albumTitle: String = PhotoCloudProvider.GOOGLE_PHOTOS.defaultAlbum,
    ): Result<CloudUploadOutcome> = withContext(Dispatchers.IO) {
        runCatching {
            val token = accessToken.trim()
            require(token.isNotBlank()) { "Connect Google Photos or add GOOGLE_PHOTOS_ACCESS_TOKEN first." }
            require(sourceFile.exists() && sourceFile.length() > 0L) { "Studio image file not found." }

            val safeName = sanitizeFileName(fileName, defaultExt = "png")
            val bytes = sourceFile.readBytes()
            val uploadReq = Request.Builder()
                .url("https://photoslibrary.googleapis.com/v1/uploads")
                .header("Authorization", "Bearer $token")
                .header("Content-type", "application/octet-stream")
                .header("X-Goog-Upload-Content-Type", "image/png")
                .header("X-Goog-Upload-Protocol", "raw")
                .post(bytes.toRequestBody("application/octet-stream".toMediaType()))
                .build()

            val uploadResp = transport.execute(uploadReq)
            val uploadToken = uploadResp.bodyText.trim()
            if (uploadResp.code !in 200..299 || uploadToken.isBlank()) {
                throw IllegalStateException(
                    "Google Photos upload failed (${uploadResp.code}): ${extractJsonError(uploadResp.bodyText)}"
                )
            }

            val albumId = ensureGooglePhotosAlbum(token, albumTitle)
            val itemPayload = JSONObject().apply {
                put("description", "CardSync High-Res Studio Card")
                put(
                    "simpleMediaItem",
                    JSONObject().apply {
                        put("fileName", safeName)
                        put("uploadToken", uploadToken)
                    }
                )
            }
            val batchPayload = JSONObject().apply {
                if (!albumId.isNullOrBlank()) put("albumId", albumId)
                put("newMediaItems", JSONArray().put(itemPayload))
            }

            val batchReq = Request.Builder()
                .url("https://photoslibrary.googleapis.com/v1/mediaItems:batchCreate")
                .header("Authorization", "Bearer $token")
                .post(batchPayload.toString().toRequestBody(JSON_MEDIA_TYPE))
                .build()

            val batchResp = transport.execute(batchReq)
            if (batchResp.code !in 200..299) {
                throw IllegalStateException(
                    "Google Photos media creation failed (${batchResp.code}): ${extractJsonError(batchResp.bodyText)}"
                )
            }

            val parsed = parseGoogleBatchCreate(batchResp.bodyText)
            val dims = readLocalFileDimensions(sourceFile)
            CloudUploadOutcome(
                provider = PhotoCloudProvider.GOOGLE_PHOTOS,
                fileName = safeName,
                remoteItemId = parsed.first,
                remoteUrl = parsed.second,
                albumName = albumTitle,
                localPath = sourceFile.absolutePath,
                width = dims.first,
                height = dims.second,
                sizeBytes = sourceFile.length(),
            )
        }.onFailure { if (it is CancellationException) throw it }
    }

    private fun ensureGooglePhotosAlbum(token: String, title: String): String? {
        val listReq = Request.Builder()
            .url("https://photoslibrary.googleapis.com/v1/albums?pageSize=50")
            .header("Authorization", "Bearer $token")
            .get()
            .build()
        val listResp = runCatching { transport.execute(listReq) }.getOrNull()
        if (listResp != null && listResp.code in 200..299) {
            val existing = runCatching {
                val arr = JSONObject(listResp.bodyText).optJSONArray("albums")
                (0 until (arr?.length() ?: 0)).firstNotNullOfOrNull { idx ->
                    val obj = arr?.optJSONObject(idx)
                    if (obj?.optString("title").equals(title, ignoreCase = true)) {
                        obj?.optString("id")?.takeIf { it.isNotBlank() }
                    } else null
                }
            }.getOrNull()
            if (existing != null) return existing
        }

        val createBody = JSONObject().put("album", JSONObject().put("title", title))
        val createReq = Request.Builder()
            .url("https://photoslibrary.googleapis.com/v1/albums")
            .header("Authorization", "Bearer $token")
            .post(createBody.toString().toRequestBody(JSON_MEDIA_TYPE))
            .build()
        val createResp = runCatching { transport.execute(createReq) }.getOrNull()
        return if (createResp != null && createResp.code in 200..299) {
            runCatching { JSONObject(createResp.bodyText).optString("id").takeIf { it.isNotBlank() } }.getOrNull()
        } else null
    }

    // -------------------------------------------------------------------------
    // OneDrive Photos (Microsoft Graph API)
    // -------------------------------------------------------------------------

    suspend fun listOneDrivePhotos(
        accessToken: String,
        top: Int = 30,
    ): Result<List<RemoteCloudPhoto>> = withContext(Dispatchers.IO) {
        runCatching {
            val token = accessToken.trim()
            require(token.isNotBlank()) { "Add ONEDRIVE_ACCESS_TOKEN or paste a Microsoft Graph token first." }

            val primaryUrl = "https://graph.microsoft.com/v1.0/me/drive/special/photos/children?\$top=${top.coerceIn(1, 50)}"
            val primaryReq = Request.Builder()
                .url(primaryUrl)
                .header("Authorization", "Bearer $token")
                .get()
                .build()
            var resp = transport.execute(primaryReq)
            if (resp.code == 404) {
                val fallbackReq = Request.Builder()
                    .url("https://graph.microsoft.com/v1.0/me/drive/root:/Pictures/CardSync:/children?\$top=${top.coerceIn(1, 50)}")
                    .header("Authorization", "Bearer $token")
                    .get()
                    .build()
                resp = transport.execute(fallbackReq)
            }
            if (resp.code !in 200..299) {
                throw IllegalStateException("OneDrive Graph error (${resp.code}): ${extractJsonError(resp.bodyText)}")
            }
            parseOneDriveList(resp.bodyText)
        }.onFailure { if (it is CancellationException) throw it }
    }

    suspend fun uploadToOneDrivePhotos(
        accessToken: String,
        sourceFile: File,
        fileName: String,
        folderPath: String = PhotoCloudProvider.ONEDRIVE_PHOTOS.defaultAlbum,
    ): Result<CloudUploadOutcome> = withContext(Dispatchers.IO) {
        runCatching {
            val token = accessToken.trim()
            require(token.isNotBlank()) { "Add ONEDRIVE_ACCESS_TOKEN or paste a Microsoft Graph token first." }
            require(sourceFile.exists() && sourceFile.length() > 0L) { "Studio image file not found." }

            val safeName = sanitizeFileName(fileName, defaultExt = "png")
            val encodedName = URLEncoder.encode(safeName, "UTF-8").replace("+", "%20")
            val cleanFolder = folderPath.trim('/')
            val url = "https://graph.microsoft.com/v1.0/me/drive/root:/$cleanFolder/$encodedName:/content"

            val req = Request.Builder()
                .url(url)
                .header("Authorization", "Bearer $token")
                .put(sourceFile.readBytes().toRequestBody("image/png".toMediaType()))
                .build()

            val resp = transport.execute(req)
            if (resp.code !in 200..299) {
                throw IllegalStateException("OneDrive upload failed (${resp.code}): ${extractJsonError(resp.bodyText)}")
            }
            val json = JSONObject(resp.bodyText)
            val dims = readLocalFileDimensions(sourceFile)
            CloudUploadOutcome(
                provider = PhotoCloudProvider.ONEDRIVE_PHOTOS,
                fileName = json.optString("name", safeName),
                remoteItemId = json.optString("id"),
                remoteUrl = json.optString("webUrl"),
                albumName = cleanFolder,
                localPath = sourceFile.absolutePath,
                width = dims.first,
                height = dims.second,
                sizeBytes = json.optLong("size", sourceFile.length()),
            )
        }.onFailure { if (it is CancellationException) throw it }
    }

    // -------------------------------------------------------------------------
    // iCloud Shared Album Live Stream
    // -------------------------------------------------------------------------

    suspend fun fetchICloudSharedAlbum(tokenOrUrl: String): Result<List<RemoteCloudPhoto>> =
        withContext(Dispatchers.IO) {
            runCatching {
                val token = extractICloudSharedAlbumToken(tokenOrUrl)
                    ?: throw IllegalArgumentException(
                        "Paste an iCloud Shared Album link (e.g. https://www.icloud.com/sharedalbum/#B0z...) or album token."
                    )

                var host = "p01-sharedstreams.icloud.com"
                val streamPayload = JSONObject().put("streamCtag", JSONObject.NULL).toString()

                var streamResp = transport.execute(
                    Request.Builder()
                        .url("https://$host/$token/sharedstreams/webstream")
                        .post(streamPayload.toRequestBody(JSON_MEDIA_TYPE))
                        .build()
                )
                if (streamResp.code == 330) {
                    val redirectHost = streamResp.headers["x-apple-mme-host"]?.trim()
                        ?: runCatching { JSONObject(streamResp.bodyText).optString("X-Apple-MMe-Host") }
                            .getOrNull()?.trim()
                    if (!redirectHost.isNullOrBlank()) {
                        host = redirectHost
                        streamResp = transport.execute(
                            Request.Builder()
                                .url("https://$host/$token/sharedstreams/webstream")
                                .post(streamPayload.toRequestBody(JSON_MEDIA_TYPE))
                                .build()
                        )
                    }
                }
                if (streamResp.code !in 200..299) {
                    throw IllegalStateException("iCloud Shared Album returned HTTP ${streamResp.code}.")
                }

                val streamJson = JSONObject(streamResp.bodyText)
                val albumTitle = streamJson.optString("streamName", PhotoCloudProvider.ICLOUD_PHOTOS.defaultAlbum)
                    .ifBlank { PhotoCloudProvider.ICLOUD_PHOTOS.defaultAlbum }
                val photosArray = streamJson.optJSONArray("photos") ?: JSONArray()
                if (photosArray.length() == 0) return@runCatching emptyList()

                val photoGuids = mutableListOf<String>()
                for (i in 0 until minOf(photosArray.length(), 40)) {
                    val guid = photosArray.optJSONObject(i)?.optString("photoGuid").orEmpty()
                    if (guid.isNotBlank()) photoGuids.add(guid)
                }
                if (photoGuids.isEmpty()) return@runCatching emptyList()

                val assetBody = JSONObject().put("photoGuids", JSONArray(photoGuids)).toString()
                val assetResp = transport.execute(
                    Request.Builder()
                        .url("https://$host/$token/sharedstreams/webasseturls")
                        .post(assetBody.toRequestBody(JSON_MEDIA_TYPE))
                        .build()
                )
                if (assetResp.code !in 200..299) {
                    throw IllegalStateException("iCloud webasseturls returned HTTP ${assetResp.code}.")
                }
                parseICloudWebstreamAndAssets(streamJson, JSONObject(assetResp.bodyText), albumTitle)
            }.onFailure { if (it is CancellationException) throw it }
        }

    // -------------------------------------------------------------------------
    // Local & Device Photos + Download Staging
    // -------------------------------------------------------------------------

    suspend fun saveToDevicePhotos(
        context: Context,
        sourceFile: File,
        cardTitle: String,
    ): Result<CloudUploadOutcome> = withContext(Dispatchers.IO) {
        val displayName = sanitizeFileName(cardTitle.ifBlank { sourceFile.nameWithoutExtension }, defaultExt = "png")
        SafeFileReader.saveImageToDevicePhotos(
            context = context,
            sourceFile = sourceFile,
            displayName = displayName,
            mimeType = "image/png",
        ).map { savedUri ->
            val dims = readLocalFileDimensions(sourceFile)
            CloudUploadOutcome(
                provider = PhotoCloudProvider.DEVICE_PHOTOS,
                fileName = displayName,
                remoteItemId = savedUri.lastPathSegment.orEmpty(),
                remoteUrl = savedUri.toString(),
                albumName = PhotoCloudProvider.DEVICE_PHOTOS.defaultAlbum,
                localPath = sourceFile.absolutePath,
                width = dims.first,
                height = dims.second,
                sizeBytes = sourceFile.length(),
            )
        }
    }

    suspend fun downloadRemotePhoto(
        context: Context,
        item: RemoteCloudPhoto,
        accessToken: String? = null,
    ): Result<StagedLocalPhoto> = withContext(Dispatchers.IO) {
        runCatching {
            val reqBuilder = Request.Builder().url(item.downloadUrl).get()
            if (item.requiresBearerToken && !accessToken.isNullOrBlank()) {
                reqBuilder.header("Authorization", "Bearer ${accessToken.trim()}")
            }
            val resp = transport.execute(reqBuilder.build())
            if (resp.code !in 200..299 || resp.bodyBytes.isEmpty()) {
                throw IllegalStateException("Download failed (${resp.code}) for ${item.fileName}.")
            }

            val dir = File(context.cacheDir, "photo_vault").apply { if (!exists()) mkdirs() }
            val ext = extensionFromMime(item.mimeType)
            val safeBase = item.fileName.substringBeforeLast(".").replace(Regex("[^A-Za-z0-9._-]"), "_")
                .ifBlank { "cloud_card" }.take(48)
            val outFile = File(dir, "${safeBase}_${UUID.randomUUID().toString().take(8)}.$ext")
            FileOutputStream(outFile).use { it.write(resp.bodyBytes) }

            val dims = readLocalFileDimensions(outFile)
            StagedLocalPhoto(
                localUri = Uri.fromFile(outFile),
                localPath = outFile.absolutePath,
                fileName = item.fileName.ifBlank { outFile.name },
                mimeType = item.mimeType,
                width = if (dims.first > 0L) dims.first else item.width,
                height = if (dims.second > 0L) dims.second else item.height,
                sizeBytes = outFile.length(),
            )
        }.onFailure { if (it is CancellationException) throw it }
    }

    suspend fun stageSafOrPickerUri(
        context: Context,
        uri: Uri,
    ): Result<StagedLocalPhoto> = withContext(Dispatchers.IO) {
        runCatching {
            val materialized = SafeFileReader.materializeForRandomAccess(context, uri, "photo_vault")
                ?: throw IllegalStateException("Could not open selected photo.")
            val displayName = SafeFileReader.getDisplayName(context, uri)
                ?: materialized.file.name
            val mimeType = context.contentResolver.getType(uri)
                ?: guessMimeFromName(displayName)
            val dims = readLocalFileDimensions(materialized.file)
            StagedLocalPhoto(
                localUri = Uri.fromFile(materialized.file),
                localPath = materialized.file.absolutePath,
                fileName = displayName,
                mimeType = mimeType,
                width = dims.first,
                height = dims.second,
                sizeBytes = materialized.file.length(),
            )
        }.onFailure { if (it is CancellationException) throw it }
    }

    companion object {
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(25, TimeUnit.SECONDS)
            .readTimeout(45, TimeUnit.SECONDS)
            .writeTimeout(45, TimeUnit.SECONDS)
            .build()

        fun extractICloudSharedAlbumToken(raw: String): String? {
            val trimmed = raw.trim()
            if (trimmed.isBlank()) return null
            val fragment = if ("#" in trimmed) trimmed.substringAfterLast("#").trim() else trimmed
            val clean = fragment.trim('/').substringBefore("?").substringBefore("/")
            return clean.takeIf { it.length in 6..40 && it.all { ch -> ch.isLetterOrDigit() || ch == '_' || ch == '-' } }
        }

        fun parseGooglePhotosList(jsonText: String): List<RemoteCloudPhoto> {
            val root = JSONObject(jsonText)
            val arr = root.optJSONArray("mediaItems") ?: return emptyList()
            return buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val mime = obj.optString("mimeType", "image/jpeg")
                    if (!mime.startsWith("image/", ignoreCase = true)) continue
                    val baseUrl = obj.optString("baseUrl").trim()
                    if (baseUrl.isBlank()) continue
                    val meta = obj.optJSONObject("mediaMetadata")
                    add(
                        RemoteCloudPhoto(
                            remoteItemId = obj.optString("id"),
                            provider = PhotoCloudProvider.GOOGLE_PHOTOS,
                            fileName = obj.optString("filename", "google_photo.jpg"),
                            downloadUrl = "$baseUrl=d",
                            previewUrl = "$baseUrl=w420-h420",
                            webUrl = obj.optString("productUrl"),
                            albumName = PhotoCloudProvider.GOOGLE_PHOTOS.defaultAlbum,
                            mimeType = mime,
                            width = meta?.optString("width")?.toLongOrNull() ?: 0L,
                            height = meta?.optString("height")?.toLongOrNull() ?: 0L,
                            requiresBearerToken = false,
                        )
                    )
                }
            }
        }

        fun parseGoogleBatchCreate(jsonText: String): Pair<String, String> {
            val root = JSONObject(jsonText)
            val results = root.optJSONArray("newMediaItemResults") ?: JSONArray()
            val first = results.optJSONObject(0) ?: throw IllegalStateException("Empty Google Photos batchCreate response.")
            val status = first.optJSONObject("status")
            val code = status?.optInt("code", 0) ?: 0
            if (code != 0) {
                throw IllegalStateException(status?.optString("message").orEmpty().ifBlank { "Google Photos status error $code" })
            }
            val item = first.optJSONObject("mediaItem")
            val id = item?.optString("id").orEmpty()
            val url = item?.optString("productUrl").orEmpty()
            return id to url
        }

        fun parseOneDriveList(jsonText: String): List<RemoteCloudPhoto> {
            val root = JSONObject(jsonText)
            val arr = root.optJSONArray("value") ?: return emptyList()
            return buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val fileObj = obj.optJSONObject("file") ?: continue
                    val mime = fileObj.optString("mimeType", "")
                    val name = obj.optString("name", "onedrive_photo.jpg")
                    if (!mime.startsWith("image/", ignoreCase = true) && !isImageExtension(name)) continue
                    val downloadUrl = obj.optString("@microsoft.graph.downloadUrl").trim()
                    if (downloadUrl.isBlank()) continue
                    val imageObj = obj.optJSONObject("image")
                    add(
                        RemoteCloudPhoto(
                            remoteItemId = obj.optString("id"),
                            provider = PhotoCloudProvider.ONEDRIVE_PHOTOS,
                            fileName = name,
                            downloadUrl = downloadUrl,
                            previewUrl = downloadUrl,
                            webUrl = obj.optString("webUrl"),
                            albumName = PhotoCloudProvider.ONEDRIVE_PHOTOS.defaultAlbum,
                            mimeType = mime.ifBlank { guessMimeFromName(name) },
                            width = imageObj?.optLong("width", 0L) ?: 0L,
                            height = imageObj?.optLong("height", 0L) ?: 0L,
                            sizeBytes = obj.optLong("size", 0L),
                            requiresBearerToken = false,
                        )
                    )
                }
            }
        }

        fun parseICloudWebstreamAndAssets(
            streamJson: JSONObject,
            assetsJson: JSONObject,
            albumTitle: String,
        ): List<RemoteCloudPhoto> {
            val photos = streamJson.optJSONArray("photos") ?: return emptyList()
            val itemsMap = assetsJson.optJSONObject("items") ?: JSONObject()
            val locations = assetsJson.optJSONObject("locations") ?: JSONObject()

            return buildList {
                for (i in 0 until photos.length()) {
                    val photo = photos.optJSONObject(i) ?: continue
                    val guid = photo.optString("photoGuid").ifBlank { continue }
                    val derivatives = photo.optJSONObject("derivatives") ?: continue

                    var bestUrl = ""
                    var bestWidth = 0L
                    var bestHeight = 0L
                    var bestSize = 0L
                    var previewUrl = ""
                    var smallestWidth = Long.MAX_VALUE

                    val keys = derivatives.keys()
                    while (keys.hasNext()) {
                        val key = keys.next()
                        val deriv = derivatives.optJSONObject(key) ?: continue
                        val checksum = deriv.optString("checksum").ifBlank { continue }
                        val itemInfo = itemsMap.optJSONObject(checksum) ?: continue
                        val locationHost = itemInfo.optString("url_location").ifBlank {
                            val locKeys = locations.keys()
                            if (locKeys.hasNext()) locKeys.next() else ""
                        }
                        val urlPath = itemInfo.optString("url_path")
                        if (locationHost.isBlank() || urlPath.isBlank()) continue
                        val fullUrl = "https://$locationHost$urlPath"
                        val w = deriv.optString("width").toLongOrNull() ?: deriv.optLong("width", 0L)
                        val h = deriv.optString("height").toLongOrNull() ?: deriv.optLong("height", 0L)
                        val s = deriv.optString("fileSize").toLongOrNull() ?: deriv.optLong("fileSize", 0L)

                        if (w >= bestWidth) {
                            bestWidth = w
                            bestHeight = h
                            bestSize = s
                            bestUrl = fullUrl
                        }
                        if (w in 1L until smallestWidth) {
                            smallestWidth = w
                            previewUrl = fullUrl
                        }
                    }

                    if (bestUrl.isNotBlank()) {
                        val caption = photo.optString("caption").trim()
                        val fileName = if (caption.isNotBlank()) {
                            "${caption.take(40).replace(Regex("[^A-Za-z0-9._-]"), "_")}.jpg"
                        } else {
                            "icloud_${guid.take(8)}.jpg"
                        }
                        add(
                            RemoteCloudPhoto(
                                remoteItemId = guid,
                                provider = PhotoCloudProvider.ICLOUD_PHOTOS,
                                fileName = fileName,
                                downloadUrl = bestUrl,
                                previewUrl = previewUrl.ifBlank { bestUrl },
                                albumName = albumTitle,
                                mimeType = "image/jpeg",
                                width = bestWidth,
                                height = bestHeight,
                                sizeBytes = bestSize,
                                requiresBearerToken = false,
                            )
                        )
                    }
                }
            }
        }

        fun sanitizeFileName(raw: String, defaultExt: String): String {
            val base = raw.trim().substringBeforeLast(".").replace(Regex("[^A-Za-z0-9._-]"), "_")
                .ifBlank { "cardsync_card" }.take(64)
            return "$base.$defaultExt"
        }

        private fun readLocalFileDimensions(file: File): Pair<Long, Long> {
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, opts)
            return opts.outWidth.coerceAtLeast(0).toLong() to opts.outHeight.coerceAtLeast(0).toLong()
        }

        private fun isImageExtension(name: String): Boolean {
            val lower = name.lowercase()
            return lower.endsWith(".jpg") || lower.endsWith(".jpeg") || lower.endsWith(".png") || lower.endsWith(".webp")
        }

        private fun guessMimeFromName(name: String): String = when {
            name.endsWith(".png", ignoreCase = true) -> "image/png"
            name.endsWith(".webp", ignoreCase = true) -> "image/webp"
            else -> "image/jpeg"
        }

        private fun extensionFromMime(mime: String): String = when {
            mime.contains("png", ignoreCase = true) -> "png"
            mime.contains("webp", ignoreCase = true) -> "webp"
            else -> "jpg"
        }

        private fun extractJsonError(body: String): String = runCatching {
            val obj = JSONObject(body)
            obj.optJSONObject("error")?.optString("message")?.takeIf { it.isNotBlank() }
                ?: obj.optString("message").takeIf { it.isNotBlank() }
                ?: body.take(180)
        }.getOrDefault(body.take(180))
    }
}
