package io.github.saltmango.navbeam.dash.profile

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class DashProfileRepositoryTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @After
    fun tearDown() {
        DashProfileRepository.resetForTest()
    }

    private fun bundledAssetFile(): File {
        val fromModuleRoot = File("src/main/assets/${DashProfileRepository.DEFAULT_PROFILE_ASSET}")
        val fromProjectRoot = File("app/src/main/assets/${DashProfileRepository.DEFAULT_PROFILE_ASSET}")
        return when {
            fromModuleRoot.isFile -> fromModuleRoot
            fromProjectRoot.isFile -> fromProjectRoot
            else -> error("Bundled profile asset not found at ${DashProfileRepository.DEFAULT_PROFILE_ASSET}")
        }
    }

    private fun loadBundledProfile(): DashProfile =
        bundledAssetFile().inputStream().use { stream ->
            DashProfileJsonCodec.fromStream(stream).getOrThrow()
        }

    @Test
    fun bundledAsset_parsesAndPassesValidation() {
        val profile = loadBundledProfile()
        DashProfileValidator.validate(profile)

        assertEquals("standard_k1g", profile.id)
        assertEquals("Standard K1G TFT (FW 11.63)", profile.name)
        assertEquals("11.63", profile.firmwareVersion)
        assertEquals(526, profile.display.width)
        assertEquals(300, profile.display.height)
        assertEquals(DisplayShape.CIRCLE, profile.display.shape)
        assertEquals("K1G ", profile.protocol.magic)
        assertEquals("RSA_AES_256", profile.protocol.authType)
        assertEquals("192.168.1.1", profile.network.gatewayIp)
        assertEquals("RE_", profile.network.defaultSsidPrefix)
        assertEquals(2000, profile.network.controlTxPort)
        assertEquals(2002, profile.network.controlRxPort)
        assertEquals(5000, profile.network.videoRtpPort)
        assertEquals(6, profile.inputs.size)
        assertTrue(profile.maneuvers.isNotEmpty())
    }

    @Test
    fun firstRun_emptyDir_seedsBundledProfileAndMarksSeeded() {
        val profilesDir = tempFolder.newFolder("profiles")
        val assetFile = bundledAssetFile()
        var markedSeeded = false

        DashProfileRepository.configureForTest(
            profilesDir = profilesDir,
            bundledSeeded = false,
            bundledStream = { assetFile.inputStream() },
            onMarkSeeded = { markedSeeded = true },
        )

        assertTrue(markedSeeded)
        assertTrue(DashProfileRepository.hasProfile())
        assertEquals("standard_k1g", DashProfileRepository.activeProfile.value.id)
        assertEquals(1, DashProfileRepository.availableProfiles.value.size)
        assertTrue(File(profilesDir, "standard_k1g.json").isFile)
    }

    @Test
    fun deleteSeededProfile_clearsActiveAndDoesNotReseedAfterRestart() {
        val profilesDir = tempFolder.newFolder("profiles")
        val assetFile = bundledAssetFile()
        var markedSeeded = false

        DashProfileRepository.configureForTest(
            profilesDir = profilesDir,
            bundledSeeded = false,
            bundledStream = { assetFile.inputStream() },
            onMarkSeeded = { markedSeeded = true },
        )
        assertTrue(markedSeeded)

        assertTrue(DashProfileRepository.deleteCustomProfile("standard_k1g"))
        assertFalse(DashProfileRepository.hasProfile())
        assertTrue(DashProfileRepository.availableProfiles.value.isEmpty())

        // Simulating app restart after the user deleted the seeded profile.
        DashProfileRepository.configureForTest(
            profilesDir = profilesDir,
            bundledSeeded = true,
            bundledStream = { assetFile.inputStream() },
        )
        assertFalse(DashProfileRepository.hasProfile())
        assertTrue(DashProfileRepository.availableProfiles.value.isEmpty())
    }

    @Test
    fun firstRun_withExistingUserProfile_doesNotInjectBundledProfile() {
        val profilesDir = tempFolder.newFolder("profiles")
        val assetFile = bundledAssetFile()
        val bundled = loadBundledProfile()
        val existing = bundled.copy(
            id = "user_dash",
            name = "Existing User Dash",
        )
        File(profilesDir, "user_dash.json").writeText(DashProfileJsonCodec.toJson(existing))
        var markedSeeded = false

        DashProfileRepository.configureForTest(
            profilesDir = profilesDir,
            bundledSeeded = false,
            bundledStream = { assetFile.inputStream() },
            onMarkSeeded = { markedSeeded = true },
        )

        assertTrue(markedSeeded)
        assertEquals("user_dash", DashProfileRepository.activeProfile.value.id)
        assertEquals(listOf("user_dash"), DashProfileRepository.availableProfiles.value.map { it.id })
    }

    @Test
    fun userUploadedProfile_takesPrecedenceAndPersistsAcrossRestart() {
        val profilesDir = tempFolder.newFolder("profiles")
        val assetFile = bundledAssetFile()
        val bundled = loadBundledProfile()

        DashProfileRepository.configureForTest(
            profilesDir = profilesDir,
            bundledSeeded = false,
            bundledStream = { assetFile.inputStream() },
        )

        val custom = bundled.copy(
            id = "custom_dash",
            name = "Rider Custom Dash",
            display = bundled.display.copy(width = 640, height = 360),
        )
        assertTrue(DashProfileRepository.saveAndActivate(custom).isSuccess)
        assertEquals("custom_dash", DashProfileRepository.activeProfile.value.id)

        DashProfileRepository.configureForTest(
            profilesDir = profilesDir,
            bundledSeeded = true,
            bundledStream = { assetFile.inputStream() },
            savedId = "custom_dash",
        )
        assertEquals("custom_dash", DashProfileRepository.activeProfile.value.id)

        assertTrue(DashProfileRepository.deleteCustomProfile("custom_dash"))
        assertEquals("standard_k1g", DashProfileRepository.activeProfile.value.id)
    }

    @Test
    fun userUploadWithSameId_replacesSeededProfile() {
        val profilesDir = tempFolder.newFolder("profiles")
        val assetFile = bundledAssetFile()
        val bundled = loadBundledProfile()

        DashProfileRepository.configureForTest(
            profilesDir = profilesDir,
            bundledSeeded = false,
            bundledStream = { assetFile.inputStream() },
        )

        val overrideProfile = bundled.copy(
            name = "Custom K1G Override",
            display = bundled.display.copy(activeBitrateBps = 350_000),
        )
        assertTrue(DashProfileRepository.saveAndActivate(overrideProfile).isSuccess)
        assertEquals("Custom K1G Override", DashProfileRepository.activeProfile.value.name)
        assertEquals(350_000, DashProfileRepository.activeProfile.value.display.activeBitrateBps)
        assertEquals(1, DashProfileRepository.availableProfiles.value.size)

        assertTrue(DashProfileRepository.deleteCustomProfile("standard_k1g"))
        assertFalse(DashProfileRepository.hasProfile())
        assertTrue(DashProfileRepository.availableProfiles.value.isEmpty())
    }

    @Test
    fun legacySeededStandardK1g_migratesDashPrefixToRe() {
        val profilesDir = tempFolder.newFolder("profiles")
        val assetFile = bundledAssetFile()
        val legacy = loadBundledProfile().let {
            it.copy(network = it.network.copy(defaultSsidPrefix = "DASH_"))
        }
        File(profilesDir, "standard_k1g.json").writeText(
            DashProfileJsonCodec.toJson(legacy),
            Charsets.UTF_8,
        )

        DashProfileRepository.configureForTest(
            profilesDir = profilesDir,
            bundledSeeded = true,
            bundledStream = { assetFile.inputStream() },
            savedId = "standard_k1g",
        )

        assertEquals("RE_", DashProfileRepository.activeProfile.value.network.defaultSsidPrefix)
    }
}
