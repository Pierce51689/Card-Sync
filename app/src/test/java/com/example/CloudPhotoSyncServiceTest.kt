package com.example

import com.example.model.PhotoAssetDirection
import com.example.model.PhotoCloudProvider
import com.example.network.CloudPhotoHttpTransport
import com.example.network.CloudPhotoSyncService
import com.example.network.HttpResponseSnapshot
import com.example.util.SafeFileReader
import kotlinx.coroutines.test.runTest
import okhttp3.Request
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import kotlin.io.path.createTempFile

@RunWith(RobolectricTestRunner::class)
class CloudPhotoSyncServiceTest {

    @Test
    fun extractICloudSharedAlbumToken_handlesUrlsFragmentsAndRawTokens() {
        assertEquals(
            "B0z5qAGN1J12345",
            CloudPhotoSyncService.extractICloudSharedAlbumToken("https://www.icloud.com/sharedalbum/#B0z5qAGN1J12345"),
        )
        assertEquals(
            "B0z5qAGN1J12345",
            CloudPhotoSyncService.extractICloudSharedAlbumToken("  B0z5qAGN1J12345  "),
        )
        assertNull(CloudPhotoSyncService.extractICloudSharedAlbumToken("   "))
        assertNull(CloudPhotoSyncService.extractICloudSharedAlbumToken("abc"))
    }

    @Test
    fun fetchICloudSharedAlbum_follows330RedirectAndSelectsBestDerivative() = runTest {
        val seenUrls = mutableListOf<String>()
        val transport = object : CloudPhotoHttpTransport {
            override fun execute(request: Request): HttpResponseSnapshot {
                val url = request.url.toString()
                seenUrls.add(url)
                return when {
                    url == "https://p01-sharedstreams.icloud.com/B0zTestAlbum123/sharedstreams/webstream" -> {
                        HttpResponseSnapshot(
                            code = 330,
                            bodyText = "{}",
                            headers = mapOf("x-apple-mme-host" to "p42-sharedstreams.icloud.com"),
                        )
                    }
                    url == "https://p42-sharedstreams.icloud.com/B0zTestAlbum123/sharedstreams/webstream" -> {
                        HttpResponseSnapshot(
                            code = 200,
                            bodyText = """
                                {
                                  "streamName": "Card Binder",
                                  "photos": [
                                    {
                                      "photoGuid": "guid-charizard-1",
                                      "caption": "Charizard Holo",
                                      "derivatives": {
                                        "359": { "checksum": "chk_thumb", "width": "359", "height": "480", "fileSize": "25000" },
                                        "2048": { "checksum": "chk_hd", "width": "1500", "height": "2048", "fileSize": "512000" }
                                      }
                                    }
                                  ]
                                }
                            """.trimIndent(),
                        )
                    }
                    url == "https://p42-sharedstreams.icloud.com/B0zTestAlbum123/sharedstreams/webasseturls" -> {
                        HttpResponseSnapshot(
                            code = 200,
                            bodyText = """
                                {
                                  "items": {
                                    "chk_thumb": { "url_location": "cvws.icloud-content.com", "url_path": "/B/thumb.jpg" },
                                    "chk_hd": { "url_location": "cvws.icloud-content.com", "url_path": "/B/hd.jpg" }
                                  },
                                  "locations": { "cvws.icloud-content.com": {} }
                                }
                            """.trimIndent(),
                        )
                    }
                    else -> HttpResponseSnapshot(code = 404, bodyText = "Not found")
                }
            }
        }

        val service = CloudPhotoSyncService(transport)
        val result = service.fetchICloudSharedAlbum("https://www.icloud.com/sharedalbum/#B0zTestAlbum123")
        assertTrue(result.isSuccess)
        val photos = result.getOrThrow()
        assertEquals(1, photos.size)
        val item = photos.first()
        assertEquals(PhotoCloudProvider.ICLOUD_PHOTOS, item.provider)
        assertEquals("Card Binder", item.albumName)
        assertEquals("https://cvws.icloud-content.com/B/hd.jpg", item.downloadUrl)
        assertEquals("https://cvws.icloud-content.com/B/thumb.jpg", item.previewUrl)
        assertEquals(1500L, item.width)
        assertEquals(2048L, item.height)
        assertEquals(3, seenUrls.size)
    }

