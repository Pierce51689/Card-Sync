package com.example.ui

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.PhotoVaultRepository
import com.example.model.PhotoAssetDirection
import com.example.model.PhotoCloudAsset
import com.example.model.PhotoCloudProvider
import com.example.network.ApiCredentialsConfig
import com.example.network.CloudPhotoSyncService
import com.example.network.RemoteCloudPhoto
import com.google.firebase.firestore.DocumentSnapshot
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File

data class PhotoVaultUiState(
    val activeProvider: PhotoCloudProvider = PhotoCloudProvider.GOOGLE_PHOTOS,
    val remotePhotosByProvider: Map<PhotoCloudProvider, List<RemoteCloudPhoto>> = emptyMap(),
    val selectedRemoteIds: Set<String> = emptySet(),
    val isFetchingRemote: Boolean = false,
    val isSyncing: Boolean = false,
    val googleAccessToken: String = ApiCredentialsConfig.googlePhotosAccessToken,
    val oneDriveAccessToken: String = ApiCredentialsConfig.onedriveAccessToken,
    val iCloudAlbumInput: String = "",
    val selectedCardId: String = "",
    val statusMessage: String? = null,
    val errorMessage: String? = null,
) {
    val activeRemotePhotos: List<RemoteCloudPhoto>
        get() = remotePhotosByProvider[activeProvider].orEmpty()
}

