package io.github.saltmango.navbeam

import android.app.Application
import android.content.ComponentName
import android.os.Build
import android.service.notification.NotificationListenerService
import io.github.saltmango.navbeam.core.AndroidAppLogger
import io.github.saltmango.navbeam.core.AppContainer
import io.github.saltmango.navbeam.core.MapsKeyManager
import io.github.saltmango.navbeam.dash.profile.DashProfileRepository
import io.github.saltmango.navbeam.diagnostics.CrashGuard
import io.github.saltmango.navbeam.diagnostics.DiagLogStore
import io.github.saltmango.navbeam.diagnostics.ExitInfoCollector
import io.github.saltmango.navbeam.media.MediaInfoProvider
import io.github.saltmango.navbeam.media.NavBeamNotificationListener
import org.mapsforge.map.android.graphics.AndroidGraphicFactory

class NavBeamApplication : Application() {
    val container: AppContainer by lazy { AppContainer(this) }

    override fun onCreate() {
        super.onCreate()
        AndroidGraphicFactory.createInstance(this)
        AndroidAppLogger.install(
            onDiag = DiagLogStore::log,
            onEvent = DiagLogStore::logEvent,
            onNonFatal = { where, tr -> DiagLogStore.recordNonFatal(tr, where) },
        )
        // Initialize Dash hardware & protocol profiles
        DashProfileRepository.init(this)
        // Initialize Maps & Places via MapsKeyManager
        MapsKeyManager.applyKey(this)
        // Hash the installed APK off-thread so the build identity is ready to stamp into ride logs.
        DiagLogStore.warmApkSha12(this, container.applicationScope, container.appDispatchers)
        // Initialize local-only diagnostics storage, crash guard, and abnormal exit collector.
        DiagLogStore.init(this)
        CrashGuard.install(this)
        ExitInfoCollector.arm(this, container.applicationScope, container.appDispatchers)
        ExitInfoCollector.collect(this)
        // Reinstalling an APK leaves the NotificationListenerService unbound even though the grant
        // persists, so request a rebind on every launch.
        rebindNotificationListener()
    }

    private fun rebindNotificationListener() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return
        runCatching {
            if (MediaInfoProvider.isAccessGranted(this)) {
                NotificationListenerService.requestRebind(
                    ComponentName(this, NavBeamNotificationListener::class.java)
                )
            }
        }
    }
}
