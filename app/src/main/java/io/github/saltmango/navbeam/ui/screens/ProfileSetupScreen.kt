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
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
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

    val bgBrush = if (isOnboarding) {
        Brush.verticalGradient(
            colorStops = if (colors.isDark) {
                arrayOf(
                    0.0f to Color(0xFF0E1D2B),
                    0.45f to colors.bg1,
                    1.0f to colors.bg0,
                )
            } else {
                arrayOf(
                    0.0f to Color(0xFFDCE8F4),
                    0.42f to Color(0xFFEEF3F8),
                    1.0f to Color(0xFFE1EBF5),
                )
            },
        )
    } else {
        Brush.verticalGradient(listOf(colors.bg1, colors.bg1))
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(bgBrush),
    ) {
        if (isOnboarding) {
            // Soft ambient color orbs behind frosted cards so glassmorphism has real depth
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.radialGradient(
                            colors = listOf(
                                colors.primary.copy(alpha = if (colors.isDark) 0.22f else 0.16f),
                                Color.Transparent,
                            ),
                            center = Offset(920f, 340f),
                            radius = 900f,
                        ),
                    ),
            )
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.radialGradient(
                            colors = listOf(
                                colors.secondary.copy(alpha = if (colors.isDark) 0.10f else 0.09f),
                                Color.Transparent,
                            ),
                            center = Offset(120f, 1380f),
                            radius = 850f,
                        ),
                    ),
            )
        }

        Column(
            modifier = Modifier.fillMaxSize(),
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
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    if (activeProfile.isConfigured) {
                        ActiveProfileHeroCard(profile = activeProfile)
                    } else {
                        EmptyProfileHeroCard(
                            onAddClick = if (!uiState.isImportingFile && !uiState.isImportingUrl) {
                                { importLauncher.launch(openDocumentMimeTypes) }
                            } else {
                                null
                            },
                        )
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
                        Spacer(Modifier.weight(0.45f))

                        val glassShape = RoundedCornerShape(26.dp)
                        val glassBg = if (colors.isDark) Color(0xBA11202E) else Color(0xCCFFFFFF)
                        val borderTop = if (colors.isDark) colors.primary.copy(alpha = 0.42f) else Color.White
                        val borderBottom = if (colors.isDark) colors.primary.copy(alpha = 0.14f) else colors.primary.copy(alpha = 0.18f)
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(glassShape)
                                .background(glassBg)
                                .border(
                                    1.25.dp,
                                    Brush.verticalGradient(listOf(borderTop, borderBottom)),
                                    glassShape,
                                )
                                .padding(22.dp),
                            verticalArrangement = Arrangement.spacedBy(16.dp),
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Text(
                                        text = "Add Config File",
                                        color = colors.textHi,
                                        fontSize = 18.sp,
                                        fontWeight = FontWeight.Bold,
                                        fontFamily = GeistFamily,
                                        letterSpacing = (-0.3).sp,
                                    )
                                    if (uiState.isImportingFile) {
                                        CircularProgressIndicator(
                                            color = colors.primary,
                                            strokeWidth = 2.dp,
                                            modifier = Modifier.size(18.dp),
                                        )
                                    }
                                }
                                Text(
                                    text = "Select a .navbeam or .json file from your phone, or import via URL.",
                                    color = colors.textMid,
                                    fontSize = 13.5.sp,
                                    lineHeight = 19.sp,
                                    fontFamily = GeistFamily,
                                )
                            }

                            NavBeamButton(
                                label = if (uiState.isImportingFile) "Reading…" else "Upload Profile File",
                                onClick = { importLauncher.launch(openDocumentMimeTypes) },
                                icon = NavBeamIcons.UploadFile,
                                variant = BtnVariant.Primary,
                                size = BtnSize.Lg,
                                enabled = !uiState.isImportingFile && !uiState.isImportingUrl,
                                modifier = Modifier.fillMaxWidth(),
                            )

                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(1.dp)
                                        .background(colors.line.copy(alpha = 0.65f)),
                                )
                                Text(
                                    text = "OR",
                                    color = colors.textLo,
                                    fontSize = 10.5.sp,
                                    fontFamily = GeistMonoFamily,
                                    fontWeight = FontWeight.SemiBold,
                                    letterSpacing = 1.sp,
                                )
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(1.dp)
                                        .background(colors.line.copy(alpha = 0.65f)),
                                )
                            }

                            Row(
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                NavBeamButton(
                                    label = "Import URL",
                                    onClick = profileSetupViewModel::openUrlDialog,
                                    icon = NavBeamIcons.Link,
                                    variant = BtnVariant.Secondary,
                                    size = BtnSize.Md,
                                    enabled = !uiState.isImportingFile && !uiState.isImportingUrl,
                                    modifier = Modifier.weight(1f),
                                )
                                NavBeamButton(
                                    label = "Paste JSON",
                                    onClick = profileSetupViewModel::openPasteDialog,
                                    icon = NavBeamIcons.Paste,
                                    variant = BtnVariant.Secondary,
                                    size = BtnSize.Md,
                                    enabled = !uiState.isImportingFile && !uiState.isImportingUrl,
                                    modifier = Modifier.weight(1f),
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
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = "Need a config? Find your bike on GitHub or grab the template.",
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
                val hasProfile = activeProfile.isConfigured
                if (!hasProfile && isOnboarding && onSkip != null) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .navigationBarsPadding()
                            .padding(horizontal = 20.dp, vertical = 10.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center,
                            modifier = Modifier
                                .heightIn(min = 40.dp)
                                .clip(CircleShape)
                                .background(if (colors.isDark) Color(0x1AFFFFFF) else Color(0x88FFFFFF))
                                .border(
                                    1.dp,
                                    if (colors.isDark) Color(0x26FFFFFF) else colors.line2.copy(alpha = 0.6f),
                                    CircleShape,
                                )
                                .clickable(onClick = onSkip)
                                .padding(horizontal = 18.dp, vertical = 8.dp),
                        ) {
                            Text(
                                text = "Skip for now",
                                color = colors.textMid,
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.Medium,
                                fontFamily = GeistFamily,
                            )
                            Spacer(Modifier.width(4.dp))
                            Icon(
                                imageVector = NavBeamIcons.ChevronRight,
                                contentDescription = null,
                                tint = colors.textLo,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                        Text(
                            text = "You can add one later in Menu → Hardware Profile.",
                            color = colors.textLo,
                            fontSize = 12.sp,
                            fontFamily = GeistFamily,
                        )
                    }
                } else {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            // Frosted glass CTA bar: semi-transparent surface over the gradient
                            .background(colors.surf1.copy(alpha = if (colors.isDark) 0.72f else 0.88f))
                            .navigationBarsPadding(),
                    ) {
                        NavBeamDivider()
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 20.dp, vertical = 16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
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
    val pillBg = if (colors.isDark) colors.primaryTint else Color(0x99FFFFFF)
    val pillBorder = if (colors.isDark) colors.primary.copy(alpha = 0.35f) else Color.White

    Box(
        modifier = modifier
            .fillMaxWidth()
            .windowInsetsPadding(
                WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
            )
            .padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 10.dp),
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier
                    .clip(CircleShape)
                    .background(pillBg)
                    .border(1.dp, pillBorder, CircleShape)
                    .padding(horizontal = 12.dp, vertical = 5.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(colors.primary),
                )
                Text(
                    text = "STEP 1 OF 2  ·  HARDWARE PROFILE",
                    color = colors.primary,
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = GeistMonoFamily,
                    letterSpacing = 0.8.sp,
                    maxLines = 1,
                )
            }

            Spacer(Modifier.height(12.dp))

            Text(
                text = "Connect Your Dash",
                color = colors.textHi,
                fontFamily = GeistFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 27.sp,
                lineHeight = 32.sp,
                letterSpacing = (-0.7).sp,
                textAlign = TextAlign.Center,
                maxLines = 2,
            )

            Spacer(Modifier.height(5.dp))

            Text(
                text = "Import your display's config file to enable Wi-Fi streaming and dash navigation.",
                color = colors.textMid,
                fontFamily = GeistFamily,
                fontSize = 13.5.sp,
                lineHeight = 19.sp,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(horizontal = 12.dp),
            )
        }

        if (showShare) {
            IconButton(
                onClick = onShare,
                modifier = Modifier.align(Alignment.TopEnd),
            ) {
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
                .background(
                    Brush.verticalGradient(
                        listOf(Color(0xFFDCE8F4), Color(0xFFEEF3F8), Color(0xFFE1EBF5)),
                    ),
                ),
        ) {
            OnboardingProfileHeader(showShare = false, onShare = {})
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                EmptyProfileHeroCard(onAddClick = {})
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
                .background(
                    Brush.verticalGradient(
                        listOf(Color(0xFF0E1D2B), NavBeamTheme.colors.bg1, NavBeamTheme.colors.bg0),
                    ),
                ),
        ) {
            OnboardingProfileHeader(showShare = true, onShare = {})
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                EmptyProfileHeroCard(onAddClick = {})
            }
        }
    }
}
