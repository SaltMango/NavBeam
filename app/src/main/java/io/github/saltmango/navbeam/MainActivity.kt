package io.github.saltmango.navbeam

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.core.content.IntentCompat
import io.github.saltmango.navbeam.ui.navigation.AppNavigation
import io.github.saltmango.navbeam.viewmodel.AppViewModel
import io.github.saltmango.navbeam.viewmodel.NavBeamViewModelFactory
import io.github.saltmango.navbeam.viewmodel.RouteViewModel

class MainActivity : ComponentActivity() {
    private val appViewModel: AppViewModel by viewModels { NavBeamViewModelFactory }
    private val routeViewModel: RouteViewModel by viewModels { NavBeamViewModelFactory }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        Log.w("Looog", "MainActivity onCreate")

        if (savedInstanceState == null) {
            handleIntent(intent)
        }
        setContent {
            // Root composable. AppNavigation handles internal padding and theming.
            AppNavigation(
                appViewModel = appViewModel,
                routeViewModel = routeViewModel,
            )
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        if (intent == null) return
        if ((intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) != 0) return
        when (intent.action) {
            Intent.ACTION_SEND -> {
                val streamUri = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
                    ?: intent.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.uri
                if (streamUri != null) {
                    appViewModel.importProfileFromUri(streamUri)
                } else if (intent.type?.startsWith("text/") == true || intent.hasExtra(Intent.EXTRA_TEXT)) {
                    val text = intent.getStringExtra(Intent.EXTRA_TEXT) ?: return
                    val subject = intent.getStringExtra(Intent.EXTRA_SUBJECT)
                    routeViewModel.handleSharedText(text, subject)
                }
            }
            Intent.ACTION_VIEW -> {
                val uri = intent.data ?: return
                val scheme = uri.scheme?.lowercase()
                when {
                    scheme == "navbeam" && uri.host?.lowercase() == "import" -> {
                        val targetUrl = uri.getQueryParameter("url").orEmpty()
                        appViewModel.prepareProfileUrlImport(targetUrl)
                    }
                    scheme == "http" || scheme == "https" || scheme == "geo" -> {
                        routeViewModel.handleSharedText(uri.toString())
                    }
                    scheme == "content" || scheme == "file" -> {
                        appViewModel.importProfileFromUri(uri)
                    }
                }
            }
        }
    }
}
