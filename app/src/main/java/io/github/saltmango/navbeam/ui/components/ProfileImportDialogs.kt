package io.github.saltmango.navbeam.ui.components

import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import android.os.Build
import android.view.WindowManager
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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import io.github.saltmango.navbeam.dash.profile.DashProfile
import io.github.saltmango.navbeam.dash.profile.DisplayConfig
import io.github.saltmango.navbeam.dash.profile.DisplayShape
import io.github.saltmango.navbeam.dash.profile.NetworkConfig
import io.github.saltmango.navbeam.dash.profile.ProtocolConfig
import io.github.saltmango.navbeam.ui.NavBeamIcons
import io.github.saltmango.navbeam.ui.theme.GeistFamily
import io.github.saltmango.navbeam.ui.theme.GeistMonoFamily
import io.github.saltmango.navbeam.ui.theme.NavBeamTheme
import io.github.saltmango.navbeam.viewmodel.PendingProfileImport
import io.github.saltmango.navbeam.viewmodel.ProfileSetupEvent
import io.github.saltmango.navbeam.viewmodel.ProfileSetupViewModel
import io.github.saltmango.navbeam.viewmodel.ThemeMode

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LoadProfileModal(
    visible: Boolean,
    profileSetupViewModel: ProfileSetupViewModel,
    hasActiveConnection: Boolean,
    onDisconnect: () -> Unit,
    onDismiss: () -> Unit,
    onActivated: (DashProfile) -> Unit = {},
) {
    val ctx = LocalContext.current
    val colors = NavBeamTheme.colors
    val uiState by profileSetupViewModel.uiState.collectAsState()

    val openDocumentMimeTypes = remember { arrayOf("*/*") }
    val importLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        if (uri != null) {
            profileSetupViewModel.importFromUri(uri)
        }
    }

    LaunchedEffect(visible, profileSetupViewModel) {
        if (!visible) return@LaunchedEffect
        profileSetupViewModel.events.collect { event ->
            when (event) {
                is ProfileSetupEvent.ShowToast -> {
                    Toast.makeText(ctx, event.message, Toast.LENGTH_SHORT).show()
                }
                is ProfileSetupEvent.Activated -> {
                    onDismiss()
                    onActivated(event.profile)
                }
                is ProfileSetupEvent.LaunchIntent -> Unit
            }
        }
    }

    if (visible) {
        ModalBottomSheet(
            onDismissRequest = {
                profileSetupViewModel.dismissImportError()
                onDismiss()
            },
            containerColor = colors.surf1,
            dragHandle = { BottomSheetDefaults.DragHandle(color = colors.line) },
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Load Display Profile",
                            color = colors.textHi,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = GeistFamily,
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = "Upload a .navbeam or .json config file, or paste the raw JSON for your display model.",
                            color = colors.textMid,
                            fontSize = 13.sp,
                            lineHeight = 18.sp,
                            fontFamily = GeistFamily,
                        )
                    }
                    if (uiState.isImportingFile) {
                        Spacer(Modifier.width(12.dp))
                        CircularProgressIndicator(
                            color = colors.primary,
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(20.dp),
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
                            .padding(12.dp),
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
                            onClick = { profileSetupViewModel.dismissImportError() },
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

                Column(
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    NavBeamButton(
                        label = if (uiState.isImportingFile) "Reading…" else "Upload Profile File",
                        onClick = { importLauncher.launch(openDocumentMimeTypes) },
                        icon = NavBeamIcons.UploadFile,
                        variant = BtnVariant.Primary,
                        size = BtnSize.Lg,
                        enabled = !uiState.isImportingFile,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    NavBeamButton(
                        label = "Paste JSON",
                        onClick = { profileSetupViewModel.openPasteDialog() },
                        icon = NavBeamIcons.Paste,
                        variant = BtnVariant.Secondary,
                        size = BtnSize.Lg,
                        enabled = !uiState.isImportingFile,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
    }

    if (visible && uiState.pasteDialogVisible) {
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
            confirmLabel = "Load",
        )
    }

    val pending = uiState.pendingVerification
    if (visible && pending != null) {
        VerifyProfileDialog(
            pending = pending,
            onConfirm = {
                profileSetupViewModel.activatePendingProfile(
                    hasActiveConnection = hasActiveConnection,
                    onDisconnect = onDisconnect,
                    markOnboarded = true,
                )
            },
            onDismiss = profileSetupViewModel::dismissPendingVerification,
        )
    }
}

@Composable
private fun ApplyDialogWindowBlur(
    blurRadius: Dp = 22.dp,
    dimAmount: Float = 0.42f,
) {
    val view = LocalView.current
    val density = LocalDensity.current
    val radiusPx = with(density) { blurRadius.roundToPx() }
    DisposableEffect(view, radiusPx, dimAmount) {
        val window = (view.parent as? DialogWindowProvider)?.window
        if (window != null) {
            window.setDimAmount(dimAmount)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                window.addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
                window.attributes = window.attributes.apply {
                    blurBehindRadius = radiusPx
                }
            }
        }
        onDispose {}
    }
}

@Composable
private fun GlassImportDialogShell(
    icon: ImageVector,
    title: String,
    subtitle: String,
    onDismiss: () -> Unit,
    closeEnabled: Boolean = true,
    body: @Composable ColumnScope.() -> Unit,
    footer: @Composable RowScope.() -> Unit,
) {
    val colors = NavBeamTheme.colors
    val dialogShape = RoundedCornerShape(26.dp)
    val cardBg = if (colors.isDark) Color(0xEB11202E) else Color(0xF5FFFFFF)
    val borderBrush = Brush.verticalGradient(
        if (colors.isDark) {
            listOf(colors.primary.copy(alpha = 0.36f), colors.line.copy(alpha = 0.85f))
        } else {
            listOf(Color.White, colors.line2)
        },
    )

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .imePadding()
            .padding(horizontal = 20.dp, vertical = 24.dp)
            .widthIn(max = 420.dp)
            .heightIn(max = 660.dp)
            .shadow(
                elevation = 24.dp,
                shape = dialogShape,
                ambientColor = colors.shadow,
                spotColor = colors.shadow,
            )
            .clip(dialogShape)
            .background(cardBg)
            .background(
                Brush.radialGradient(
                    colors = listOf(
                        colors.primary.copy(alpha = if (colors.isDark) 0.12f else 0.06f),
                        Color.Transparent,
                    ),
                    radius = 520f,
                ),
            )
            .border(1.dp, borderBrush, dialogShape),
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
                    imageVector = icon,
                    contentDescription = null,
                    tint = colors.primary,
                    modifier = Modifier.size(21.dp),
                )
            }

            Spacer(Modifier.width(12.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    color = colors.textHi,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = GeistFamily,
                    letterSpacing = (-0.3).sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = subtitle,
                    color = colors.textMid,
                    fontSize = 12.5.sp,
                    fontFamily = GeistFamily,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 2.dp),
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
                    .clickable(enabled = closeEnabled, onClick = onDismiss),
            ) {
                Icon(
                    imageVector = NavBeamIcons.X,
                    contentDescription = "Close",
                    tint = if (closeEnabled) colors.textMid else colors.textLo,
                    modifier = Modifier.size(16.dp),
                )
            }
        }

        NavBeamDivider()

        Column(
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f, fill = false)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 18.dp),
            content = body,
        )

        NavBeamDivider()

        Row(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 16.dp),
            content = footer,
        )
    }
}

