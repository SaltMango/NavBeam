package io.github.saltmango.navbeam.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.saltmango.navbeam.ui.theme.GeistMonoFamily
import io.github.saltmango.navbeam.ui.theme.NavBeamTheme
import io.github.saltmango.navbeam.viewmodel.CrashReportUiState

@Composable
fun CrashReportDialog(
    state: CrashReportUiState,
    onReportGitHub: () -> Unit,
    onShareZip: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = NavBeamTheme.colors
    AlertDialog(
        onDismissRequest = {
            if (!state.isBusy) onDismiss()
        },
        title = {
            Text("NavBeam closed unexpectedly", color = colors.textHi)
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    state.summary,
                    color = colors.alert,
                    fontSize = 12.5.sp,
                    fontFamily = GeistMonoFamily,
                )
                Text(
                    "Send an anonymized bug report to GitHub (crash trace + ride performance KPIs). No personal, location, route, or account data is included.",
                    color = colors.textMid,
                    fontSize = 12.5.sp,
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = !state.isBusy,
                onClick = onReportGitHub,
            ) {
                Text(
                    if (state.isBusy) "Preparing…" else "Report on GitHub",
                    color = colors.primary,
                )
            }
        },
        dismissButton = {
            Row {
                TextButton(
                    enabled = !state.isBusy,
                    onClick = onShareZip,
                ) {
                    Text("Share .zip", color = colors.textHi)
                }
                TextButton(
                    enabled = !state.isBusy,
                    onClick = onDismiss,
                ) {
                    Text("Dismiss", color = colors.textMid)
                }
            }
        },
        containerColor = colors.surf1,
    )
}
