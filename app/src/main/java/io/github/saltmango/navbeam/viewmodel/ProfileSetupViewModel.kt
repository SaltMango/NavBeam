package io.github.saltmango.navbeam.viewmodel

import android.content.Intent
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.saltmango.navbeam.core.AppDispatchers
import io.github.saltmango.navbeam.dash.profile.DashProfile
import io.github.saltmango.navbeam.dash.profile.DashProfileJsonCodec
import io.github.saltmango.navbeam.dash.profile.DashProfileSummary
import io.github.saltmango.navbeam.dash.profile.ImportedProfilePayload
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.URL

data class PendingProfileImport(
    val profile: DashProfile,
    val sourceLabel: String,
)

data class ProfileSetupUiState(
    val isImportingFile: Boolean = false,
    val isImportingUrl: Boolean = false,
    val importError: String? = null,
    val pendingVerification: PendingProfileImport? = null,
    val pasteDialogVisible: Boolean = false,
    val pastedJson: String = "",
    val pasteError: String? = null,
    val urlDialogVisible: Boolean = false,
    val urlInput: String = "",
    val urlPreviewHost: String? = null,
    val urlError: String? = null,
    val pendingSwitchProfileId: String? = null,
    val sharePasswordDialogVisible: Boolean = false,
)

sealed interface ProfileSetupEvent {
    data class ShowToast(val message: String) : ProfileSetupEvent
    data class LaunchIntent(val intent: Intent, val fallbackToast: String? = null) : ProfileSetupEvent
    data class Activated(val profile: DashProfile) : ProfileSetupEvent
}

interface ProfileStorePort {
    val activeProfile: StateFlow<DashProfile>
    val availableProfiles: StateFlow<List<DashProfileSummary>>
    fun selectProfile(id: String): Boolean
    fun saveAndActivate(profile: DashProfile): Result<DashProfile>
    fun deleteCustomProfile(id: String): Boolean
}

interface ProfileImportActionsPort {
    val maxProfileBytes: Int
    val maxUrlLength: Int
    suspend fun importFromUri(uri: Uri): Result<ImportedProfilePayload>
    suspend fun importFromUrl(rawUrl: String): Result<ImportedProfilePayload>
    fun validateAndNormalizeUrl(rawUrl: String): Result<URL>
    suspend fun parseJson(raw: String): Result<DashProfile>
    suspend fun createShareIntent(profile: DashProfile, redactPassword: Boolean): Result<Intent>
}

/**
 * Coordinates hardware profile browsing, file/URL/clipboard import, schema verification,
 * switching, deletion, and `.navbeam` sharing without exposing storage or importers to UI.
 */
