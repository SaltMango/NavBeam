package io.github.saltmango.navbeam.core

import io.github.saltmango.navbeam.system.google_shared.wrapContextWithMapsApiKey
import io.github.saltmango.navbeam.system.google_shared.resolveMapsApiKeyForPackage
import android.content.ComponentName
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.content.pm.ChangedPackages
import android.content.pm.FeatureInfo
import android.content.pm.InstrumentationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.content.pm.PermissionGroupInfo
import android.content.pm.PermissionInfo
import android.content.pm.ProviderInfo
import android.content.pm.ResolveInfo
import android.content.pm.ServiceInfo
import android.content.pm.SharedLibraryInfo
import android.content.pm.VersionedPackage
import android.content.res.Resources
import android.content.res.XmlResourceParser
import android.graphics.Rect
import android.graphics.drawable.Drawable
import android.os.UserHandle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class MapsApiKeyContextTest {

    private companion object {
        const val HOST_PKG = "io.github.saltmango.navbeam"
    }

    @Test
    fun resolveMapsApiKeyForPackage_matchesHostPackageAndTrimsKey() {
        assertEquals(
            "AIzaSyRuntimeKey",
            resolveMapsApiKeyForPackage(HOST_PKG, HOST_PKG) { "  AIzaSyRuntimeKey  " },
        )
    }

    @Test
    fun resolveMapsApiKeyForPackage_returnsNullForBlankKeyOrForeignPackage() {
        assertNull(resolveMapsApiKeyForPackage(HOST_PKG, HOST_PKG) { "" })
        assertNull(resolveMapsApiKeyForPackage(HOST_PKG, HOST_PKG) { "   " })
        assertNull(resolveMapsApiKeyForPackage("com.google.android.gms", HOST_PKG) { "AIzaSyRuntimeKey" })
        assertNull(resolveMapsApiKeyForPackage(null, HOST_PKG) { "AIzaSyRuntimeKey" })
    }

    @Test
    fun wrapContextWithMapsApiKey_isIdempotentAndWrapsApplicationContext() {
        val fakePm = FakePackageManager()
        val rawAppContext = FakeContext(packageName = HOST_PKG, pm = fakePm, appContextProvider = { null })
        val rawActivityContext = FakeContext(packageName = HOST_PKG, pm = fakePm, appContextProvider = { rawAppContext })

        val wrapped = wrapContextWithMapsApiKey(rawActivityContext) { "AIzaSyKey1" }
        assertSame(wrapped, wrapContextWithMapsApiKey(wrapped) { "AIzaSyKey2" })

        val wrappedApp = wrapped.applicationContext
        assertNotSame(rawAppContext, wrappedApp)
        assertSame(wrappedApp, wrappedApp.applicationContext)
        assertNotSame(fakePm, wrapped.packageManager)
        assertNotSame(fakePm, wrappedApp.packageManager)
    }

    @Test
    fun wrappedPackageManager_queriesKeyDynamicallyOnPackageLookups() {
        var currentKey = "  AIzaSyFirst  "
        var providerCalls = 0
        val fakePm = FakePackageManager()
        val rawContext = FakeContext(packageName = HOST_PKG, pm = fakePm, appContextProvider = { null })

        val wrapped = wrapContextWithMapsApiKey(rawContext) {
            providerCalls++
            currentKey
        }

        val hostAppInfo = wrapped.packageManager.getApplicationInfo(HOST_PKG, 0)
        assertEquals(HOST_PKG, hostAppInfo.packageName)
        assertEquals(1, providerCalls)

        val hostPkgInfo = wrapped.packageManager.getPackageInfo(HOST_PKG, 0)
        assertEquals(HOST_PKG, hostPkgInfo.packageName)
        assertEquals(2, providerCalls)

        // Foreign packages never trigger key resolution even if returned by the base PackageManager
        val foreignAppInfo = wrapped.packageManager.getApplicationInfo("com.google.android.gms", 0)
        assertEquals("com.google.android.gms", foreignAppInfo.packageName)
        assertEquals(2, providerCalls)

        currentKey = "AIzaSyUpdated"
        val updatedAppInfo = wrapped.packageManager.getApplicationInfo(HOST_PKG, 0)
        assertEquals(HOST_PKG, updatedAppInfo.packageName)
        assertEquals(3, providerCalls)

        val versionedPkg = VersionedPackage(HOST_PKG, 1L)
        wrapped.packageManager.getPackageInfo(versionedPkg, 0)
        assertSame(versionedPkg, fakePm.lastVersionedPackage)
        assertEquals(4, providerCalls)
    }

    private class FakeContext(
        private val packageName: String,
        private val pm: PackageManager,
        private val appContextProvider: () -> Context?,
    ) : ContextWrapper(null) {
        override fun getPackageName(): String = packageName
        override fun getPackageManager(): PackageManager = pm
        override fun getApplicationContext(): Context = appContextProvider() ?: this
    }

    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
    private class FakePackageManager : PackageManager() {
        var lastVersionedPackage: VersionedPackage? = null

        override fun getApplicationInfo(packageName: String, flags: Int): ApplicationInfo =
            ApplicationInfo().apply { this.packageName = packageName }

        override fun getPackageInfo(packageName: String, flags: Int): PackageInfo =
            PackageInfo().apply {
                this.packageName = packageName
                this.applicationInfo = ApplicationInfo().apply { this.packageName = packageName }
            }

        override fun getPackageInfo(versionedPackage: VersionedPackage, flags: Int): PackageInfo {
            lastVersionedPackage = versionedPackage
            return getPackageInfo(HOST_PKG, flags)
        }

        override fun addPackageToPreferred(packageName: String) = Unit
        override fun addPermission(info: PermissionInfo): Boolean = false
        override fun addPermissionAsync(info: PermissionInfo): Boolean = false
        override fun addPreferredActivity(
            filter: IntentFilter,
            match: Int,
            set: Array<out ComponentName>?,
            activity: ComponentName,
        ) = Unit
        override fun canRequestPackageInstalls(): Boolean = false
        override fun canonicalToCurrentPackageNames(packageNames: Array<out String>): Array<String> = emptyArray()
        override fun checkPermission(permName: String, packageName: String): Int = PERMISSION_DENIED
        override fun checkSignatures(uid1: Int, uid2: Int): Int = SIGNATURE_NO_MATCH
        override fun checkSignatures(packageName1: String, packageName2: String): Int = SIGNATURE_NO_MATCH
        override fun clearInstantAppCookie() = Unit
        override fun clearPackagePreferredActivities(packageName: String) = Unit
        override fun currentToCanonicalPackageNames(packageNames: Array<out String>): Array<String> = emptyArray()
        override fun extendVerificationTimeout(id: Int, verificationCodeAtTimeout: Int, millisecondsToDelay: Long) = Unit
        override fun getActivityBanner(activityName: ComponentName): Drawable? = null
        override fun getActivityBanner(intent: Intent): Drawable? = null
        override fun getActivityIcon(activityName: ComponentName): Drawable = throw NotImplementedError()
        override fun getActivityIcon(intent: Intent): Drawable = throw NotImplementedError()
        override fun getActivityInfo(component: ComponentName, flags: Int): ActivityInfo = ActivityInfo()
        override fun getActivityLogo(activityName: ComponentName): Drawable? = null
        override fun getActivityLogo(intent: Intent): Drawable? = null
        override fun getAllPermissionGroups(flags: Int): MutableList<PermissionGroupInfo> = mutableListOf()
        override fun getApplicationBanner(info: ApplicationInfo): Drawable? = null
        override fun getApplicationBanner(packageName: String): Drawable? = null
        override fun getApplicationEnabledSetting(packageName: String): Int = COMPONENT_ENABLED_STATE_DEFAULT
        override fun getApplicationIcon(info: ApplicationInfo): Drawable = throw NotImplementedError()
        override fun getApplicationIcon(packageName: String): Drawable = throw NotImplementedError()
        override fun getApplicationLabel(info: ApplicationInfo): CharSequence = ""
        override fun getApplicationLogo(info: ApplicationInfo): Drawable? = null
        override fun getApplicationLogo(packageName: String): Drawable? = null
        override fun getChangedPackages(sequenceNumber: Int): ChangedPackages? = null
        override fun getComponentEnabledSetting(componentName: ComponentName): Int = COMPONENT_ENABLED_STATE_DEFAULT
        override fun getDefaultActivityIcon(): Drawable = throw NotImplementedError()
        override fun getDrawable(packageName: String, resid: Int, appInfo: ApplicationInfo?): Drawable? = null
        override fun getInstalledApplications(flags: Int): MutableList<ApplicationInfo> = mutableListOf()
        override fun getInstalledPackages(flags: Int): MutableList<PackageInfo> = mutableListOf()
        override fun getInstallerPackageName(packageName: String): String? = null
        override fun getInstantAppCookie(): ByteArray = byteArrayOf()
        override fun getInstantAppCookieMaxBytes(): Int = 0
        override fun getInstrumentationInfo(className: ComponentName, flags: Int): InstrumentationInfo = InstrumentationInfo()
        override fun getLaunchIntentForPackage(packageName: String): Intent? = null
        override fun getLeanbackLaunchIntentForPackage(packageName: String): Intent? = null
        override fun getNameForUid(uid: Int): String? = null
        override fun getPackageGids(packageName: String): IntArray = intArrayOf()
        override fun getPackageGids(packageName: String, flags: Int): IntArray = intArrayOf()
        override fun getPackageInstaller(): PackageInstaller = throw NotImplementedError()
        override fun getPackageUid(packageName: String, flags: Int): Int = 0
        override fun getPackagesForUid(uid: Int): Array<String>? = null
        override fun getPackagesHoldingPermissions(permissions: Array<out String>, flags: Int): MutableList<PackageInfo> = mutableListOf()
        override fun getPermissionGroupInfo(groupName: String, flags: Int): PermissionGroupInfo = PermissionGroupInfo()
        override fun getPermissionInfo(permName: String, flags: Int): PermissionInfo = PermissionInfo()
        override fun getPreferredActivities(
            outFilters: MutableList<IntentFilter>,
            outActivities: MutableList<ComponentName>,
            packageName: String?,
        ): Int = 0
        override fun getPreferredPackages(flags: Int): MutableList<PackageInfo> = mutableListOf()
        override fun getProviderInfo(component: ComponentName, flags: Int): ProviderInfo = ProviderInfo()
        override fun getReceiverInfo(component: ComponentName, flags: Int): ActivityInfo = ActivityInfo()
        override fun getResourcesForActivity(activityName: ComponentName): Resources = throw NotImplementedError()
        override fun getResourcesForApplication(app: ApplicationInfo): Resources = throw NotImplementedError()
        override fun getResourcesForApplication(packageName: String): Resources = throw NotImplementedError()
        override fun getServiceInfo(component: ComponentName, flags: Int): ServiceInfo = ServiceInfo()
        override fun getSharedLibraries(flags: Int): MutableList<SharedLibraryInfo> = mutableListOf()
        override fun getSystemAvailableFeatures(): Array<FeatureInfo> = emptyArray()
        override fun getSystemSharedLibraryNames(): Array<String>? = null
        override fun getText(packageName: String, resid: Int, appInfo: ApplicationInfo?): CharSequence? = null
        override fun getUserBadgedDrawableForDensity(
            drawable: Drawable,
            user: UserHandle,
            badgeLocation: Rect?,
            badgeDensity: Int,
        ): Drawable = drawable
        override fun getUserBadgedIcon(drawable: Drawable, user: UserHandle): Drawable = drawable
        override fun getUserBadgedLabel(label: CharSequence, user: UserHandle): CharSequence = label
        override fun getXml(packageName: String, resid: Int, appInfo: ApplicationInfo?): XmlResourceParser? = null
        override fun hasSystemFeature(featureName: String): Boolean = false
        override fun hasSystemFeature(featureName: String, version: Int): Boolean = false
        override fun isInstantApp(): Boolean = false
        override fun isInstantApp(packageName: String): Boolean = false
        override fun isPermissionRevokedByPolicy(permName: String, packageName: String): Boolean = false
        override fun isSafeMode(): Boolean = false
        override fun queryBroadcastReceivers(intent: Intent, flags: Int): MutableList<ResolveInfo> = mutableListOf()
        override fun queryContentProviders(processName: String?, uid: Int, flags: Int): MutableList<ProviderInfo> = mutableListOf()
        override fun queryInstrumentation(targetPackage: String, flags: Int): MutableList<InstrumentationInfo> = mutableListOf()
        override fun queryIntentActivities(intent: Intent, flags: Int): MutableList<ResolveInfo> = mutableListOf()
        override fun queryIntentActivityOptions(
            caller: ComponentName?,
            specifics: Array<out Intent>?,
            intent: Intent,
            flags: Int,
        ): MutableList<ResolveInfo> = mutableListOf()
        override fun queryIntentContentProviders(intent: Intent, flags: Int): MutableList<ResolveInfo> = mutableListOf()
        override fun queryIntentServices(intent: Intent, flags: Int): MutableList<ResolveInfo> = mutableListOf()
        override fun queryPermissionsByGroup(permissionGroup: String?, flags: Int): MutableList<PermissionInfo> = mutableListOf()
        override fun removePackageFromPreferred(packageName: String) = Unit
        override fun removePermission(permName: String) = Unit
        override fun resolveActivity(intent: Intent, flags: Int): ResolveInfo? = null
        override fun resolveContentProvider(authority: String, flags: Int): ProviderInfo? = null
        override fun resolveService(intent: Intent, flags: Int): ResolveInfo? = null
        override fun setApplicationCategoryHint(packageName: String, categoryHint: Int) = Unit
        override fun setApplicationEnabledSetting(packageName: String, newState: Int, flags: Int) = Unit
        override fun setComponentEnabledSetting(componentName: ComponentName, newState: Int, flags: Int) = Unit
        override fun setInstallerPackageName(targetPackage: String, installerPackageName: String?) = Unit
        override fun updateInstantAppCookie(cookie: ByteArray?) = Unit
        override fun verifyPendingInstall(id: Int, verificationCode: Int) = Unit
    }
}
