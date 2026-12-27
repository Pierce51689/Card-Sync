package com.example.util

import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import android.content.res.AssetFileDescriptor
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.util.Log
import androidx.core.graphics.scale
import androidx.exifinterface.media.ExifInterface
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.io.InputStream
import java.nio.charset.Charset
import java.util.Locale
import java.util.UUID
import kotlin.math.max
import kotlin.math.min

private const val TAG = "SafeFileReader"

/**
 * Resilient Android file and URI reader supporting `file://`, bare local paths, MediaStore Photo
 * Picker `content://`, SAF document providers (Google Drive, OneDrive, iCloud Drive), and virtual
 * cloud streams.
 *
 * Also provides bounded EXIF-oriented bitmap decoding, BOM-aware text decoding, and zero-permission
 * MediaStore photo saving (API 29+).
 */
object SafeFileReader {

    val IMAGE_MIME_PREFS = listOf("image/jpeg", "image/png", "image/webp", "image/")
    val SPREADSHEET_MIME_PREFS = listOf(
        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
        "text/csv",
        "text/tab-separated-values",
        "text/plain",
        "application/octet-stream",
    )

    fun openStream(
        context: Context,
        uri: Uri,
        preferredMimePrefixes: List<String> = emptyList(),
    ): InputStream? {
        val scheme = uri.scheme?.lowercase(Locale.US)
        if (scheme == "file" || scheme.isNullOrBlank()) {
            val path = uri.path
            if (!path.isNullOrBlank()) {
                val f = File(path)
                if (f.exists() && f.canRead() && f.isFile) {
                    return runCatching { FileInputStream(f) }.getOrNull()
                }
            }
            if (scheme == "file") return null
        }

        val resolver = context.contentResolver

        // Prefer typed stream extraction first for SAF virtual cloud documents (e.g., Drive/OneDrive).
        if (isVirtualDocument(context, uri)) {
            openTypedVirtualStream(resolver, uri, preferredMimePrefixes)?.let { return it }
        }

        runCatching { resolver.openInputStream(uri) }
            .getOrNull()
            ?.let { return it }

        openAfdStreamSafe { resolver.openAssetFileDescriptor(uri, "r") }?.let { return it }

        // Fallback for non-flagged virtual or transcoding providers.
        openTypedVirtualStream(resolver, uri, preferredMimePrefixes)?.let { return it }

        // Last-resort direct ParcelFileDescriptor read for stubborn third-party providers.
        runCatching {
            resolver.openFileDescriptor(uri, "r")?.let { pfd ->
                android.os.ParcelFileDescriptor.AutoCloseInputStream(pfd)
            }
        }.getOrNull()?.let { return it }

        return null
    }

    private fun openAfdStreamSafe(openAfd: () -> AssetFileDescriptor?): InputStream? {
        val afd = runCatching { openAfd() }.getOrNull() ?: return null
        return try {
            afd.createInputStream()
        } catch (e: IOException) {
            Log.w(TAG, "Failed creating stream from AssetFileDescriptor", e)
            runCatching { afd.close() }
            null
        } catch (e: RuntimeException) {
            Log.w(TAG, "Unexpected error creating stream from AssetFileDescriptor", e)
            runCatching { afd.close() }
            null
        }
    }

    private fun openTypedVirtualStream(
        resolver: ContentResolver,
        uri: Uri,
        preferredMimePrefixes: List<String>,
    ): InputStream? {
        val streamTypes = runCatching { resolver.getStreamTypes(uri, "*/*") }.getOrNull().orEmpty()
        if (streamTypes.isEmpty()) return null
        val ordered = if (preferredMimePrefixes.isEmpty()) {
            streamTypes.toList()
        } else {
            val prioritized = mutableListOf<String>()
            for (pref in preferredMimePrefixes) {
                for (mime in streamTypes) {
                    if (mime.lowercase(Locale.US).startsWith(pref.lowercase(Locale.US)) && mime !in prioritized) {
                        prioritized.add(mime)
                    }
                }
            }
            for (mime in streamTypes) {
                if (mime !in prioritized) prioritized.add(mime)
            }
            prioritized
        }
        for (mime in ordered) {
            openAfdStreamSafe { resolver.openTypedAssetFileDescriptor(uri, mime, null) }?.let { return it }
        }
        return null
    }