    @Test
    fun uploadToGooglePhotos_uploadsBytesCreatesAlbumAndBatchCreatesItem() = runTest {
        val tempFile = createTempFile("cardsync_test_", ".png").toFile().apply {
            writeBytes(byteArrayOf(1, 2, 3, 4))
            deleteOnExit()
        }
        val transport = object : CloudPhotoHttpTransport {
            override fun execute(request: Request): HttpResponseSnapshot {
                val url = request.url.toString()
                return when {
                    url == "https://photoslibrary.googleapis.com/v1/uploads" -> {
                        assertEquals("Bearer gp-token-123", request.header("Authorization"))
                        HttpResponseSnapshot(code = 200, bodyText = "upload-tok-999")
                    }
                    url.startsWith("https://photoslibrary.googleapis.com/v1/albums") && request.method == "GET" -> {
                        HttpResponseSnapshot(
                            code = 200,
                            bodyText = """{"albums":[{"id":"alb-1","title":"CardSync Studio"}]}""",
                        )
                    }
                    url == "https://photoslibrary.googleapis.com/v1/mediaItems:batchCreate" -> {
                        HttpResponseSnapshot(
                            code = 200,
                            bodyText = """
                                {
                                  "newMediaItemResults": [
                                    {
                                      "status": { "code": 0, "message": "Success" },
                                      "mediaItem": {
                                        "id": "gphoto-id-77",
                                        "productUrl": "https://photos.google.com/lr/photo/gphoto-id-77"
                                      }
                                    }
                                  ]
                                }
                            """.trimIndent(),
                        )
                    }
                    else -> HttpResponseSnapshot(code = 404, bodyText = "{}")
                }
            }
        }

        val service = CloudPhotoSyncService(transport)
        val outcome = service.uploadToGooglePhotos(
            accessToken = "gp-token-123",
            sourceFile = tempFile,
            fileName = "Pikachu 1999",
        ).getOrThrow()

        assertEquals(PhotoCloudProvider.GOOGLE_PHOTOS, outcome.provider)
        assertEquals("Pikachu_1999.png", outcome.fileName)
        assertEquals("gphoto-id-77", outcome.remoteItemId)
        assertEquals("https://photos.google.com/lr/photo/gphoto-id-77", outcome.remoteUrl)
    }

    @Test
    fun listAndUploadOneDrivePhotos_usesSpecialPhotosAndGraphPut() = runTest {
        val tempFile = createTempFile("cardsync_od_", ".png").toFile().apply {
            writeBytes(byteArrayOf(5, 6, 7, 8))
            deleteOnExit()
        }
        val transport = object : CloudPhotoHttpTransport {
            override fun execute(request: Request): HttpResponseSnapshot {
                val url = request.url.toString()
                return when {
                    url.contains("/me/drive/special/photos/children") -> {
                        HttpResponseSnapshot(
                            code = 200,
                            bodyText = """
                                {
                                  "value": [
                                    {
                                      "id": "od-item-1",
                                      "name": "jordan_1986.jpg",
                                      "size": 123456,
                                      "webUrl": "https://1drv.ms/u/s!jordan",
                                      "@microsoft.graph.downloadUrl": "https://public.dm.files.1drv.com/jordan.jpg",
                                      "file": { "mimeType": "image/jpeg" },
                                      "image": { "width": 1200, "height": 1600 }
                                    },
                                    {
                                      "id": "od-doc-2",
                                      "name": "notes.txt",
                                      "file": { "mimeType": "text/plain" }
                                    }
                                  ]
                                }
                            """.trimIndent(),
                        )
                    }
                    url.contains("/Pictures/CardSync/") && request.method == "PUT" -> {
                        val json = JSONObject()
                            .put("id", "od-uploaded-55")
                            .put("name", "Jordan_Fleer.png")
                            .put("webUrl", "https://1drv.ms/i/jordan-studio")
                            .put("size", 4L)
                        HttpResponseSnapshot(code = 201, bodyText = json.toString())
                    }
                    else -> HttpResponseSnapshot(code = 404, bodyText = "{}")
                }
            }
        }

        val service = CloudPhotoSyncService(transport)
        val listed = service.listOneDrivePhotos("od-token").getOrThrow()
        assertEquals(1, listed.size)
        assertEquals("od-item-1", listed.first().remoteItemId)
        assertEquals("https://public.dm.files.1drv.com/jordan.jpg", listed.first().downloadUrl)

        val uploaded = service.uploadToOneDrivePhotos(
            accessToken = "od-token",
            sourceFile = tempFile,
            fileName = "Jordan Fleer",
        ).getOrThrow()
        assertEquals(PhotoCloudProvider.ONEDRIVE_PHOTOS, uploaded.provider)
        assertEquals("od-uploaded-55", uploaded.remoteItemId)
        assertEquals("https://1drv.ms/i/jordan-studio", uploaded.remoteUrl)
    }

    @Test
    fun safeFileReader_andEnumRoundTrips() {
        assertEquals("Title,Set", SafeFileReader.stripUtf8Bom("\uFEFFTitle,Set"))
        assertEquals("Title,Set", SafeFileReader.stripUtf8Bom("Title,Set"))
        val utf8Bom = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + "Title,Set".toByteArray(Charsets.UTF_8)
        assertEquals("Title,Set", SafeFileReader.decodeTextBytes(utf8Bom))
        val utf16LeBom = byteArrayOf(0xFF.toByte(), 0xFE.toByte()) + "Title,Set".toByteArray(Charsets.UTF_16LE)
        assertEquals("Title,Set", SafeFileReader.decodeTextBytes(utf16LeBom))
        val utf16BeBom = byteArrayOf(0xFE.toByte(), 0xFF.toByte()) + "Title,Set".toByteArray(Charsets.UTF_16BE)
        assertEquals("Title,Set", SafeFileReader.decodeTextBytes(utf16BeBom))
        assertEquals(PhotoCloudProvider.ICLOUD_PHOTOS, PhotoCloudProvider.fromCode("icloud_photos"))
        assertEquals(PhotoCloudProvider.ONEDRIVE_PHOTOS, PhotoCloudProvider.fromCode("ONEDRIVE_PHOTOS"))
        assertEquals(PhotoAssetDirection.UPLOADED, PhotoAssetDirection.fromCode("UPLOADED"))
    }
}