@Composable
private fun ModalFieldLabelRow(
    label: String,
    enabled: Boolean = true,
    onPasteFromClipboard: () -> Unit,
) {
    val colors = NavBeamTheme.colors
    Row(
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(
            text = label,
            color = colors.textLo,
            fontSize = 10.5.sp,
            fontFamily = GeistMonoFamily,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = 0.8.sp,
        )
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            modifier = Modifier
                .clip(RoundedCornerShape(8.dp))
                .background(colors.primaryTint)
                .border(1.dp, colors.primary.copy(alpha = 0.24f), RoundedCornerShape(8.dp))
                .clickable(enabled = enabled, onClick = onPasteFromClipboard)
                .padding(horizontal = 9.dp, vertical = 5.dp),
        ) {
            Icon(
                imageVector = NavBeamIcons.Paste,
                contentDescription = null,
                tint = colors.primary,
                modifier = Modifier.size(13.dp),
            )
            Text(
                text = "From Clipboard",
                color = colors.primary,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.SemiBold,
                fontFamily = GeistFamily,
            )
        }
    }
}

@Composable
private fun ModalErrorBanner(message: String) {
    val colors = NavBeamTheme.colors
    Row(
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(colors.alertTint)
            .border(1.dp, colors.alert.copy(alpha = 0.30f), RoundedCornerShape(12.dp))
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Icon(
            imageVector = NavBeamIcons.ErrorOutline,
            contentDescription = null,
            tint = colors.alert,
            modifier = Modifier
                .padding(top = 1.dp)
                .size(16.dp),
        )
        Text(
            text = message,
            color = colors.alert,
            fontSize = 12.sp,
            lineHeight = 16.sp,
            fontFamily = GeistFamily,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
fun PasteProfileJsonDialog(
    pastedJson: String,
    pasteError: String?,
    onJsonChange: (String) -> Unit,
    onPasteFromClipboard: () -> Unit,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    confirmLabel: String = "Validate",
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        ApplyDialogWindowBlur()
        PasteProfileJsonDialogCard(
            pastedJson = pastedJson,
            pasteError = pasteError,
            onJsonChange = onJsonChange,
            onPasteFromClipboard = onPasteFromClipboard,
            onConfirm = onConfirm,
            onDismiss = onDismiss,
            confirmLabel = confirmLabel,
        )
    }
}

@Composable
private fun PasteProfileJsonDialogCard(
    pastedJson: String,
    pasteError: String?,
    onJsonChange: (String) -> Unit,
    onPasteFromClipboard: () -> Unit,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    confirmLabel: String = "Validate",
) {
    val colors = NavBeamTheme.colors
    val fieldShape = RoundedCornerShape(14.dp)

    GlassImportDialogShell(
        icon = NavBeamIcons.Paste,
        title = "Paste Profile JSON",
        subtitle = "Raw .json or .navbeam configuration",
        onDismiss = onDismiss,
        body = {
            ModalFieldLabelRow(
                label = "JSON PAYLOAD",
                onPasteFromClipboard = onPasteFromClipboard,
            )

            OutlinedTextField(
                value = pastedJson,
                onValueChange = onJsonChange,
                shape = fieldShape,
                placeholder = {
                    Text(
                        "{\n  \"id\": \"my_dash\",\n  ...\n}",
                        color = colors.textLo,
                        fontFamily = GeistMonoFamily,
                        fontSize = 12.sp,
                        lineHeight = 17.sp,
                    )
                },
                textStyle = TextStyle(
                    color = colors.textHi,
                    fontFamily = GeistMonoFamily,
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                ),
                minLines = 6,
                maxLines = 9,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = colors.primary,
                    unfocusedBorderColor = colors.line2,
                    focusedContainerColor = colors.surf2,
                    unfocusedContainerColor = colors.surf2,
                    cursorColor = colors.primary,
                ),
                modifier = Modifier.fillMaxWidth(),
            )

            if (pasteError != null) {
                ModalErrorBanner(message = pasteError)
            }
        },
        footer = {
            NavBeamButton(
                label = "Cancel",
                onClick = onDismiss,
                variant = BtnVariant.Ghost,
                size = BtnSize.Md,
                modifier = Modifier.weight(1f),
            )
            NavBeamButton(
                label = confirmLabel,
                onClick = onConfirm,
                icon = NavBeamIcons.Check,
                variant = BtnVariant.Primary,
                size = BtnSize.Md,
                modifier = Modifier.weight(1.4f),
            )
        },
    )
}

@Composable
fun ImportProfileUrlDialog(
    urlInput: String,
    previewHost: String?,
    urlError: String?,
    isImporting: Boolean,
    onUrlChange: (String) -> Unit,
    onPasteFromClipboard: () -> Unit,
    onImport: () -> Unit,
    onDismiss: () -> Unit,
) {
    Dialog(
        onDismissRequest = { if (!isImporting) onDismiss() },
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        ApplyDialogWindowBlur()
        ImportProfileUrlDialogCard(
            urlInput = urlInput,
            previewHost = previewHost,
            urlError = urlError,
            isImporting = isImporting,
            onUrlChange = onUrlChange,
            onPasteFromClipboard = onPasteFromClipboard,
            onImport = onImport,
            onDismiss = onDismiss,
        )
    }
}

@Composable
private fun ImportProfileUrlDialogCard(
    urlInput: String,
    previewHost: String?,
    urlError: String?,
    isImporting: Boolean,
    onUrlChange: (String) -> Unit,
    onPasteFromClipboard: () -> Unit,
    onImport: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = NavBeamTheme.colors
    val fieldShape = RoundedCornerShape(14.dp)

    GlassImportDialogShell(
        icon = NavBeamIcons.Link,
        title = "Import Profile from URL",
        subtitle = "HTTPS or GitHub link (.json / .navbeam)",
        onDismiss = onDismiss,
        closeEnabled = !isImporting,
        body = {
            ModalFieldLabelRow(
                label = "PROFILE URL",
                enabled = !isImporting,
                onPasteFromClipboard = onPasteFromClipboard,
            )

            OutlinedTextField(
                value = urlInput,
                onValueChange = onUrlChange,
                enabled = !isImporting,
                singleLine = true,
                shape = fieldShape,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                placeholder = {
                    Text(
                        "https://github.com/...",
                        color = colors.textLo,
                        fontFamily = GeistMonoFamily,
                        fontSize = 12.5.sp,
                    )
                },
                trailingIcon = if (urlInput.isNotEmpty() && !isImporting) {
                    {
                        IconButton(onClick = { onUrlChange("") }) {
                            Icon(
                                imageVector = NavBeamIcons.X,
                                contentDescription = "Clear URL",
                                tint = colors.textLo,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }
                } else null,
                textStyle = TextStyle(
                    color = colors.textHi,
                    fontFamily = GeistMonoFamily,
                    fontSize = 12.5.sp,
                ),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = colors.primary,
                    unfocusedBorderColor = colors.line2,
                    focusedContainerColor = colors.surf2,
                    unfocusedContainerColor = colors.surf2,
                    cursorColor = colors.primary,
                ),
                modifier = Modifier.fillMaxWidth(),
            )

            if (previewHost != null) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(colors.surf2)
                        .border(1.dp, colors.line, RoundedCornerShape(10.dp))
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                ) {
                    Icon(
                        imageVector = NavBeamIcons.Link,
                        contentDescription = null,
                        tint = colors.primary,
                        modifier = Modifier.size(14.dp),
                    )
                    Text(
                        text = "Target host: $previewHost",
                        color = colors.textMid,
                        fontSize = 11.5.sp,
                        fontFamily = GeistMonoFamily,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            if (isImporting) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(colors.primaryTint)
                        .border(1.dp, colors.primaryTint2, RoundedCornerShape(10.dp))
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                ) {
                    CircularProgressIndicator(
                        color = colors.primary,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = "Downloading & validating profile…",
                        color = colors.textHi,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        fontFamily = GeistFamily,
                    )
                }
            }

            if (urlError != null) {
                ModalErrorBanner(message = urlError)
            }
        },
        footer = {
            NavBeamButton(
                label = "Cancel",
                onClick = onDismiss,
                variant = BtnVariant.Ghost,
                size = BtnSize.Md,
                enabled = !isImporting,
                modifier = Modifier.weight(1f),
            )
            NavBeamButton(
                label = if (isImporting) "Fetching…" else "Import",
                onClick = onImport,
                icon = if (isImporting) null else NavBeamIcons.Download,
                variant = BtnVariant.Primary,
                size = BtnSize.Md,
                enabled = !isImporting,
                modifier = Modifier.weight(1.4f),
            )
        },
    )
}

@Composable
fun VerifyProfileDialog(
    pending: PendingProfileImport,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        ApplyDialogWindowBlur()
        VerifyProfileDialogCard(
            pending = pending,
            onConfirm = onConfirm,
            onDismiss = onDismiss,
        )
    }
}