    private fun isVirtualDocument(context: Context, uri: Uri): Boolean {
        if (!DocumentsContract.isDocumentUri(context, uri)) return false
        return runCatching {
            context.contentResolver.query(
                uri,
                arrayOf(DocumentsContract.Document.COLUMN_FLAGS),
                null,
                null,
                null,
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_FLAGS)
                    if (idx >= 0) {
                        (cursor.getInt(idx) and DocumentsContract.Document.FLAG_VIRTUAL_DOCUMENT) != 0
                    } else false
                } else false
            } ?: false
        }.getOrDefault(false)
    }

    fun readBytesBounded(
        context: Context,
        uri: Uri,
        maxBytes: Int = 16 * 1024 * 1024,
        preferredMimePrefixes: List<String> = emptyList(),
    ): Result<ByteArray> = runCatching {
        openStream(context, uri, preferredMimePrefixes)?.use { stream ->
            val out = ByteArrayOutputStream()
            val buf = ByteArray(8192)
            var total = 0
            while (true) {
                val n = stream.read(buf)
                if (n < 0) break
                if (n == 0) continue
                total += n
                if (total > maxBytes) {
                    throw IllegalArgumentException("Selected file exceeds maximum limit (${maxBytes / (1024 * 1024)} MB).")
                }
                out.write(buf, 0, n)
            }
            val result = out.toByteArray()
            if (result.isEmpty()) {
                throw IllegalStateException("Selected file is empty (0 bytes).")
            }
            result
        } ?: throw IllegalStateException("Unable to open selected file. Re-select it from the picker or download it locally first.")
    }

    /**
     * Decodes a Photo Picker / SAF / local image URI into an EXIF-oriented, bounded-dimension
     * [Bitmap] without holding the full multi-megabyte compressed byte array in memory when
     * `ImageDecoder` (API 28+) or materialized random-access decoding can stream it directly.
     */
    fun decodeOrientedBitmapBounded(
        context: Context,
        uri: Uri,
        maxDim: Int = 1536,
    ): Bitmap? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val decoded = runCatching {
                val normalized = normalizeLocalUri(uri)
                val source = ImageDecoder.createSource(context.contentResolver, normalized)
                ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                    decoder.isMutableRequired = false
                    val srcW = info.size.width
                    val srcH = info.size.height
                    val largest = max(srcW, srcH)
                    if (largest > maxDim && srcW > 0 && srcH > 0) {
                        val ratio = maxDim.toFloat() / largest.toFloat()
                        decoder.setTargetSize(
                            (srcW * ratio).toInt().coerceAtLeast(1),
                            (srcH * ratio).toInt().coerceAtLeast(1),
                        )
                    }
                }
            }.getOrNull()
            if (decoded != null) return decoded
        }

        val materialized = materializeForRandomAccess(context, uri, cacheSubdir = "decode_work") ?: return null
        return try {
            val filePath = materialized.file.absolutePath
            val rotationDegrees = runCatching {
                ExifInterface(filePath).rotationDegrees
            }.getOrDefault(0)

            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(filePath, bounds)
            val srcW = bounds.outWidth
            val srcH = bounds.outHeight
            if (srcW <= 0 || srcH <= 0) return null

            var sample = 1
            while (max(srcW / sample, srcH / sample) > maxDim * 2) {
                sample *= 2
            }
            val raw = BitmapFactory.decodeFile(
                filePath,
                BitmapFactory.Options().apply { inSampleSize = sample },
            ) ?: return null

            val oriented = if (rotationDegrees != 0) {
                val matrix = Matrix().apply { postRotate(rotationDegrees.toFloat()) }
                Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, matrix, true)
                    .also { if (it !== raw && !raw.isRecycled) raw.recycle() }
            } else {
                raw
            }

            val scale = min(maxDim.toFloat() / oriented.width, maxDim.toFloat() / oriented.height)
            if (scale < 1f) {
                oriented.scale(
                    width = (oriented.width * scale).toInt().coerceAtLeast(1),
                    height = (oriented.height * scale).toInt().coerceAtLeast(1),
                ).also { if (it !== oriented && !oriented.isRecycled) oriented.recycle() }
            } else {
                oriented
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed decoding bitmap from $uri", e)
            null
        } finally {
            if (materialized.isTemporaryCopy) {
                runCatching { materialized.file.delete() }
            }
        }
    }

    private fun normalizeLocalUri(uri: Uri): Uri {
        val scheme = uri.scheme?.lowercase(Locale.US)
        if (scheme.isNullOrBlank()) {
            val path = uri.path
            if (!path.isNullOrBlank()) {
                return Uri.fromFile(File(path))
            }
        }
        return uri
    }

    /**
     * Stages a transient `content://` Photo Picker or cloud DocumentProvider URI once into an
     * app-private local file so multi-pass EXIF/Bitmap/BitmapRegionDecoder reads never re-open a
     * remote stream or lose temporary URI permissions mid-edit.
     *
     * Caller owns cleanup when `isTemporaryCopy == true`.
     */
    data class MaterializedFile(
        val file: File,
        val isTemporaryCopy: Boolean,
    )

    fun materializeForRandomAccess(
        context: Context,
        uri: Uri,
        cacheSubdir: String = "intake_work",
    ): MaterializedFile? {
        val scheme = uri.scheme?.lowercase(Locale.US)
        if (scheme == "file" || scheme.isNullOrBlank()) {
            val path = uri.path ?: return null
            val f = File(path)
            if (f.exists() && f.isFile && f.length() > 0L) {
                return MaterializedFile(file = f, isTemporaryCopy = false)
            }
            if (scheme == "file") return null
        }
        val dir = File(context.cacheDir, cacheSubdir).apply { if (!exists()) mkdirs() }
        val temp = File(dir, "work_${UUID.randomUUID()}.img")
        val copied = try {
            openStream(context, uri, preferredMimePrefixes = IMAGE_MIME_PREFS)?.use { input ->
                temp.outputStream().use { output -> input.copyTo(output) }
                true
            } ?: false
        } catch (e: Exception) {
            Log.w(TAG, "Failed materializing URI $uri", e)
            false
        }
        return if (copied && temp.exists() && temp.length() > 0L) {
            MaterializedFile(file = temp, isTemporaryCopy = true)
        } else {
            runCatching { temp.delete() }
            null
        }
    }

    /**
     * Copies a picked URI into durable cache and returns a `file://` URI suitable for repeated
     * single-card padding slider re-crops without ephemeral picker permission expiry.
     */
    fun stageToCacheFileUri(
        context: Context,
        uri: Uri,
        cacheSubdir: String = "single_intake",
    ): Uri? {
        val scheme = uri.scheme?.lowercase(Locale.US)
        if (scheme == "file" || scheme.isNullOrBlank()) {
            val path = uri.path
            if (!path.isNullOrBlank()) {
                val f = File(path)
                if (f.exists() && f.isFile) return Uri.fromFile(f)
            }
            if (scheme == "file") return null
        }
        val materialized = materializeForRandomAccess(context, uri, cacheSubdir) ?: return null
        return Uri.fromFile(materialized.file)
    }

    fun getDisplayName(context: Context, uri: Uri): String? {
        val scheme = uri.scheme?.lowercase(Locale.US)
        if (scheme == "file" || scheme.isNullOrBlank()) {
            return uri.path?.let { File(it).name }
        }
        return runCatching {
            context.contentResolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME),
                null,
                null,
                null,
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) cursor.getString(idx) else null
                } else {
                    null
                }
            }
        }.getOrNull()
    }

    fun stripUtf8Bom(text: String): String =
        if (text.startsWith("\uFEFF")) text.substring(1) else text

    /**
     * Decodes raw text bytes (CSV/TSV/TXT) honoring UTF-8, UTF-16LE, and UTF-16BE BOMs so Excel
     * "Unicode Text" exports and Windows spreadsheets parse cleanly without garbled characters.
     */
    fun decodeTextBytes(bytes: ByteArray): String {
        return when {
            bytes.size >= 3 &&
                bytes[0] == 0xEF.toByte() &&
                bytes[1] == 0xBB.toByte() &&
                bytes[2] == 0xBF.toByte() -> String(bytes, 3, bytes.size - 3, Charsets.UTF_8)
            bytes.size >= 2 &&
                bytes[0] == 0xFF.toByte() &&
                bytes[1] == 0xFE.toByte() -> String(bytes, 2, bytes.size - 2, Charset.forName("UTF-16LE"))
            bytes.size >= 2 &&
                bytes[0] == 0xFE.toByte() &&
                bytes[1] == 0xFF.toByte() -> String(bytes, 2, bytes.size - 2, Charset.forName("UTF-16BE"))
            else -> stripUtf8Bom(String(bytes, Charsets.UTF_8))
        }
    }

    /**
     * Saves a local studio image file into the device's shared Photos library (`Pictures/CardSync`)
     * using scoped MediaStore (`IS_PENDING`) on API 29+ with zero runtime permissions.
     */
    fun saveImageToDevicePhotos(
        context: Context,
        sourceFile: File,
        displayName: String,
        mimeType: String = "image/png",
    ): Result<Uri> = runCatching {
        require(sourceFile.exists() && sourceFile.length() > 0L) { "Studio image file is missing on device." }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            throw UnsupportedOperationException(
                "Use Save As document picker on Android 9 and earlier to store photos without storage permissions."
            )
        }
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, displayName)
            put(MediaStore.Images.Media.MIME_TYPE, mimeType)
            put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/CardSync")
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val itemUri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            ?: throw IllegalStateException("MediaStore rejected new photo entry.")
        try {
            resolver.openOutputStream(itemUri)?.use { out ->
                sourceFile.inputStream().use { input -> input.copyTo(out) }
            } ?: throw IllegalStateException("Unable to open MediaStore output stream.")
            values.clear()
            values.put(MediaStore.Images.Media.IS_PENDING, 0)
            resolver.update(itemUri, values, null, null)
            itemUri
        } catch (e: Exception) {
            runCatching { resolver.delete(itemUri, null, null) }
            throw e
        }
    }
}
