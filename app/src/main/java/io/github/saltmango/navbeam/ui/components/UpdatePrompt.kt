package io.github.saltmango.navbeam.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.saltmango.navbeam.updates.ApkInstaller
import io.github.saltmango.navbeam.updates.GitHubReleaseClient
import io.github.saltmango.navbeam.ui.theme.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Drop-in overlay: checks GitHub Releases once when the app opens and, if a newer version is
 * out, shows a dialog with the changelog + a one-tap Update (download → system installer).
 * Renders nothing until/unless an update is found. Safe to place at the app root.
 */
@Composable
fun UpdatePrompt() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val colors = NavBeamTheme.colors

    var release by remember { mutableStateOf<GitHubReleaseClient.ReleaseInfo?>(null) }
    var dismissed by remember { mutableStateOf(false) }
    var downloading by remember { mutableStateOf(false) }
    var progress by remember { mutableFloatStateOf(0f) }
    var failed by remember { mutableStateOf(false) }

    // One background check per app open. Offer by APK checksum when the release publishes one,
    // else by version (see GitHubReleaseClient.shouldOffer) — so the prompt reflects the actual
    // installed build, not just the version string.
    LaunchedEffect(Unit) {
        val latest = withContext(Dispatchers.IO) { GitHubReleaseClient.fetchLatest() }
        if (latest != null && GitHubReleaseClient.shouldOffer(context, latest)) {
            release = latest
        }
    }

    val r = release ?: return
    if (dismissed) return

    AlertDialog(
        onDismissRequest = { if (!downloading) dismissed = true },
        containerColor = colors.surf1,
        titleContentColor = colors.textHi,
        textContentColor = colors.textMid,
        title = {
            Text(
                "Update available",
                color = colors.textHi,
                fontWeight = FontWeight.Bold,
                fontFamily = GeistFamily,
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    "NavBeam ${r.versionName}",
                    color = colors.primary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    fontFamily = GeistFamily,
                )
                if (r.notes.isNotBlank()) {
                    Column(
                        Modifier
                            .heightIn(max = 280.dp)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Text(
                            prettifyNotes(r.notes),
                            color = colors.textMid,
                            fontSize = 13.sp,
                            lineHeight = 19.sp,
                            fontFamily = GeistFamily,
                        )
                    }
                }
                if (downloading) {
                    LinearProgressIndicator(
                        progress = { progress },
                        modifier = Modifier.padding(top = 2.dp),
                        color = colors.primary,
                        trackColor = colors.line,
                    )
                    Text(
                        if (progress > 0f) "Downloading… ${(progress * 100).toInt()}%" else "Downloading…",
                        color = colors.textLo,
                        fontSize = 12.sp,
                        fontFamily = GeistFamily,
                    )
                }
                if (failed) {
                    Text(
                        "Download failed — opening the Releases page instead.",
                        color = colors.warn,
                        fontSize = 12.sp,
                        fontFamily = GeistFamily,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = !downloading,
                onClick = {
                    scope.launch {
                        downloading = true
                        failed = false
                        progress = 0f
                        val file = withContext(Dispatchers.IO) {
                            GitHubReleaseClient.download(context, r.apkUrl, r.sha256) { p -> progress = p }
                        }
                        downloading = false
                        if (file != null) {
                            // Returns false if it had to send the user to the unknown-sources
                            // setting first; keep the dialog up so they can tap Update again.
                            if (ApkInstaller.install(context, file)) dismissed = true
                        } else {
                            failed = true
                            ApkInstaller.openReleasesPage(context)
                        }
                    }
                },
            ) {
                Text(
                    if (downloading) "Downloading…" else "Update",
                    color = if (downloading) colors.textLo else colors.primary,
                    fontWeight = FontWeight.SemiBold,
                    fontFamily = GeistFamily,
                )
            }
        },
        dismissButton = {
            TextButton(
                enabled = !downloading,
                onClick = { dismissed = true },
            ) {
                Text("Later", color = colors.textLo, fontFamily = GeistFamily)
            }
        },
    )
}

/** Light touch-up of the GitHub markdown body so it reads cleanly as plain text. */
private fun prettifyNotes(md: String): String =
    md.lineSequence()
        .joinToString("\n") { line ->
            line.trimEnd()
                .removePrefix("### ").removePrefix("## ").removePrefix("# ")
                .replace(Regex("^\\s*[-*] "), "• ")
                .replace("**", "")
        }
        .trim()