@Composable
private fun VerifyProfileDialogCard(
    pending: PendingProfileImport,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = NavBeamTheme.colors
    val candidate = pending.profile
    val shapeLabel = when (candidate.display.shape) {
        DisplayShape.CIRCLE -> "Circle"
        DisplayShape.RECTANGLE -> "Rectangle"
        null -> "Default"
    }
    val authLabel = when (candidate.protocol.authType) {
        "RSA_AES_256" -> "RSA + AES-256"
        "NONE" -> "Open (None)"
        else -> candidate.protocol.authType.ifBlank { "Unspecified" }
    }
    val dialogShape = RoundedCornerShape(26.dp)
    val borderBrush = Brush.verticalGradient(
        if (colors.isDark) {
            listOf(colors.line3.copy(alpha = 0.7f), colors.line.copy(alpha = 0.8f))
        } else {
            listOf(Color.White, colors.line2)
        },
    )

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 24.dp)
            .widthIn(max = 420.dp)
            .heightIn(max = 680.dp)
            .shadow(
                elevation = 20.dp,
                shape = dialogShape,
                ambientColor = colors.shadow,
                spotColor = colors.shadow,
            )
            .clip(dialogShape)
            .background(colors.surf1)
            .background(
                Brush.radialGradient(
                    colors = listOf(
                        colors.success.copy(alpha = if (colors.isDark) 0.11f else 0.06f),
                        Color.Transparent,
                    ),
                    radius = 520f,
                ),
            )
            .border(1.dp, borderBrush, dialogShape),
    ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 20.dp, end = 20.dp, top = 20.dp, bottom = 16.dp),
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(13.dp))
                        .background(colors.successTint)
                        .border(1.dp, colors.success.copy(alpha = 0.30f), RoundedCornerShape(13.dp)),
                ) {
                    Icon(
                        imageVector = NavBeamIcons.Verified,
                        contentDescription = null,
                        tint = colors.success,
                        modifier = Modifier.size(22.dp),
                    )
                }

                Spacer(Modifier.width(12.dp))

                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = "Verify Profile",
                            color = colors.textHi,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = GeistFamily,
                            letterSpacing = (-0.3).sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        NavBeamBadge(label = "VERIFIED", tone = ChipTone.Success)
                    }
                    Text(
                        text = pending.sourceLabel,
                        color = colors.textLo,
                        fontSize = 11.5.sp,
                        fontFamily = GeistMonoFamily,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 3.dp),
                    )
                }
            }

            NavBeamDivider()

            Column(
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 16.dp),
            ) {
                Text(
                    text = candidate.name,
                    color = colors.textHi,
                    fontSize = 16.5.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = GeistFamily,
                    letterSpacing = (-0.2).sp,
                )

                val hasFirmware = candidate.firmwareVersion.isNotBlank()
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(if (hasFirmware) colors.primaryTint else colors.warnTint)
                        .border(
                            width = 1.25.dp,
                            color = if (hasFirmware) colors.primaryTint2 else colors.warn.copy(alpha = 0.35f),
                            shape = RoundedCornerShape(14.dp),
                        )
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                ) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(38.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (hasFirmware) colors.primary else colors.warn),
                    ) {
                        Icon(
                            imageVector = NavBeamIcons.Dash,
                            contentDescription = null,
                            tint = when {
                                hasFirmware -> colors.onPrimary
                                colors.isDark -> colors.bg0
                                else -> Color.White
                            },
                            modifier = Modifier.size(20.dp),
                        )
                    }

                    Spacer(Modifier.width(12.dp))

                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "FIRMWARE VERSION",
                            color = if (hasFirmware) colors.primary else colors.warn,
                            fontSize = 10.sp,
                            fontFamily = GeistMonoFamily,
                            fontWeight = FontWeight.SemiBold,
                            letterSpacing = 0.8.sp,
                        )
                        Text(
                            text = if (hasFirmware) "v${candidate.firmwareVersion}" else "Unspecified",
                            color = colors.textHi,
                            fontSize = 20.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = GeistMonoFamily,
                            letterSpacing = (-0.4).sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(top = 1.dp),
                        )
                    }

                    if (candidate.version > 0) {
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = "Schema v${candidate.version}",
                            color = colors.textMid,
                            fontSize = 10.5.sp,
                            fontFamily = GeistMonoFamily,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(colors.surf1)
                                .border(1.dp, colors.line, RoundedCornerShape(6.dp))
                                .padding(horizontal = 7.dp, vertical = 3.dp),
                        )
                    }
                }

                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        VerifySpecTile(
                            label = "DISPLAY",
                            value = "${candidate.display.width}×${candidate.display.height}",
                            sub = "$shapeLabel · ${candidate.display.activeBitrateBps / 1000} kbps",
                            modifier = Modifier.weight(1f),
                        )
                        VerifySpecTile(
                            label = "WI-FI",
                            value = candidate.network.gatewayIp.ifBlank { "Unspecified" },
                            sub = "SSID ${candidate.network.defaultSsidPrefix}*",
                            modifier = Modifier.weight(1f),
                        )
                    }
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        VerifySpecTile(
                            label = "PROTOCOL",
                            value = authLabel,
                            sub = "Magic ${candidate.protocol.magic}",
                            modifier = Modifier.weight(1f),
                        )
                        VerifySpecTile(
                            label = "CONTROLS",
                            value = "${candidate.inputs.size} buttons",
                            sub = "${candidate.maneuvers.size} turn icons",
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }

            NavBeamDivider()

            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 16.dp),
            ) {
                NavBeamButton(
                    label = "Cancel",
                    onClick = onDismiss,
                    variant = BtnVariant.Ghost,
                    size = BtnSize.Md,
                    modifier = Modifier.weight(1f),
                )
                NavBeamButton(
                    label = "Activate Profile",
                    onClick = onConfirm,
                    icon = NavBeamIcons.Check,
                    variant = BtnVariant.Primary,
                    size = BtnSize.Md,
                    modifier = Modifier.weight(1.5f),
                )
            }
        }
}

