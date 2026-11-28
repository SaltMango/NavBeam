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
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.saltmango.navbeam.ui.theme.GeistFamily
import io.github.saltmango.navbeam.ui.theme.NavBeamTheme
import io.github.saltmango.navbeam.viewmodel.UpdatePromptState

/**
 * Stateless dialog presenting an available GitHub release update and download progress.
 */
@Composable
fun UpdatePrompt(
    state: UpdatePromptState,
    onUpdate: () -> Unit,
    onDismiss: () -> Unit,
) {
    val available = state as? UpdatePromptState.Available ?: return
    val colors = NavBeamTheme.colors
    val candidate = available.candidate

    AlertDialog(
        onDismissRequest = { if (!available.downloading) onDismiss() },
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
                    "NavBeam ${candidate.versionName}",
                    color = colors.primary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    fontFamily = GeistFamily,
                )
                if (candidate.notes.isNotBlank()) {
                    Column(
                        Modifier
                            .heightIn(max = 280.dp)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Text(
                            prettifyNotes(candidate.notes),
                            color = colors.textMid,
                            fontSize = 13.sp,
                            lineHeight = 19.sp,
                            fontFamily = GeistFamily,
                        )
                    }
                }
                if (available.downloading) {
                    LinearProgressIndicator(
                        progress = { available.progress },
                        modifier = Modifier.padding(top = 2.dp),
                        color = colors.primary,
                        trackColor = colors.line,
                    )
                    Text(
                        if (available.progress > 0f) {
                            "Downloading… ${(available.progress * 100).toInt()}%"
                        } else {
                            "Downloading…"
                        },
                        color = colors.textLo,
                        fontSize = 12.sp,
                        fontFamily = GeistFamily,
                    )
                }
                if (available.failed) {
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
                enabled = !available.downloading,
                onClick = onUpdate,
            ) {
                Text(
                    if (available.downloading) "Downloading…" else "Update",
                    color = if (available.downloading) colors.textLo else colors.primary,
                    fontWeight = FontWeight.SemiBold,
                    fontFamily = GeistFamily,
                )
            }
        },
        dismissButton = {
            TextButton(
                enabled = !available.downloading,
                onClick = onDismiss,
            ) {
                Text("Later", color = colors.textLo, fontFamily = GeistFamily)
            }
        },
    )
}

private fun prettifyNotes(md: String): String =
    md.lineSequence()
        .joinToString("\n") { line ->
            line.trimEnd()
                .removePrefix("### ").removePrefix("## ").removePrefix("# ")
                .replace(Regex("^\\s*[-*] "), "• ")
                .replace("**", "")
        }
        .trim()