class ProfileSetupViewModel(
    private val store: ProfileStorePort,
    private val importActions: ProfileImportActionsPort,
    private val markProfileConfigured: () -> Unit,
    private val dispatchers: AppDispatchers = AppDispatchers,
) : ViewModel() {

    val activeProfile: StateFlow<DashProfile> = store.activeProfile
    val availableProfiles: StateFlow<List<DashProfileSummary>> = store.availableProfiles

    private val _uiState = MutableStateFlow(ProfileSetupUiState())
    val uiState: StateFlow<ProfileSetupUiState> = _uiState.asStateFlow()

    private val _events = MutableSharedFlow<ProfileSetupEvent>(extraBufferCapacity = 8)
    val events: SharedFlow<ProfileSetupEvent> = _events.asSharedFlow()

    fun consumeIncomingImport(state: IncomingProfileImportState, onConsumed: () -> Unit) {
        when (state) {
            is IncomingProfileImportState.UrlPrompt -> {
                _uiState.update {
                    it.copy(
                        importError = null,
                        urlError = null,
                        urlInput = state.normalizedUrl,
                        urlPreviewHost = state.targetHost,
                        urlDialogVisible = true,
                    )
                }
                onConsumed()
            }
            is IncomingProfileImportState.Ready -> {
                _uiState.update {
                    it.copy(
                        importError = null,
                        pendingVerification = PendingProfileImport(
                            profile = state.profile,
                            sourceLabel = state.sourceLabel,
                        ),
                    )
                }
                onConsumed()
            }
            is IncomingProfileImportState.Error -> {
                _uiState.update { it.copy(importError = state.message) }
                onConsumed()
            }
            IncomingProfileImportState.Idle,
            is IncomingProfileImportState.Loading -> Unit
        }
    }

    fun dismissImportError() {
        _uiState.update { it.copy(importError = null) }
    }

    fun importFromUri(uri: Uri) {
        _uiState.update { it.copy(isImportingFile = true, importError = null) }
        viewModelScope.launch {
            val outcome = withContext(dispatchers.networking) {
                importActions.importFromUri(uri)
            }
            outcome.onSuccess { imported ->
                _uiState.update {
                    it.copy(
                        isImportingFile = false,
                        importError = null,
                        pendingVerification = PendingProfileImport(
                            profile = imported.profile,
                            sourceLabel = imported.sourceLabel,
                        ),
                    )
                }
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        isImportingFile = false,
                        importError = err.message ?: "Failed to parse profile JSON.",
                    )
                }
            }
        }
    }

    fun openPasteDialog() {
        _uiState.update { it.copy(pasteDialogVisible = true, pasteError = null) }
    }

    fun dismissPasteDialog() {
        _uiState.update { it.copy(pasteDialogVisible = false) }
    }

    fun onPastedJsonChange(value: String) {
        _uiState.update { it.copy(pastedJson = value, pasteError = null) }
    }

    fun pasteJsonFromClipboard(clipText: String?) {
        if (clipText.isNullOrBlank()) {
            _uiState.update { it.copy(pasteError = "Clipboard is empty.") }
        } else if (clipText.toByteArray(Charsets.UTF_8).size > importActions.maxProfileBytes) {
            _uiState.update { it.copy(pasteError = "Clipboard text exceeds 64 KB limit.") }
        } else {
            _uiState.update { it.copy(pastedJson = clipText, pasteError = null) }
        }
    }

    fun validatePastedJson() {
        val raw = _uiState.value.pastedJson
        viewModelScope.launch {
            val result = withContext(dispatchers.networking) {
                importActions.parseJson(raw)
            }
            result.onSuccess { parsed ->
                _uiState.update {
                    it.copy(
                        pasteError = null,
                        pasteDialogVisible = false,
                        pastedJson = "",
                        pendingVerification = PendingProfileImport(
                            profile = parsed,
                            sourceLabel = "Pasted JSON",
                        ),
                    )
                }
            }.onFailure { err ->
                _uiState.update {
                    it.copy(pasteError = err.message ?: "Invalid profile JSON.")
                }
            }
        }
    }

    fun openUrlDialog() {
        _uiState.update { it.copy(urlDialogVisible = true, urlError = null) }
    }

    fun dismissUrlDialog() {
        if (!_uiState.value.isImportingUrl) {
            _uiState.update { it.copy(urlDialogVisible = false) }
        }
    }

    fun onUrlInputChange(value: String) {
        val host = importActions.validateAndNormalizeUrl(value).getOrNull()?.host
        _uiState.update { it.copy(urlInput = value, urlPreviewHost = host, urlError = null) }
    }

    fun pasteUrlFromClipboard(clipText: String?) {
        val trimmed = clipText?.trim()
        if (trimmed.isNullOrBlank()) {
            _uiState.update { it.copy(urlError = "Clipboard is empty.") }
        } else if (trimmed.length > importActions.maxUrlLength) {
            _uiState.update {
                it.copy(urlError = "URL exceeds maximum length of ${importActions.maxUrlLength} characters.")
            }
        } else {
            val host = importActions.validateAndNormalizeUrl(trimmed).getOrNull()?.host
            _uiState.update { it.copy(urlInput = trimmed, urlPreviewHost = host, urlError = null) }
        }
    }

    fun importFromUrl() {
        val candidateUrl = _uiState.value.urlInput
        _uiState.update { it.copy(isImportingUrl = true, urlError = null) }
        viewModelScope.launch {
            val result = withContext(dispatchers.networking) {
                importActions.importFromUrl(candidateUrl)
            }
            result.onSuccess { imported ->
                _uiState.update {
                    it.copy(
                        isImportingUrl = false,
                        urlError = null,
                        urlDialogVisible = false,
                        urlInput = "",
                        urlPreviewHost = null,
                        pendingVerification = PendingProfileImport(
                            profile = imported.profile,
                            sourceLabel = imported.sourceLabel,
                        ),
                    )
                }
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        isImportingUrl = false,
                        urlError = err.message ?: "Unable to import profile from URL.",
                    )
                }
            }
        }
    }

    fun dismissPendingVerification() {
        _uiState.update { it.copy(pendingVerification = null) }
    }

    fun activatePendingProfile(
        hasActiveConnection: Boolean,
        onDisconnect: () -> Unit,
        markOnboarded: Boolean = false,
    ) {
        val pending = _uiState.value.pendingVerification ?: return
        if (hasActiveConnection) {
            onDisconnect()
        }
        store.saveAndActivate(pending.profile)
            .onSuccess { activated ->
                if (markOnboarded) {
                    markProfileConfigured()
                }
                _uiState.update { it.copy(pendingVerification = null, importError = null) }
                _events.tryEmit(ProfileSetupEvent.ShowToast("Profile '${activated.name}' activated"))
                _events.tryEmit(ProfileSetupEvent.Activated(activated))
            }
            .onFailure { err ->
                _uiState.update {
                    it.copy(
                        importError = err.message ?: "Failed to save profile.",
                        pendingVerification = null,
                    )
                }
            }
    }

    fun requestSelectProfile(id: String, hasActiveConnection: Boolean) {
        val isSelected = activeProfile.value.id == id
        if (hasActiveConnection && !isSelected) {
            _uiState.update { it.copy(pendingSwitchProfileId = id) }
        } else {
            store.selectProfile(id)
        }
    }

    fun confirmSwitchProfile(onDisconnect: () -> Unit) {
        val targetId = _uiState.value.pendingSwitchProfileId ?: return
        onDisconnect()
        store.selectProfile(targetId)
        _uiState.update { it.copy(pendingSwitchProfileId = null) }
    }

    fun dismissSwitchProfile() {
        _uiState.update { it.copy(pendingSwitchProfileId = null) }
    }

    fun deleteProfile(id: String, hasActiveConnection: Boolean, onDisconnect: () -> Unit) {
        val isSelected = activeProfile.value.id == id
        if (isSelected && hasActiveConnection) {
            onDisconnect()
        }
        store.deleteCustomProfile(id)
    }

    fun requestShareActiveProfile() {
        val current = activeProfile.value
        if (!current.isConfigured) return
        if (current.network.defaultPassword.isNotBlank() &&
            current.network.defaultPassword != "CHANGE_ME_123"
        ) {
            _uiState.update { it.copy(sharePasswordDialogVisible = true) }
        } else {
            shareActiveProfile(redactPassword = false)
        }
    }

    fun dismissSharePasswordDialog() {
        _uiState.update { it.copy(sharePasswordDialogVisible = false) }
    }

    fun shareActiveProfile(redactPassword: Boolean) {
        _uiState.update { it.copy(sharePasswordDialogVisible = false) }
        val current = activeProfile.value
        if (!current.isConfigured) return
        val snapshot = if (redactPassword && current.network.defaultPassword.isNotBlank()) {
            current.copy(
                network = current.network.copy(defaultPassword = "CHANGE_ME_123")
            )
        } else {
            current
        }
        viewModelScope.launch {
            val intentResult = withContext(dispatchers.networking) {
                importActions.createShareIntent(snapshot, redactPassword)
            }
            intentResult.onSuccess { intent ->
                _events.tryEmit(
                    ProfileSetupEvent.LaunchIntent(
                        intent = intent,
                        fallbackToast = "No app available to share file.",
                    )
                )
            }.onFailure { err ->
                _events.tryEmit(ProfileSetupEvent.ShowToast("Share failed: ${err.message}"))
            }
        }
    }

    companion object {
        fun redactPreviewBytesLimit(): Int = DashProfileJsonCodec.MAX_PROFILE_BYTES
    }
}