@Composable
fun SwitchProfileConfirmDialog(
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = NavBeamTheme.colors
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colors.surf1,
        title = { Text("Restart Active Stream?", color = colors.textHi) },
        text = {
            Text(
                "Switching hardware profiles requires disconnecting the current dash session so new video and network parameters can take effect.",
                color = colors.textLo,
                fontSize = 13.sp,
            )
        },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text("Disconnect & Apply", color = colors.alert, fontWeight = FontWeight.SemiBold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel", color = colors.textMid)
            }
        },
    )
}

@Composable
fun ShareProfilePasswordDialog(
    onShareRedacted: () -> Unit,
    onShareWithPassword: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = NavBeamTheme.colors
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colors.surf1,
        title = { Text("Include Wi-Fi Password?", color = colors.textHi) },
        text = {
            Text(
                "This profile contains a default dash Wi-Fi password. Choose whether to redact it before sharing publicly.",
                color = colors.textLo,
                fontSize = 13.sp,
            )
        },
        confirmButton = {
            TextButton(onClick = onShareRedacted) {
                Text("Share without Password", color = colors.primary, fontWeight = FontWeight.SemiBold)
            }
        },
        dismissButton = {
            TextButton(onClick = onShareWithPassword) {
                Text("Include Password", color = colors.textMid)
            }
        },
    )
}

