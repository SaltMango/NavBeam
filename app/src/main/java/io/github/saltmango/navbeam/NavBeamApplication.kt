package io.github.saltmango.navbeam

import android.app.Application
import android.content.ComponentName
import android.os.Build
import android.service.notification.NotificationListenerService
import io.github.saltmango.navbeam.core.AndroidAppLogger
import io.github.saltmango.navbeam.core.AppContainer
import io.github.saltmango.navbeam.dash.profile.DashProfileRepository
import io.github.saltmango.navbeam.diagnostics.CrashGuard
import io.github.saltmango.navbeam.diagnostics.DiagLogStore
import io.github.saltmango.navbeam.diagnostics.ExitInfoCollector
import io.github.saltmango.navbeam.media.MediaInfoProvider
import io.github.saltmango.navbeam.media.NavBeamNotificationListener

class NavBeamApplication : Application() {
    val container: AppContainer by lazy { AppContainer(this) }

    override fun onCreate() {
        super.onCreate()
        AndroidAppLogger.install(
            onDiag = DiagLogStore::log,
            onEvent = DiagLogStore::logEvent,
            onNonFatal = { where, tr -> DiagLogStore.recordNonFatal(tr, where) },
        )
        // Install crash guard and diagnostics storage before repository/map initialization
        // so startup failures are captured locally.
        DiagLogStore.init(this)
        CrashGuard.install(this)
        // Initialize Dash hardware & protocol profiles
        DashProfileRepository.init(this)
        container.mapSystems.activeSystem.value.applyConfig()
        // Hash the installed APK off-thread so the build identity is ready to stamp into ride logs.
        DiagLogStore.warmApkSha12(this, container.applicationScope, container.appDispatchers)
        ExitInfoCollector.arm(this, container.applicationScope, container.appDispatchers)
        ExitInfoCollector.collect(this)
        // Reinstalling an APK leaves the NotificationListenerService unbound even though the grant
        // persists, so request a rebind on every launch.
        rebindNotificationListener()
    }

    override fun onTerminate() {
        container.voiceManager.shutdown()
        container.mapSystems.release()
        super.onTerminate()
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