class PhotoVaultViewModel(
    private val repository: PhotoVaultRepository,
    private val syncService: CloudPhotoSyncService = CloudPhotoSyncService(),
    private val currentUserId: String,
) : ViewModel() {

    private val _uiState = MutableStateFlow(PhotoVaultUiState())
    val uiState: StateFlow<PhotoVaultUiState> = _uiState.asStateFlow()

    private val extraPagedAssets = MutableStateFlow<List<PhotoCloudAsset>>(emptyList())
    private var nextCursor: DocumentSnapshot? = null

    private val _hasMoreAssets = MutableStateFlow(false)
    val hasMoreAssets: StateFlow<Boolean> = _hasMoreAssets.asStateFlow()

    private val _isLoadingMoreAssets = MutableStateFlow(false)
    val isLoadingMoreAssets: StateFlow<Boolean> = _isLoadingMoreAssets.asStateFlow()

    private val liveWindowFlow = repository.observePhotoAssets(
        userId = currentUserId,
        provider = null,
        limit = PhotoVaultRepository.DEFAULT_PAGE_SIZE,
    )
        .onEach { window ->
            if (extraPagedAssets.value.isEmpty()) {
                nextCursor = window.lastSnapshot
                _hasMoreAssets.value = window.hasMore && window.lastSnapshot != null
            }
        }
        .map { window -> window.assets }

    val vaultAssets: StateFlow<List<PhotoCloudAsset>> = combine(
        liveWindowFlow,
        extraPagedAssets,
    ) { firstPage, paged ->
        if (paged.isEmpty()) firstPage else (firstPage + paged).distinctBy { it.id }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000L), emptyList())

    fun selectProvider(provider: PhotoCloudProvider) {
        _uiState.update {
            it.copy(
                activeProvider = provider,
                selectedRemoteIds = emptySet(),
                errorMessage = null,
            )
        }
    }

    fun updateGoogleAccessToken(token: String) {
        _uiState.update { it.copy(googleAccessToken = token.trim(), errorMessage = null) }
    }

    fun updateOneDriveAccessToken(token: String) {
        _uiState.update { it.copy(oneDriveAccessToken = token.trim(), errorMessage = null) }
    }

    fun updateICloudAlbumInput(input: String) {
        _uiState.update { it.copy(iCloudAlbumInput = input, errorMessage = null) }
    }

    fun selectCardToStore(cardId: String) {
        _uiState.update { it.copy(selectedCardId = cardId) }
    }

    fun clearMessages() {
        _uiState.update { it.copy(statusMessage = null, errorMessage = null) }
    }

    fun setError(message: String) {
        _uiState.update { it.copy(errorMessage = message) }
    }

    fun toggleRemoteSelection(remoteItemId: String) {
        _uiState.update { state ->
            val next = if (remoteItemId in state.selectedRemoteIds) {
                state.selectedRemoteIds - remoteItemId
            } else {
                state.selectedRemoteIds + remoteItemId
            }
            state.copy(selectedRemoteIds = next)
        }
    }

    fun selectAllRemote(select: Boolean) {
        _uiState.update { state ->
            val ids = if (select) state.activeRemotePhotos.map { it.remoteItemId }.toSet() else emptySet()
            state.copy(selectedRemoteIds = ids)
        }
    }

    fun loadMoreAssets() {
        val cursor = nextCursor ?: return
        if (_isLoadingMoreAssets.value || !_hasMoreAssets.value) return
        viewModelScope.launch {
            _isLoadingMoreAssets.value = true
            try {
                repository.fetchMorePhotoAssets(currentUserId, provider = null, afterSnapshot = cursor).fold(
                    onSuccess = { page ->
                        nextCursor = page.lastSnapshot ?: cursor
                        _hasMoreAssets.value = page.hasMore && page.lastSnapshot != null
                        if (page.assets.isNotEmpty()) {
                            extraPagedAssets.update { prev -> (prev + page.assets).distinctBy { it.id } }
                        }
                    },
                    onFailure = { err ->
                        _uiState.update { it.copy(errorMessage = err.localizedMessage ?: "Failed to load older photo sync records.") }
                    },
                )
            } finally {
                _isLoadingMoreAssets.value = false
            }
        }
    }

    fun fetchRemotePhotos(provider: PhotoCloudProvider = _uiState.value.activeProvider) {
        val state = _uiState.value
        viewModelScope.launch {
            _uiState.update { it.copy(isFetchingRemote = true, errorMessage = null, statusMessage = null) }
            val result = when (provider) {
                PhotoCloudProvider.GOOGLE_PHOTOS ->
                    syncService.listGooglePhotos(state.googleAccessToken)
                PhotoCloudProvider.ONEDRIVE_PHOTOS ->
                    syncService.listOneDrivePhotos(state.oneDriveAccessToken)
                PhotoCloudProvider.ICLOUD_PHOTOS ->
                    syncService.fetchICloudSharedAlbum(state.iCloudAlbumInput)
                PhotoCloudProvider.DEVICE_PHOTOS ->
                    Result.success(emptyList())
            }
            result.fold(
                onSuccess = { items ->
                    _uiState.update { curr ->
                        curr.copy(
                            isFetchingRemote = false,
                            remotePhotosByProvider = curr.remotePhotosByProvider + (provider to items),
                            selectedRemoteIds = emptySet(),
                            statusMessage = if (items.isEmpty()) {
                                "No photos returned from ${provider.displayName} yet."
                            } else {
                                "Loaded ${items.size} photo(s) from ${provider.displayName}."
                            },
                        )
                    }
                },
                onFailure = { err ->
                    _uiState.update {
                        it.copy(
                            isFetchingRemote = false,
                            errorMessage = err.localizedMessage ?: "Unable to fetch from ${provider.displayName}.",
                        )
                    }
                },
            )
        }
    }

    fun importSelectedRemotePhotos(
        context: Context,
        sendToBatch: Boolean,
        onSendSingleToScan: (Uri) -> Unit,
        onEnqueueBatch: (List<String>) -> Unit,
    ) {
        val state = _uiState.value
        val provider = state.activeProvider
        val chosen = state.activeRemotePhotos.filter { it.remoteItemId in state.selectedRemoteIds }
        if (chosen.isEmpty()) {
            _uiState.update { it.copy(errorMessage = "Select at least one cloud photo to import.") }
            return
        }
        val token = when (provider) {
            PhotoCloudProvider.GOOGLE_PHOTOS -> state.googleAccessToken
            PhotoCloudProvider.ONEDRIVE_PHOTOS -> state.oneDriveAccessToken
            else -> null
        }

        viewModelScope.launch {
            _uiState.update { it.copy(isSyncing = true, errorMessage = null, statusMessage = null) }
            val uris = mutableListOf<Uri>()
            val assetsToLog = mutableListOf<PhotoCloudAsset>()
            chosen.forEach { remote ->
                syncService.downloadRemotePhoto(context, remote, token).onSuccess { staged ->
                    uris.add(staged.localUri)
                    assetsToLog.add(
                        PhotoCloudAsset(
                            userId = currentUserId,
                            provider = provider.code,
                            direction = PhotoAssetDirection.IMPORTED.code,
                            fileName = staged.fileName,
                            remoteItemId = remote.remoteItemId,
                            remoteUrl = remote.webUrl.ifBlank { remote.downloadUrl },
                            albumName = remote.albumName.ifBlank { provider.defaultAlbum },
                            localPath = staged.localPath,
                            mimeType = staged.mimeType,
                            width = staged.width,
                            height = staged.height,
                            sizeBytes = staged.sizeBytes,
                        )
                    )
                }
            }

            if (assetsToLog.isNotEmpty()) {
                repository.recordPhotoAssetsBatch(assetsToLog)
            }

            _uiState.update { curr ->
                curr.copy(
                    isSyncing = false,
                    selectedRemoteIds = emptySet(),
                    statusMessage = if (uris.isNotEmpty()) {
                        "Imported ${uris.size} photo(s) from ${provider.displayName}."
                    } else null,
                    errorMessage = if (uris.isEmpty()) {
                        "Failed to download selected photos from ${provider.displayName}."
                    } else null,
                )
            }

            if (uris.isNotEmpty()) {
                if (sendToBatch || uris.size > 1) {
                    onEnqueueBatch(uris.map { it.toString() })
                } else {
                    onSendSingleToScan(uris.first())
                }
            }
        }
    }

    fun importSafOrPickerUris(
        context: Context,
        provider: PhotoCloudProvider,
        uris: List<Uri>,
        sendToBatch: Boolean,
        onSendSingleToScan: (Uri) -> Unit,
        onEnqueueBatch: (List<String>) -> Unit,
    ) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            _uiState.update { it.copy(isSyncing = true, errorMessage = null, statusMessage = null) }
            val stagedUris = mutableListOf<Uri>()
            val assets = mutableListOf<PhotoCloudAsset>()
            uris.forEach { uri ->
                syncService.stageSafOrPickerUri(context, uri).onSuccess { staged ->
                    stagedUris.add(staged.localUri)
                    assets.add(
                        PhotoCloudAsset(
                            userId = currentUserId,
                            provider = provider.code,
                            direction = PhotoAssetDirection.IMPORTED.code,
                            fileName = staged.fileName,
                            albumName = provider.defaultAlbum,
                            localPath = staged.localPath,
                            mimeType = staged.mimeType,
                            width = staged.width,
                            height = staged.height,
                            sizeBytes = staged.sizeBytes,
                        )
                    )
                }
            }
            if (assets.isNotEmpty()) {
                repository.recordPhotoAssetsBatch(assets)
            }
            _uiState.update {
                it.copy(
                    isSyncing = false,
                    statusMessage = if (stagedUris.isNotEmpty()) {
                        "Imported ${stagedUris.size} photo(s) via ${provider.displayName}."
                    } else null,
                    errorMessage = if (stagedUris.isEmpty()) {
                        "Could not read the selected photo(s) from ${provider.displayName}."
                    } else null,
                )
            }
            if (stagedUris.isNotEmpty()) {
                if (sendToBatch || stagedUris.size > 1) {
                    onEnqueueBatch(stagedUris.map { it.toString() })
                } else {
                    onSendSingleToScan(stagedUris.first())
                }
            }
        }
    }

    fun storeStudioImage(
        context: Context,
        provider: PhotoCloudProvider,
        localPath: String,
        cardId: String,
        cardTitle: String,
    ) {
        val sourceFile = File(localPath)
        if (localPath.isBlank() || !sourceFile.exists() || sourceFile.length() == 0L) {
            _uiState.update {
                it.copy(errorMessage = "Select or capture a studio card photo first so there is a PNG to store.")
            }
            return
        }
        val state = _uiState.value
        val displayTitle = cardTitle.ifBlank { "CardSync_Studio_${System.currentTimeMillis()}" }

        viewModelScope.launch {
            _uiState.update { it.copy(isSyncing = true, errorMessage = null, statusMessage = null) }
            val result = when (provider) {
                PhotoCloudProvider.DEVICE_PHOTOS ->
                    syncService.saveToDevicePhotos(context, sourceFile, displayTitle)
                PhotoCloudProvider.GOOGLE_PHOTOS ->
                    syncService.uploadToGooglePhotos(state.googleAccessToken, sourceFile, displayTitle)
                PhotoCloudProvider.ONEDRIVE_PHOTOS ->
                    syncService.uploadToOneDrivePhotos(state.oneDriveAccessToken, sourceFile, displayTitle)
                PhotoCloudProvider.ICLOUD_PHOTOS ->
                    Result.failure(
                        IllegalStateException(
                            "Use Save to Files / iCloud Drive to store directly into iCloud on Android."
                        )
                    )
            }

            result.fold(
                onSuccess = { outcome ->
                    repository.recordPhotoAssetsBatch(
                        listOf(
                            PhotoCloudAsset(
                                userId = currentUserId,
                                provider = outcome.provider.code,
                                direction = PhotoAssetDirection.UPLOADED.code,
                                fileName = outcome.fileName,
                                cardId = cardId,
                                cardTitle = cardTitle,
                                remoteItemId = outcome.remoteItemId,
                                remoteUrl = outcome.remoteUrl,
                                albumName = outcome.albumName,
                                localPath = outcome.localPath,
                                mimeType = "image/png",
                                width = outcome.width,
                                height = outcome.height,
                                sizeBytes = outcome.sizeBytes,
                            )
                        )
                    )
                    _uiState.update {
                        it.copy(
                            isSyncing = false,
                            statusMessage = "Stored ${outcome.fileName} to ${provider.displayName} (${outcome.albumName}).",
                        )
                    }
                },
                onFailure = { err ->
                    _uiState.update {
                        it.copy(
                            isSyncing = false,
                            errorMessage = err.localizedMessage ?: "Failed to store photo to ${provider.displayName}.",
                        )
                    }
                },
            )
        }
    }

    fun recordSafSavedExport(
        provider: PhotoCloudProvider,
        destUri: Uri,
        sourcePath: String,
        cardId: String,
        cardTitle: String,
    ) {
        val file = File(sourcePath)
        if (!file.exists()) return
        viewModelScope.launch {
            repository.recordPhotoAssetsBatch(
                listOf(
                    PhotoCloudAsset(
                        userId = currentUserId,
                        provider = provider.code,
                        direction = PhotoAssetDirection.UPLOADED.code,
                        fileName = CloudPhotoSyncService.sanitizeFileName(cardTitle.ifBlank { file.nameWithoutExtension }, "png"),
                        cardId = cardId,
                        cardTitle = cardTitle,
                        remoteUrl = destUri.toString(),
                        albumName = provider.defaultAlbum,
                        localPath = sourcePath,
                        mimeType = "image/png",
                        sizeBytes = file.length(),
                    )
                )
            )
            _uiState.update {
                it.copy(statusMessage = "Saved studio photo to ${provider.displayName}.")
            }
        }
    }

    fun deleteAsset(assetId: String) {
        viewModelScope.launch {
            repository.deletePhotoAsset(assetId).onFailure { err ->
                _uiState.update {
                    it.copy(errorMessage = err.localizedMessage ?: "Could not delete sync record.")
                }
            }
        }
    }
}