@Composable
private fun VerifySpecTile(
    label: String,
    value: String,
    sub: String,
    modifier: Modifier = Modifier,
) {
    val colors = NavBeamTheme.colors
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(colors.surf2)
            .border(1.dp, colors.line, RoundedCornerShape(12.dp))
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Text(
            text = label,
            color = colors.textLo,
            fontSize = 10.sp,
            fontFamily = GeistMonoFamily,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = 0.6.sp,
        )
        Text(
            text = value,
            color = colors.textHi,
            fontSize = 13.5.sp,
            fontWeight = FontWeight.SemiBold,
            fontFamily = GeistMonoFamily,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 3.dp),
        )
        Text(
            text = sub,
            color = colors.textMid,
            fontSize = 11.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 2.dp),
        )
    }
}

private fun previewPendingProfile(): PendingProfileImport = PendingProfileImport(
    profile = DashProfile(
        id = "standard_k1g",
        name = "Standard K1G TFT (FW 11.63)",
        version = 1,
        firmwareVersion = "11.63",
        description = "Standard profile for K1G round TFT displays on firmware 11.63",
        network = NetworkConfig(
            defaultSsidPrefix = "DASH_",
            gatewayIp = "192.168.1.1",
            controlTxPort = 2000,
            controlRxPort = 2002,
            videoRtpPort = 5000,
        ),
        display = DisplayConfig(
            width = 526,
            height = 300,
            shape = DisplayShape.CIRCLE,
            activeBitrateBps = 200_000,
        ),
        protocol = ProtocolConfig(
            magic = "K1G",
            authType = "RSA_AES_256",
        ),
        inputs = mapOf("UP" to 1, "DOWN" to 2, "LEFT" to 3, "RIGHT" to 4, "OK" to 5, "BACK" to 6),
        maneuvers = (1..90).associate { it.let { n -> "m_$n" to n } },
    ),
    sourceLabel = "trippledash_k1g_11.63.json",
)

