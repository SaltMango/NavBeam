package io.github.saltmango.navbeam.viewmodel

import android.content.Intent
import android.net.Uri
import io.github.saltmango.navbeam.core.AppDispatchers
import io.github.saltmango.navbeam.dash.profile.DashProfile
import io.github.saltmango.navbeam.dash.profile.DashProfileSummary
import io.github.saltmango.navbeam.dash.profile.ImportedProfilePayload
import io.github.saltmango.navbeam.dash.profile.UrlSafetyPolicy
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestWatcher
import org.junit.runner.Description
import java.net.URL

@OptIn(ExperimentalCoroutinesApi::class)
class ProfileSetupViewModelTest {

    class MainDispatcherRule(
        val dispatcher: TestDispatcher = StandardTestDispatcher(),
    ) : TestWatcher() {
        override fun starting(description: Description) {
            Dispatchers.setMain(dispatcher)
        }

        override fun finished(description: Description) {
            Dispatchers.resetMain()
        }
    }

    @get:Rule
    val mainRule = MainDispatcherRule()

    private fun testDispatchers(d: CoroutineDispatcher): AppDispatchers = object : AppDispatchers {
        override val main: CoroutineDispatcher = d
        override val io: CoroutineDispatcher = d
        override val default: CoroutineDispatcher = d
        override val location: CoroutineDispatcher = d
        override val rendering: CoroutineDispatcher = d
        override val encoder: CoroutineDispatcher = d
        override val networking: CoroutineDispatcher = d
    }

    private class FakeStore : ProfileStorePort {
        override val activeProfile = MutableStateFlow(DashProfile())
        override val availableProfiles = MutableStateFlow<List<DashProfileSummary>>(emptyList())
        val savedIds = mutableListOf<String>()
        val deletedIds = mutableListOf<String>()

        override fun selectProfile(id: String): Boolean {
            val found = availableProfiles.value.firstOrNull { it.id == id } ?: return false
            activeProfile.value = DashProfile(id = found.id, name = found.name)
            return true
        }

        override fun saveAndActivate(profile: DashProfile): Result<DashProfile> {
            savedIds.add(profile.id)
            activeProfile.value = profile
            availableProfiles.value = (availableProfiles.value.filterNot { it.id == profile.id } +
                DashProfileSummary(id = profile.id, name = profile.name, description = profile.description))
            return Result.success(profile)
        }

        override fun deleteCustomProfile(id: String): Boolean {
            deletedIds.add(id)
            availableProfiles.value = availableProfiles.value.filterNot { it.id == id }
            if (activeProfile.value.id == id) activeProfile.value = DashProfile()
            return true
        }
    }

    private class FakeImportActions : ProfileImportActionsPort {
        override val maxProfileBytes: Int = 64 * 1024
        override val maxUrlLength: Int = 2048
        var urlResult: Result<ImportedProfilePayload> = Result.failure(IllegalStateException("unused"))
        var uriResult: Result<ImportedProfilePayload> = Result.failure(IllegalStateException("unused"))
        var jsonResult: Result<DashProfile> = Result.failure(IllegalStateException("unused"))
        var lastRedactedShare: Boolean? = null

        override suspend fun importFromUri(uri: Uri): Result<ImportedProfilePayload> = uriResult
        override suspend fun importFromUrl(rawUrl: String): Result<ImportedProfilePayload> = urlResult
        override fun validateAndNormalizeUrl(rawUrl: String): Result<URL> =
            UrlSafetyPolicy.validateAndNormalizeUrl(rawUrl)
        override suspend fun parseJson(raw: String): Result<DashProfile> = jsonResult
        override suspend fun createShareIntent(profile: DashProfile, redactPassword: Boolean): Result<Intent> {
            lastRedactedShare = redactPassword
            return Result.success(Intent())
        }
    }

    @Test
    fun `url import validates, stages verification, disconnects active link, and activates`() = runTest {
        val store = FakeStore()
        val actions = FakeImportActions().apply {
            urlResult = Result.success(
                ImportedProfilePayload(
                    profile = DashProfile(id = "h450", name = "Himalayan 450"),
                    sourceLabel = "raw.githubusercontent.com/profile.json",
                )
            )
        }
        var onboardedMarked = false
        val vm = ProfileSetupViewModel(
            store = store,
            importActions = actions,
            markProfileConfigured = { onboardedMarked = true },
            dispatchers = testDispatchers(mainRule.dispatcher),
        )

        vm.openUrlDialog()
        vm.onUrlInputChange("https://github.com/SaltMango/NavBeam/blob/main/DashProfile.json")
        assertEquals("raw.githubusercontent.com", vm.uiState.value.urlPreviewHost)

        vm.importFromUrl()
        advanceUntilIdle()

        assertFalse(vm.uiState.value.urlDialogVisible)
        assertEquals("h450", vm.uiState.value.pendingVerification?.profile?.id)

        var disconnected = false
        vm.activatePendingProfile(
            hasActiveConnection = true,
            onDisconnect = { disconnected = true },
            markOnboarded = true,
        )

        assertTrue(disconnected)
        assertTrue(onboardedMarked)
        assertEquals("h450", store.activeProfile.value.id)
        assertNull(vm.uiState.value.pendingVerification)
    }

    @Test
    fun `switching active profile prompts when dash connection is active`() {
        val store = FakeStore().apply {
            availableProfiles.value = listOf(
                DashProfileSummary(id = "p1", name = "One", description = ""),
                DashProfileSummary(id = "p2", name = "Two", description = ""),
            )
            selectProfile("p1")
        }
        val vm = ProfileSetupViewModel(
            store = store,
            importActions = FakeImportActions(),
            markProfileConfigured = {},
            dispatchers = testDispatchers(mainRule.dispatcher),
        )

        vm.requestSelectProfile("p2", hasActiveConnection = true)
        assertEquals("p2", vm.uiState.value.pendingSwitchProfileId)
        assertEquals("p1", store.activeProfile.value.id)

        var disconnected = false
        vm.confirmSwitchProfile(onDisconnect = { disconnected = true })
        assertTrue(disconnected)
        assertEquals("p2", store.activeProfile.value.id)
        assertNull(vm.uiState.value.pendingSwitchProfileId)
    }

    @Test
    fun `pasteJsonFromClipboard rejects oversized payloads`() {
        val vm = ProfileSetupViewModel(
            store = FakeStore(),
            importActions = FakeImportActions(),
            markProfileConfigured = {},
            dispatchers = testDispatchers(mainRule.dispatcher),
        )

        vm.openPasteDialog()
        vm.pasteJsonFromClipboard("x".repeat(70_000))
        assertTrue(vm.uiState.value.pasteError?.contains("64 KB") == true)
    }
}
