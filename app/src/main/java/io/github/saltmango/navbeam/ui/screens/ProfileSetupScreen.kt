package io.github.saltmango.navbeam.ui.screens

import android.Manifest
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import io.github.saltmango.navbeam.ui.NavBeamIcons
import io.github.saltmango.navbeam.ui.components.*
import io.github.saltmango.navbeam.ui.theme.*
import io.github.saltmango.navbeam.viewmodel.AppViewModel
import io.github.saltmango.navbeam.viewmodel.ConnStage
import io.github.saltmango.navbeam.viewmodel.DashViewModel
import io.github.saltmango.navbeam.viewmodel.IncomingProfileImportState
import io.github.saltmango.navbeam.viewmodel.ProfileSetupEvent
import io.github.saltmango.navbeam.viewmodel.ProfileSetupViewModel
import io.github.saltmango.navbeam.viewmodel.ThemeMode

private const val COMMUNITY_GITHUB_URL = "https://github.com/SaltMango/NavBeam"
private const val TEMPLATE_SCHEMA_URL = "https://github.com/SaltMango/NavBeam/blob/main/DashProfile.json"

@Composable
fun ProfileSetupScreen(
    profileSetupViewModel: ProfileSetupViewModel,
    appViewModel: AppViewModel,
    dashViewModel: DashViewModel,
    onComplete: () -> Unit,
    onBack: (() -> Unit)? = null,
    onSkip: (() -> Unit)? = null,
    isOnboarding: Boolean = false,
) {
    val ctx = LocalContext.current
    val colors = NavBeamTheme.colors
    val activeProfile by profileSetupViewModel.activeProfile.collectAsState()
    val availableProfiles by profileSetupViewModel.availableProfiles.collectAsState()
    val uiState by profileSetupViewModel.uiState.collectAsState()
    val dashUi by dashViewModel.ui.collectAsState()
    val incomingImportState by appViewModel.incomingProfileImport.collectAsState()

    val hasActiveConnection = dashUi.stage != ConnStage.OFFLINE && dashUi.stage != ConnStage.ERROR

    LaunchedEffect(incomingImportState) {
        profileSetupViewModel.consumeIncomingImport(incomingImportState) {
            appViewModel.clearIncomingProfileImport()
        }
    }

    LaunchedEffect(profileSetupViewModel) {
        profileSetupViewModel.events.collect { event ->
            when (event) {
                is ProfileSetupEvent.ShowToast -> {
                    Toast.makeText(ctx, event.message, Toast.LENGTH_SHORT).show()
                }
                is ProfileSetupEvent.LaunchIntent -> {
                    runCatching {
                        ctx.startActivity(event.intent)
                    }.onFailure {
                        event.fallbackToast?.let { msg ->
                            Toast.makeText(ctx, msg, Toast.LENGTH_SHORT).show()
                        }
                    }
                }
                is ProfileSetupEvent.Activated -> Unit
            }
        }
    }

    val openDocumentMimeTypes = remember { arrayOf("*/*") }
    val importLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        if (uri != null) {
            profileSetupViewModel.importFromUri(uri)
        }
    }

    val requestedPermissions = remember {
        buildList {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                add(Manifest.permission.NEARBY_WIFI_DEVICES)
            }
            add(Manifest.permission.ACCESS_COARSE_LOCATION)
            add(Manifest.permission.ACCESS_FINE_LOCATION)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                add(Manifest.permission.BLUETOOTH_CONNECT)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }.toTypedArray()
    }

    fun hasAllPermissions(): Boolean = requestedPermissions.all {
        ContextCompat.checkSelfPermission(ctx, it) == PackageManager.PERMISSION_GRANTED
    }

    var allPermissionsGranted by remember { mutableStateOf(hasAllPermissions()) }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) {
        allPermissionsGranted = hasAllPermissions()
        onComplete()
    }

    fun handleContinue() {
        if (!isOnboarding) {
            onBack?.invoke() ?: onComplete()
            return
        }
        if (hasAllPermissions()) {
            onComplete()
        } else {
            permissionLauncher.launch(requestedPermissions)
        }
    }

    fun openExternalUrl(url: String) {
        if (!appViewModel.openExternalUrl(url)) {
            Toast.makeText(ctx, "No browser app found to open link.", Toast.LENGTH_SHORT).show()
        }
    }

    val showBottomCta = isOnboarding || onBack == null
    val readingExternalFile = incomingImportState is IncomingProfileImportState.Loading

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.bg1),
    ) {
        if (isOnboarding) {
            OnboardingProfileHeader(
                showShare = activeProfile.isConfigured,
                onShare = profileSetupViewModel::requestShareActiveProfile,
            )
        } else {
            NavBeamScreenHeader(
                eyebrow = "Configuration",
                title = "Hardware Profile",
                onBack = onBack,
                trailing = {
                    if (activeProfile.isConfigured) {
                        IconButton(onClick = profileSetupViewModel::requestShareActiveProfile) {
                            Icon(
                                imageVector = NavBeamIcons.Share,
                                contentDescription = "Share active profile",
                                tint = colors.textMid,
                            )
                        }
                    }
                },
            )
        }

        BoxWithConstraints(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = maxHeight)
                    .verticalScroll(rememberScrollState())
                    .then(if (showBottomCta) Modifier else Modifier.navigationBarsPadding())
                    .padding(horizontal = 16.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                if (activeProfile.isConfigured) {
                    ActiveProfileHeroCard(profile = activeProfile)
                } else {
                    EmptyProfileHeroCard()
                    Spacer(Modifier.weight(1f))
                    Text(
                        text = "To connect your phone to your bike's screen, upload or paste the .navbeam or .json config file for your display model.",
                        color = colors.textHi,
                        fontSize = 16.sp,
                        lineHeight = 23.sp,
                        fontFamily = GeistFamily,
                        modifier = Modifier.padding(horizontal = 2.dp),
                    )
                    Spacer(Modifier.weight(1f))
                }

                if (readingExternalFile) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(colors.surf2)
                            .border(1.dp, colors.line, RoundedCornerShape(12.dp))
                            .padding(14.dp),
                    ) {
                        CircularProgressIndicator(
                            color = colors.primary,
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            text = "Loading profile…",
                            color = colors.textHi,
                            fontSize = 13.5.sp,
                            fontFamily = GeistFamily,
                        )
                    }
                }

                if (uiState.importError != null) {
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
                                text = uiState.importError.orEmpty(),
                                color = colors.textHi,
                                fontSize = 12.sp,
                                lineHeight = 16.5.sp,
                                modifier = Modifier.padding(top = 2.dp),
                            )
                        }
                        IconButton(
                            onClick = profileSetupViewModel::dismissImportError,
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
                }

                if (availableProfiles.isEmpty() && !activeProfile.isConfigured) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 2.dp),
                        ) {
                            NavBeamEyebrow(text = "Add Config File")
                            if (uiState.isImportingFile) {
                                CircularProgressIndicator(
                                    color = colors.primary,
                                    strokeWidth = 2.dp,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }

                        Column(
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            NavBeamButton(
                                label = if (uiState.isImportingFile) "Reading…" else "Upload File",
                                onClick = { importLauncher.launch(openDocumentMimeTypes) },
                                icon = NavBeamIcons.UploadFile,
                                variant = BtnVariant.Primary,
                                size = BtnSize.Lg,
                                enabled = !uiState.isImportingFile && !uiState.isImportingUrl,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            NavBeamButton(
                                label = "Import URL",
                                onClick = profileSetupViewModel::openUrlDialog,
                                icon = NavBeamIcons.Link,
                                variant = BtnVariant.Secondary,
                                size = BtnSize.Lg,
                                enabled = !uiState.isImportingFile && !uiState.isImportingUrl,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            NavBeamButton(
                                label = "Paste JSON",
                                onClick = profileSetupViewModel::openPasteDialog,
                                icon = NavBeamIcons.Paste,
                                variant = BtnVariant.Secondary,
                                size = BtnSize.Lg,
                                enabled = !uiState.isImportingFile && !uiState.isImportingUrl,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                }

                if (availableProfiles.isNotEmpty()) {
                    SavedProfilesSection(
                        availableProfiles = availableProfiles,
                        activeProfileId = activeProfile.id,
                        onSelectProfile = { id ->
                            profileSetupViewModel.requestSelectProfile(id, hasActiveConnection)
                        },
                        onDeleteProfile = { id ->
                            profileSetupViewModel.deleteProfile(
                                id = id,
                                hasActiveConnection = hasActiveConnection,
                                onDisconnect = dashViewModel::disconnect,
                            )
                        },
                    )

                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        NavBeamEyebrow(
                            text = "Add Another Profile",
                            modifier = Modifier.padding(start = 4.dp),
                        )
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            NavBeamButton(
                                label = if (uiState.isImportingFile) "Reading…" else "Upload File",
                                onClick = { importLauncher.launch(openDocumentMimeTypes) },
                                icon = NavBeamIcons.UploadFile,
                                variant = BtnVariant.Secondary,
                                size = BtnSize.Md,
                                enabled = !uiState.isImportingFile && !uiState.isImportingUrl,
                                modifier = Modifier.weight(1f),
                            )
                            NavBeamButton(
                                label = "Import URL",
                                onClick = profileSetupViewModel::openUrlDialog,
                                icon = NavBeamIcons.Link,
                                variant = BtnVariant.Secondary,
                                size = BtnSize.Md,
                                enabled = !uiState.isImportingFile && !uiState.isImportingUrl,
                                modifier = Modifier.weight(1f),
                            )
                        }
                        NavBeamButton(
                            label = "Paste JSON",
                            onClick = profileSetupViewModel::openPasteDialog,
                            icon = NavBeamIcons.Paste,
                            variant = BtnVariant.Ghost,
                            size = BtnSize.Sm,
                            enabled = !uiState.isImportingFile && !uiState.isImportingUrl,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }

                Spacer(Modifier.weight(1f))

                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Column(modifier = Modifier.padding(horizontal = 2.dp)) {
                        NavBeamEyebrow(text = "Don't Have a Config File?")
                        Text(
                            text = "Find one for your bike on GitHub or create your own from the template.",
                            color = colors.textMid,
                            fontSize = 14.sp,
                            lineHeight = 20.sp,
                            fontFamily = GeistFamily,
                            modifier = Modifier.padding(top = 4.dp),
                        )
                    }

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        NavBeamButton(
                            label = "GitHub Repo",
                            onClick = { openExternalUrl(COMMUNITY_GITHUB_URL) },
                            icon = NavBeamIcons.OpenInNew,
                            variant = BtnVariant.Ghost,
                            size = BtnSize.Sm,
                            modifier = Modifier.weight(1f),
                        )
                        NavBeamButton(
                            label = "JSON Template",
                            onClick = { openExternalUrl(TEMPLATE_SCHEMA_URL) },
                            icon = NavBeamIcons.Code,
                            variant = BtnVariant.Ghost,
                            size = BtnSize.Sm,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        }

        if (showBottomCta) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(colors.surf1)
                    .navigationBarsPadding(),
            ) {
                NavBeamDivider()
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    val hasProfile = activeProfile.isConfigured
                    if (!hasProfile && isOnboarding && onSkip != null) {
                        NavBeamButton(
                            label = "Skip for now",
                            onClick = onSkip,
                            variant = BtnVariant.Secondary,
                            size = BtnSize.Lg,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Text(
                            text = "You can add one later in Menu → Hardware Profile.",
                            color = colors.textMid,
                            fontSize = 13.sp,
                            fontFamily = GeistFamily,
                            modifier = Modifier.align(Alignment.CenterHorizontally),
                        )
                    } else {
                        val ctaLabel = when {
                            !hasProfile -> "Upload a Profile to Continue"
                            !isOnboarding -> "Done"
                            allPermissionsGranted -> "Continue to NavBeam"
                            else -> "Continue & Grant Permissions"
                        }
                        NavBeamButton(
                            label = ctaLabel,
                            onClick = ::handleContinue,
                            enabled = hasProfile,
                            variant = if (hasProfile) BtnVariant.Primary else BtnVariant.Secondary,
                            size = BtnSize.Lg,
                            modifier = Modifier
                                .fillMaxWidth()
                                .alpha(if (hasProfile) 1f else 0.55f),
                        )
                    }
                }
            }
        }
    }

    if (uiState.pasteDialogVisible) {
        PasteProfileJsonDialog(
            pastedJson = uiState.pastedJson,
            pasteError = uiState.pasteError,
            onJsonChange = profileSetupViewModel::onPastedJsonChange,
            onPasteFromClipboard = {
                val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                val clipText = cm?.primaryClip?.getItemAt(0)?.coerceToText(ctx)?.toString()
                profileSetupViewModel.pasteJsonFromClipboard(clipText)
            },
            onConfirm = profileSetupViewModel::validatePastedJson,
            onDismiss = profileSetupViewModel::dismissPasteDialog,
            confirmLabel = "Validate",
        )
    }

    if (uiState.urlDialogVisible) {
        ImportProfileUrlDialog(
            urlInput = uiState.urlInput,
            previewHost = uiState.urlPreviewHost,
            urlError = uiState.urlError,
            isImporting = uiState.isImportingUrl,
            onUrlChange = profileSetupViewModel::onUrlInputChange,
            onPasteFromClipboard = {
                val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                val clipText = cm?.primaryClip?.getItemAt(0)?.coerceToText(ctx)?.toString()
                profileSetupViewModel.pasteUrlFromClipboard(clipText)
            },
            onImport = profileSetupViewModel::importFromUrl,
            onDismiss = profileSetupViewModel::dismissUrlDialog,
        )
    }

    val pending = uiState.pendingVerification
    if (pending != null) {
        VerifyProfileDialog(
            pending = pending,
            onConfirm = {
                profileSetupViewModel.activatePendingProfile(
                    hasActiveConnection = hasActiveConnection,
                    onDisconnect = dashViewModel::disconnect,
                    markOnboarded = false,
                )
            },
            onDismiss = profileSetupViewModel::dismissPendingVerification,
        )
    }

    if (uiState.pendingSwitchProfileId != null) {
        SwitchProfileConfirmDialog(
            onConfirm = { profileSetupViewModel.confirmSwitchProfile(dashViewModel::disconnect) },
            onDismiss = profileSetupViewModel::dismissSwitchProfile,
        )
    }

    if (uiState.sharePasswordDialogVisible) {
        ShareProfilePasswordDialog(
            onShareRedacted = { profileSetupViewModel.shareActiveProfile(redactPassword = true) },
            onShareWithPassword = { profileSetupViewModel.shareActiveProfile(redactPassword = false) },
            onDismiss = profileSetupViewModel::dismissSharePasswordDialog,
        )
    }
}

@Composable
private fun OnboardingProfileHeader(
    showShare: Boolean,
    onShare: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = NavBeamTheme.colors
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
        modifier = modifier
            .fillMaxWidth()
            .background(colors.bg1)
            .windowInsetsPadding(
                WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
            )
            .padding(start = 16.dp, end = 16.dp, top = 20.dp, bottom = 8.dp),
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(4.dp),
            modifier = Modifier.weight(1f),
        ) {
            Text(
                text = "SETUP",
                color = colors.textLo,
                fontSize = 11.sp,
                lineHeight = 16.sp,
                fontWeight = FontWeight.SemiBold,
                fontFamily = GeistMonoFamily,
                letterSpacing = 1.2.sp,
                maxLines = 1,
            )
            Text(
                text = "Hardware Profile",
                color = colors.textHi,
                fontFamily = GeistFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 28.sp,
                lineHeight = 34.sp,
                letterSpacing = (-0.5).sp,
                maxLines = 1,
            )
        }

        if (showShare) {
            IconButton(onClick = onShare) {
                Icon(
                    imageVector = NavBeamIcons.Share,
                    contentDescription = "Share active profile",
                    tint = colors.textMid,
                )
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun OnboardingProfileHeaderLightPreview() {
    NavBeamTheme(mode = ThemeMode.Light) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(NavBeamTheme.colors.bg1),
        ) {
            OnboardingProfileHeader(showShare = false, onShare = {})
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                EmptyProfileHeroCard()
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun OnboardingProfileHeaderDarkPreview() {
    NavBeamTheme(mode = ThemeMode.Dark) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(NavBeamTheme.colors.bg1),
        ) {
            OnboardingProfileHeader(showShare = true, onShare = {})
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                EmptyProfileHeroCard()
            }
        }
    }
}