@Preview(showBackground = true)
@Composable
private fun VerifyProfileDialogLightPreview() {
    NavBeamTheme(mode = ThemeMode.Light) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .fillMaxWidth()
                .background(NavBeamTheme.colors.scrim),
        ) {
            VerifyProfileDialogCard(
                pending = previewPendingProfile(),
                onConfirm = {},
                onDismiss = {},
            )
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun VerifyProfileDialogDarkPreview() {
    NavBeamTheme(mode = ThemeMode.Dark) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .fillMaxWidth()
                .background(NavBeamTheme.colors.scrim),
        ) {
            VerifyProfileDialogCard(
                pending = previewPendingProfile(),
                onConfirm = {},
                onDismiss = {},
            )
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun PasteProfileJsonDialogLightPreview() {
    NavBeamTheme(mode = ThemeMode.Light) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .fillMaxWidth()
                .background(NavBeamTheme.colors.scrim),
        ) {
            PasteProfileJsonDialogCard(
                pastedJson = "",
                pasteError = null,
                onJsonChange = {},
                onPasteFromClipboard = {},
                onConfirm = {},
                onDismiss = {},
            )
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun PasteProfileJsonDialogDarkPreview() {
    NavBeamTheme(mode = ThemeMode.Dark) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .fillMaxWidth()
                .background(NavBeamTheme.colors.scrim),
        ) {
            PasteProfileJsonDialogCard(
                pastedJson = "",
                pasteError = null,
                onJsonChange = {},
                onPasteFromClipboard = {},
                onConfirm = {},
                onDismiss = {},
            )
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun ImportProfileUrlDialogLightPreview() {
    NavBeamTheme(mode = ThemeMode.Light) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .fillMaxWidth()
                .background(NavBeamTheme.colors.scrim),
        ) {
            ImportProfileUrlDialogCard(
                urlInput = "",
                previewHost = null,
                urlError = null,
                isImporting = false,
                onUrlChange = {},
                onPasteFromClipboard = {},
                onImport = {},
                onDismiss = {},
            )
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun ImportProfileUrlDialogDarkPreview() {
    NavBeamTheme(mode = ThemeMode.Dark) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .fillMaxWidth()
                .background(NavBeamTheme.colors.scrim),
        ) {
            ImportProfileUrlDialogCard(
                urlInput = "",
                previewHost = null,
                urlError = null,
                isImporting = false,
                onUrlChange = {},
                onPasteFromClipboard = {},
                onImport = {},
                onDismiss = {},
            )
        }
    }
}
