package io.github.saltmango.navbeam.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.saltmango.navbeam.ui.NavBeamIcons
import io.github.saltmango.navbeam.ui.theme.GeistFamily
import io.github.saltmango.navbeam.ui.theme.GeistMonoFamily
import io.github.saltmango.navbeam.ui.theme.NavBeamTheme
import io.github.saltmango.navbeam.update.AppUpdateState
import io.github.saltmango.navbeam.update.GitHubRelease
import io.github.saltmango.navbeam.update.GitHubReleaseParser
import java.util.Locale

@Composable
fun AppUpdateDialog(
    state: AppUpdateState,
    currentVersion: String,
    canInstallPackages: Boolean,
    showSkipVersion: Boolean = false,
    onCheckAgain: () -> Unit,
    onDownload: (GitHubRelease) -> Unit,
    onCancelDownload: () -> Unit,
    onInstall: (apkPath: String) -> Unit,
    onRequestInstallPermission: (() -> Unit)? = null,
    onSkipVersion: ((tagName: String) -> Unit)? = null,
    onViewOnGitHub: (url: String) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = NavBeamTheme.colors
    val dialogShape = RoundedCornerShape(24.dp)

    val titleText = when (state) {
        is AppUpdateState.Available -> "Update available"
        is AppUpdateState.Downloading -> "Downloading update"
        is AppUpdateState.ReadyToInstall -> "Ready to install"
        is AppUpdateState.Installing -> "Installing update"
        is AppUpdateState.UpToDate -> "Up to date"
        is AppUpdateState.Error -> "Update check failed"
        AppUpdateState.Checking, AppUpdateState.Idle -> "Checking for updates"
    }

    val subtitleText = when (state) {
        is AppUpdateState.Available -> "v$currentVersion → v${state.release.versionName}"
        is AppUpdateState.Downloading -> "NavBeam v${state.release.versionName}"
        is AppUpdateState.ReadyToInstall -> "NavBeam v${state.release.versionName}"
        is AppUpdateState.Installing -> "NavBeam v${state.release.versionName}"
        is AppUpdateState.UpToDate -> "NavBeam v${state.currentVersion}"
        is AppUpdateState.Error -> state.release?.let { "NavBeam v${it.versionName}" } ?: "SaltMango/NavBeam"
        AppUpdateState.Checking, AppUpdateState.Idle -> "SaltMango/NavBeam · GitHub Releases"
    }

    Dialog(
        onDismissRequest = {
            if (state !is AppUpdateState.Downloading && state !is AppUpdateState.Installing) {
                onDismiss()
            }
        },
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 24.dp)
                .widthIn(max = 440.dp)
                .shadow(
                    elevation = 24.dp,
                    shape = dialogShape,
                    ambientColor = colors.shadow,
                    spotColor = colors.shadow,
                )
                .clip(dialogShape)
                .background(colors.surf1)
                .border(1.dp, colors.line, dialogShape),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 20.dp, end = 16.dp, top = 20.dp, bottom = 16.dp),
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(13.dp))
                        .background(colors.primaryTint)
                        .border(1.dp, colors.primary.copy(alpha = 0.28f), RoundedCornerShape(13.dp)),
                ) {
                    Icon(
                        imageVector = when (state) {
                            is AppUpdateState.UpToDate -> NavBeamIcons.Check
                            is AppUpdateState.Error -> NavBeamIcons.ErrorOutline
                            else -> NavBeamIcons.Download
                        },
                        contentDescription = null,
                        tint = when (state) {
                            is AppUpdateState.UpToDate -> colors.success
                            is AppUpdateState.Error -> colors.alert
                            else -> colors.primary
                        },
                        modifier = Modifier.size(21.dp),
                    )
                }

                Spacer(Modifier.width(12.dp))

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = titleText,
                        color = colors.textHi,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = GeistFamily,
                        letterSpacing = (-0.3).sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = subtitleText,
                        color = colors.textLo,
                        fontSize = 12.sp,
                        fontFamily = GeistMonoFamily,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                if (state !is AppUpdateState.Downloading && state !is AppUpdateState.Installing) {
                    Spacer(Modifier.width(8.dp))
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(32.dp)
                            .clip(CircleShape)
                            .background(colors.surf2)
                            .border(1.dp, colors.line, CircleShape)
                            .clickable(onClick = onDismiss),
                    ) {
                        Icon(
                            imageVector = NavBeamIcons.X,
                            contentDescription = "Close",
                            tint = colors.textMid,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
            }

            NavBeamDivider()

            Column(
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 18.dp),
            ) {
                when (state) {
                    AppUpdateState.Idle, AppUpdateState.Checking -> {
                        Text(
                            text = "Fetching the latest release from GitHub…",
                            color = colors.textMid,
                            fontSize = 13.5.sp,
                            fontFamily = GeistFamily,
                        )
                        NavBeamProgressBar(progress = null)
                    }

                    is AppUpdateState.UpToDate -> {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(colors.successTint)
                                .border(1.dp, colors.success.copy(alpha = 0.25f), RoundedCornerShape(12.dp))
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                        ) {
                            Icon(
                                imageVector = NavBeamIcons.Check,
                                contentDescription = null,
                                tint = colors.success,
                                modifier = Modifier.size(18.dp),
                            )
                            Text(
                                text = "You're running the latest published release.",
                                color = colors.textHi,
                                fontSize = 13.sp,
                                fontFamily = GeistFamily,
                            )
                        }
                        GitHubReleaseLink(
                            url = GitHubReleaseParser.RELEASES_PAGE_URL,
                            onClick = onViewOnGitHub,
                        )
                    }

                    is AppUpdateState.Available -> {
                        val release = state.release
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            NavBeamChip(
                                label = formatApkSize(release.apkAsset.sizeBytes),
                                tone = ChipTone.Neutral,
                            )
                            if (release.sha256Asset != null) {
                                NavBeamChip(
                                    label = "SHA-256",
                                    tone = ChipTone.Success,
                                    icon = NavBeamIcons.Verified,
                                )
                            }
                        }

                        ReleaseNotesBox(body = release.body)

                        if (!canInstallPackages && onRequestInstallPermission != null) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(colors.warnTint)
                                    .border(1.dp, colors.warn.copy(alpha = 0.30f), RoundedCornerShape(12.dp))
                                    .clickable(onClick = onRequestInstallPermission)
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "Install permission required",
                                        color = colors.warn,
                                        fontSize = 12.5.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        fontFamily = GeistFamily,
                                    )
                                    Text(
                                        text = "Allow \"Install unknown apps\" for NavBeam to apply this update.",
                                        color = colors.textMid,
                                        fontSize = 11.5.sp,
                                        fontFamily = GeistFamily,
                                    )
                                }
                                NavBeamChip(
                                    label = "Allow",
                                    tone = ChipTone.Warn,
                                )
                            }
                        }

                        GitHubReleaseLink(
                            url = release.htmlUrl,
                            onClick = onViewOnGitHub,
                        )
                    }

                    is AppUpdateState.Downloading -> {
                        val total = state.totalBytes
                        val downloaded = state.downloadedBytes
                        val progress = if (total > 0L) {
                            (downloaded.toFloat() / total.toFloat()).coerceIn(0f, 1f)
                        } else {
                            null
                        }
                        NavBeamProgressBar(progress = progress, height = 6.dp)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = if (total > 0L) {
                                    "${formatApkSize(downloaded)} / ${formatApkSize(total)}"
                                } else {
                                    formatApkSize(downloaded)
                                },
                                color = colors.textMid,
                                fontSize = 12.sp,
                                fontFamily = GeistMonoFamily,
                            )
                            if (progress != null) {
                                Text(
                                    text = "${(progress * 100f).toInt()}%",
                                    color = colors.primary,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    fontFamily = GeistMonoFamily,
                                )
                            }
                        }
                    }

                    is AppUpdateState.ReadyToInstall -> {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(colors.successTint)
                                .border(1.dp, colors.success.copy(alpha = 0.25f), RoundedCornerShape(12.dp))
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                        ) {
                            Icon(
                                imageVector = NavBeamIcons.Verified,
                                contentDescription = null,
                                tint = colors.success,
                                modifier = Modifier.size(18.dp),
                            )
                            Text(
                                text = if (state.sha256Verified) {
                                    "APK downloaded and SHA-256 verified."
                                } else {
                                    "APK downloaded and verified."
                                },
                                color = colors.textHi,
                                fontSize = 13.sp,
                                fontFamily = GeistFamily,
                            )
                        }

                        if (!canInstallPackages) {
                            Text(
                                text = "Android requires allowing \"Install unknown apps\" for NavBeam before installing the update.",
                                color = colors.textMid,
                                fontSize = 12.5.sp,
                                lineHeight = 18.sp,
                                fontFamily = GeistFamily,
                            )
                        }
                    }

                    is AppUpdateState.Installing -> {
                        Text(
                            text = "Installing update in the background via Android PackageInstaller…",
                            color = colors.textMid,
                            fontSize = 13.5.sp,
                            lineHeight = 19.sp,
                            fontFamily = GeistFamily,
                        )
                        NavBeamProgressBar(progress = null, height = 6.dp)
                    }

                    is AppUpdateState.Error -> {
                        Column(
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(colors.alertTint)
                                .border(1.dp, colors.alert.copy(alpha = 0.28f), RoundedCornerShape(12.dp))
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                        ) {
                            Text(
                                text = state.message,
                                color = colors.alert,
                                fontSize = 12.5.sp,
                                lineHeight = 18.sp,
                                fontFamily = GeistFamily,
                            )
                        }
                        GitHubReleaseLink(
                            url = state.release?.htmlUrl ?: GitHubReleaseParser.RELEASES_PAGE_URL,
                            onClick = onViewOnGitHub,
                        )
                    }
                }
            }

            Column(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 20.dp, end = 20.dp, bottom = 18.dp),
            ) {
                when (state) {
                    AppUpdateState.Idle, AppUpdateState.Checking -> {
                        NavBeamButton(
                            label = "Close",
                            variant = BtnVariant.Ghost,
                            size = BtnSize.Sm,
                            onClick = onDismiss,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }

                    is AppUpdateState.UpToDate -> {
                        NavBeamButton(
                            label = "Check again",
                            icon = NavBeamIcons.Sync,
                            variant = BtnVariant.Secondary,
                            size = BtnSize.Md,
                            onClick = onCheckAgain,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        NavBeamButton(
                            label = "Close",
                            variant = BtnVariant.Ghost,
                            size = BtnSize.Sm,
                            onClick = onDismiss,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }

                    is AppUpdateState.Available -> {
                        NavBeamButton(
                            label = "Download & install",
                            icon = NavBeamIcons.Download,
                            variant = BtnVariant.Primary,
                            size = BtnSize.Md,
                            onClick = { onDownload(state.release) },
                            modifier = Modifier.fillMaxWidth(),
                        )
                        if (showSkipVersion && onSkipVersion != null) {
                            NavBeamButton(
                                label = "Skip v${state.release.versionName}",
                                variant = BtnVariant.Ghost,
                                size = BtnSize.Sm,
                                onClick = { onSkipVersion(state.release.tagName) },
                                modifier = Modifier.fillMaxWidth(),
                            )
                        } else {
                            NavBeamButton(
                                label = "Later",
                                variant = BtnVariant.Ghost,
                                size = BtnSize.Sm,
                                onClick = onDismiss,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }

                    is AppUpdateState.Downloading -> {
                        NavBeamButton(
                            label = "Cancel download",
                            variant = BtnVariant.Danger,
                            size = BtnSize.Sm,
                            onClick = onCancelDownload,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }

                    is AppUpdateState.ReadyToInstall -> {
                        NavBeamButton(
                            label = if (canInstallPackages) "Install update" else "Allow & install update",
                            icon = if (canInstallPackages) NavBeamIcons.Check else NavBeamIcons.OpenInNew,
                            variant = BtnVariant.Primary,
                            size = BtnSize.Md,
                            onClick = { onInstall(state.apkPath) },
                            modifier = Modifier.fillMaxWidth(),
                        )
                        NavBeamButton(
                            label = "Later",
                            variant = BtnVariant.Ghost,
                            size = BtnSize.Sm,
                            onClick = onDismiss,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }

                    is AppUpdateState.Installing -> {
                        Text(
                            text = "NavBeam may briefly close while Android finishes replacing the app.",
                            color = colors.textLo,
                            fontSize = 12.sp,
                            lineHeight = 17.sp,
                            fontFamily = GeistFamily,
                        )
                    }

                    is AppUpdateState.Error -> {
                        NavBeamButton(
                            label = "Retry",
                            icon = NavBeamIcons.Sync,
                            variant = BtnVariant.Primary,
                            size = BtnSize.Md,
                            onClick = {
                                val rel = state.release
                                if (rel != null) onDownload(rel) else onCheckAgain()
                            },
                            modifier = Modifier.fillMaxWidth(),
                        )
                        NavBeamButton(
                            label = "Close",
                            variant = BtnVariant.Ghost,
                            size = BtnSize.Sm,
                            onClick = onDismiss,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ReleaseNotesBox(body: String) {
    val colors = NavBeamTheme.colors
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = 200.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(colors.surf2.copy(alpha = 0.65f))
            .border(1.dp, colors.line, RoundedCornerShape(12.dp))
            .verticalScroll(rememberScrollState())
            .padding(12.dp),
    ) {
        Text(
            text = body.ifBlank { "No release notes provided." },
            color = colors.textMid,
            fontSize = 12.5.sp,
            lineHeight = 18.sp,
            fontFamily = GeistFamily,
        )
    }
}

@Composable
private fun GitHubReleaseLink(
    url: String,
    onClick: (String) -> Unit,
) {
    val colors = NavBeamTheme.colors
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .clickable { onClick(url) }
            .padding(vertical = 2.dp),
    ) {
        Icon(
            imageVector = NavBeamIcons.OpenInNew,
            contentDescription = null,
            tint = colors.primary,
            modifier = Modifier.size(15.dp),
        )
        Text(
            text = "View release on GitHub",
            color = colors.primary,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            fontFamily = GeistFamily,
            textDecoration = TextDecoration.Underline,
        )
    }
}

private fun formatApkSize(bytes: Long): String = when {
    bytes <= 0L -> "—"
    bytes < 1024L -> "$bytes B"
    bytes < 1024L * 1024L -> "${bytes / 1024L} KB"
    else -> String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
}

@Composable
fun InstallAppsPermissionDisclosureDialog(
    isGranted: Boolean,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = NavBeamTheme.colors
    val dialogShape = RoundedCornerShape(24.dp)

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 24.dp)
                .widthIn(max = 420.dp)
                .shadow(
                    elevation = 24.dp,
                    shape = dialogShape,
                    ambientColor = colors.shadow,
                    spotColor = colors.shadow,
                )
                .clip(dialogShape)
                .background(colors.surf1)
                .border(1.dp, colors.line, dialogShape),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 20.dp, end = 16.dp, top = 20.dp, bottom = 16.dp),
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(13.dp))
                        .background(colors.primaryTint)
                        .border(1.dp, colors.primary.copy(alpha = 0.28f), RoundedCornerShape(13.dp)),
                ) {
                    Icon(
                        imageVector = NavBeamIcons.Verified,
                        contentDescription = null,
                        tint = colors.primary,
                        modifier = Modifier.size(21.dp),
                    )
                }

                Spacer(Modifier.width(12.dp))

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Install app updates",
                        color = colors.textHi,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = GeistFamily,
                        letterSpacing = (-0.3).sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = if (isGranted) "Currently allowed" else "Required for GitHub self-updates",
                        color = colors.textLo,
                        fontSize = 12.sp,
                        fontFamily = GeistFamily,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                Spacer(Modifier.width(8.dp))

                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(32.dp)
                        .clip(CircleShape)
                        .background(colors.surf2)
                        .border(1.dp, colors.line, CircleShape)
                        .clickable(onClick = onDismiss),
                ) {
                    Icon(
                        imageVector = NavBeamIcons.X,
                        contentDescription = "Close",
                        tint = colors.textMid,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }

            NavBeamDivider()

            Column(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 18.dp),
            ) {
                Text(
                    text = "Because NavBeam updates directly from GitHub Releases instead of an app store, Android requires enabling \"Allow from this source\" for NavBeam.",
                    color = colors.textMid,
                    fontSize = 13.5.sp,
                    lineHeight = 20.sp,
                    fontFamily = GeistFamily,
                )
                Text(
                    text = "NavBeam only installs APKs downloaded from github.com/SaltMango/NavBeam after verifying their SHA-256 checksum and package ID.",
                    color = colors.textLo,
                    fontSize = 12.sp,
                    lineHeight = 17.5.sp,
                    fontFamily = GeistFamily,
                )
            }

            Column(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 20.dp, end = 20.dp, bottom = 18.dp),
            ) {
                NavBeamButton(
                    label = if (isGranted) "Open Settings" else "Continue to Settings",
                    icon = NavBeamIcons.OpenInNew,
                    variant = BtnVariant.Primary,
                    size = BtnSize.Md,
                    onClick = onConfirm,
                    modifier = Modifier.fillMaxWidth(),
                )
                NavBeamButton(
                    label = if (isGranted) "Close" else "Not now",
                    variant = BtnVariant.Ghost,
                    size = BtnSize.Sm,
                    onClick = onDismiss,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}
