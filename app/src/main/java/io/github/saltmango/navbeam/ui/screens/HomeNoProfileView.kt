package io.github.saltmango.navbeam.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.saltmango.navbeam.ui.NavBeamIcons
import io.github.saltmango.navbeam.ui.components.BtnSize
import io.github.saltmango.navbeam.ui.components.BtnVariant
import io.github.saltmango.navbeam.ui.components.ChipTone
import io.github.saltmango.navbeam.ui.components.NavBeamButton
import io.github.saltmango.navbeam.ui.components.NavBeamCard
import io.github.saltmango.navbeam.ui.components.NavBeamChip
import io.github.saltmango.navbeam.ui.components.NavBeamDivider
import io.github.saltmango.navbeam.ui.theme.GeistFamily
import io.github.saltmango.navbeam.ui.theme.NavBeamTheme
import io.github.saltmango.navbeam.update.AppUpdateState
import io.github.saltmango.navbeam.update.GitHubRelease
import io.github.saltmango.navbeam.viewmodel.ThemeMode

private const val HOME_COMMUNITY_GITHUB_URL = "https://github.com/SaltMango/NavBeam"
private const val HOME_TEMPLATE_SCHEMA_URL = "https://github.com/SaltMango/NavBeam/blob/main/DashProfile.json"

@Composable
fun NoProfileHomeContent(
    onUploadFile: () -> Unit,
    onImportUrl: () -> Unit,
    onPasteJson: () -> Unit,
    onOpenExternalUrl: (String) -> Unit,
    modifier: Modifier = Modifier,
    isImportingFile: Boolean = false,
    isImportingUrl: Boolean = false,
    importError: String? = null,
    onDismissImportError: () -> Unit = {},
    updateState: AppUpdateState = AppUpdateState.Idle,
    currentVersion: String = "",
    onOpenUpdates: (() -> Unit)? = null,
    onDownloadUpdate: ((GitHubRelease) -> Unit)? = null,
    onInstallUpdate: ((String) -> Unit)? = null,
) {
    val colors = NavBeamTheme.colors

    BoxWithConstraints(modifier = modifier) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = maxHeight)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(top = 12.dp, bottom = 24.dp),
        ) {
            if (onOpenUpdates != null &&
                (updateState is AppUpdateState.Available ||
                    updateState is AppUpdateState.Downloading ||
                    updateState is AppUpdateState.ReadyToInstall ||
                    updateState is AppUpdateState.Installing)
            ) {
                HomeAppUpdateBanner(
                    state = updateState,
                    currentVersion = currentVersion,
                    onOpenDialog = onOpenUpdates,
                    onDownload = { release -> onDownloadUpdate?.invoke(release) ?: onOpenUpdates() },
                    onInstall = { path -> onInstallUpdate?.invoke(path) ?: onOpenUpdates() },
                )
                Spacer(Modifier.height(12.dp))
            }

            if (importError != null) {
                Row(
                    verticalAlignment = Alignment.Top,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(colors.alertTint)
                        .border(1.dp, colors.alert.copy(alpha = 0.35f), RoundedCornerShape(12.dp))
                        .padding(14.dp),
                ) {
                    Icon(
                        imageVector = NavBeamIcons.ErrorOutline,
                        contentDescription = null,
                        tint = colors.alert,
                        modifier = Modifier
                            .padding(top = 1.dp)
                            .size(18.dp),
                    )
                    Spacer(Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Invalid Profile",
                            color = colors.alert,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            fontFamily = GeistFamily,
                        )
                        Text(
                            text = importError,
                            color = colors.textHi,
                            fontSize = 12.sp,
                            lineHeight = 16.5.sp,
                            modifier = Modifier.padding(top = 2.dp),
                        )
                    }
                    IconButton(
                        onClick = onDismissImportError,
                        modifier = Modifier.size(24.dp),
                    ) {
                        Icon(
                            imageVector = NavBeamIcons.X,
                            contentDescription = "Dismiss error",
                            tint = colors.textMid,
                            modifier = Modifier.size(15.dp),
                        )
                    }
                }
                Spacer(Modifier.height(12.dp))
            }

            Spacer(Modifier.weight(1f))

            NavBeamCard(
                padding = 0.dp,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 24.dp),
                ) {
                    NavBeamChip(label = "NO PROFILE LOADED", tone = ChipTone.Alert, dot = true)

                    Spacer(Modifier.height(14.dp))

                    Text(
                        text = "Load a Display Profile",
                        color = colors.textHi,
                        fontSize = 22.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = GeistFamily,
                        letterSpacing = (-0.4).sp,
                        textAlign = TextAlign.Center,
                    )

                    Spacer(Modifier.height(8.dp))

                    Text(
                        text = "Import your motorcycle display's .json profile to enable Wi-Fi linking, off-screen video encoding, and turn-by-turn dash navigation.",
                        color = colors.textMid,
                        fontSize = 13.5.sp,
                        lineHeight = 19.5.sp,
                        fontFamily = GeistFamily,
                        textAlign = TextAlign.Center,
                    )
                }

                NavBeamDivider()

                ProfileImportButtons(
                    onUploadFile = onUploadFile,
                    onImportUrl = onImportUrl,
                    onPasteJson = onPasteJson,
                    isImportingFile = isImportingFile,
                    isImportingUrl = isImportingUrl,
                    modifier = Modifier.padding(20.dp),
                )
            }

            Spacer(Modifier.weight(1f))

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = "Need help? Check the GitHub repo or grab the JSON template.",
                    color = colors.textLo,
                    fontSize = 12.5.sp,
                    fontFamily = GeistFamily,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth(),
                )

                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    NavBeamButton(
                        label = "GitHub Repo",
                        onClick = { onOpenExternalUrl(HOME_COMMUNITY_GITHUB_URL) },
                        icon = NavBeamIcons.OpenInNew,
                        variant = BtnVariant.Ghost,
                        size = BtnSize.Sm,
                        modifier = Modifier.weight(1f),
                    )
                    NavBeamButton(
                        label = "JSON Template",
                        onClick = { onOpenExternalUrl(HOME_TEMPLATE_SCHEMA_URL) },
                        icon = NavBeamIcons.Code,
                        variant = BtnVariant.Ghost,
                        size = BtnSize.Sm,
                        modifier = Modifier.weight(1f),
                    )
                }

                if (onOpenUpdates != null) {
                    val updateButtonLabel = when (updateState) {
                        is AppUpdateState.Available -> "Update Available (v${updateState.release.versionName})"
                        is AppUpdateState.Downloading -> "Downloading Update…"
                        is AppUpdateState.ReadyToInstall -> "Install Update (v${updateState.release.versionName})"
                        is AppUpdateState.Installing -> "Installing Update…"
                        AppUpdateState.Checking -> "Checking for Updates…"
                        else -> if (currentVersion.isNotBlank()) "Check for Updates · v$currentVersion" else "Check for Updates"
                    }
                    NavBeamButton(
                        label = updateButtonLabel,
                        onClick = onOpenUpdates,
                        icon = NavBeamIcons.Download,
                        variant = if (updateState is AppUpdateState.Available || updateState is AppUpdateState.ReadyToInstall) {
                            BtnVariant.Primary
                        } else {
                            BtnVariant.Secondary
                        },
                        size = BtnSize.Sm,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
    }
}

@Preview(showBackground = true, widthDp = 390, heightDp = 700)
@Composable
private fun NoProfileHomeContentLightPreview() {
    NavBeamTheme(mode = ThemeMode.Light) {
        NoProfileHomeContent(
            onUploadFile = {},
            onImportUrl = {},
            onPasteJson = {},
            onOpenExternalUrl = {},
            modifier = Modifier
                .fillMaxSize()
                .background(NavBeamTheme.colors.bg1),
        )
    }
}

@Preview(showBackground = true, widthDp = 390, heightDp = 700)
@Composable
private fun NoProfileHomeContentDarkPreview() {
    NavBeamTheme(mode = ThemeMode.Dark) {
        NoProfileHomeContent(
            onUploadFile = {},
            onImportUrl = {},
            onPasteJson = {},
            onOpenExternalUrl = {},
            modifier = Modifier
                .fillMaxSize()
                .background(NavBeamTheme.colors.bg1),
        )
    }
}
