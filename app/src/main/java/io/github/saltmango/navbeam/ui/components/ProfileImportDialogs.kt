package io.github.saltmango.navbeam.ui.components

import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.saltmango.navbeam.dash.profile.DashProfile
import io.github.saltmango.navbeam.dash.profile.DisplayShape
import io.github.saltmango.navbeam.ui.NavBeamIcons
import io.github.saltmango.navbeam.ui.theme.GeistFamily
import io.github.saltmango.navbeam.ui.theme.GeistMonoFamily
import io.github.saltmango.navbeam.ui.theme.NavBeamTheme
import io.github.saltmango.navbeam.viewmodel.PendingProfileImport
import io.github.saltmango.navbeam.viewmodel.ProfileSetupEvent
import io.github.saltmango.navbeam.viewmodel.ProfileSetupViewModel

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
fun PasteProfileJsonDialog(
    pastedJson: String,
    pasteError: String?,
    onJsonChange: (String) -> Unit,
    onPasteFromClipboard: () -> Unit,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    confirmLabel: String = "Validate",
) {
    val colors = NavBeamTheme.colors
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colors.surf1,
        title = {
            Text(
                text = "Paste Profile JSON",
                color = colors.textHi,
                fontSize = 17.sp,
                fontWeight = FontWeight.SemiBold,
                fontFamily = GeistFamily,
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = "Paste your profile JSON below:",
                        color = colors.textLo,
                        fontSize = 12.sp,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = onPasteFromClipboard) {
                        Text(
                            "From Clipboard",
                            color = colors.primary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }

                OutlinedTextField(
                    value = pastedJson,
                    onValueChange = onJsonChange,
                    placeholder = {
                        Text(
                            "{\n  \"id\": \"my_dash\",\n  ...\n}",
                            color = colors.textLo,
                            fontFamily = GeistMonoFamily,
                            fontSize = 11.5.sp,
                        )
                    },
                    textStyle = TextStyle(
                        color = colors.textHi,
                        fontFamily = GeistMonoFamily,
                        fontSize = 11.5.sp,
                    ),
                    minLines = 6,
                    maxLines = 10,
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
                    Text(
                        text = pasteError,
                        color = colors.alert,
                        fontSize = 11.5.sp,
                        lineHeight = 15.5.sp,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text(confirmLabel, color = colors.primary, fontWeight = FontWeight.SemiBold)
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
    val colors = NavBeamTheme.colors
    AlertDialog(
        onDismissRequest = { if (!isImporting) onDismiss() },
        containerColor = colors.surf1,
        title = {
            Text(
                text = "Import Profile from URL",
                color = colors.textHi,
                fontSize = 17.sp,
                fontWeight = FontWeight.SemiBold,
                fontFamily = GeistFamily,
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = "Paste an HTTPS or GitHub profile link (.json / .navbeam):",
                        color = colors.textLo,
                        fontSize = 12.sp,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(
                        enabled = !isImporting,
                        onClick = onPasteFromClipboard,
                    ) {
                        Text(
                            "From Clipboard",
                            color = colors.primary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }

                OutlinedTextField(
                    value = urlInput,
                    onValueChange = onUrlChange,
                    enabled = !isImporting,
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    placeholder = {
                        Text(
                            "https://github.com/...",
                            color = colors.textLo,
                            fontFamily = GeistMonoFamily,
                            fontSize = 12.sp,
                        )
                    },
                    textStyle = TextStyle(
                        color = colors.textHi,
                        fontFamily = GeistMonoFamily,
                        fontSize = 12.sp,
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
                    Text(
                        text = "Target host: $previewHost",
                        color = colors.textMid,
                        fontSize = 11.5.sp,
                        fontFamily = GeistMonoFamily,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                if (isImporting) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.padding(top = 2.dp),
                    ) {
                        CircularProgressIndicator(
                            color = colors.primary,
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(16.dp),
                        )
                        Text(
                            text = "Downloading & validating profile…",
                            color = colors.textMid,
                            fontSize = 12.sp,
                            fontFamily = GeistFamily,
                        )
                    }
                }

                if (urlError != null) {
                    Text(
                        text = urlError,
                        color = colors.alert,
                        fontSize = 11.5.sp,
                        lineHeight = 15.5.sp,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = !isImporting,
                onClick = onImport,
            ) {
                Text(
                    text = if (isImporting) "Fetching…" else "Import",
                    color = colors.primary,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        },
        dismissButton = {
            TextButton(
                enabled = !isImporting,
                onClick = onDismiss,
            ) {
                Text("Cancel", color = colors.textMid)
            }
        },
    )
}

@Composable
fun VerifyProfileDialog(
    pending: PendingProfileImport,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = NavBeamTheme.colors
    val candidate = pending.profile
    val shapeLabel = when (candidate.display.shape) {
        DisplayShape.CIRCLE -> "Circle"
        DisplayShape.RECTANGLE -> "Rectangle"
        null -> "Unknown"
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colors.surf1,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = NavBeamIcons.Verified,
                    contentDescription = null,
                    tint = colors.primary,
                    modifier = Modifier.size(20.dp),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "Verify Profile",
                    color = colors.textHi,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold,
                    fontFamily = GeistFamily,
                )
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "Source: ${pending.sourceLabel}",
                    color = colors.textLo,
                    fontSize = 11.5.sp,
                    fontFamily = GeistMonoFamily,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                NavBeamCard(modifier = Modifier.fillMaxWidth(), padding = 12.dp) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = candidate.name,
                            color = colors.textHi,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = GeistFamily,
                        )
                        Text(
                            text = buildString {
                                append("id: ${candidate.id}")
                                if (candidate.firmwareVersion.isNotBlank()) {
                                    append("  ·  fw: ${candidate.firmwareVersion}")
                                }
                            },
                            color = colors.textLo,
                            fontSize = 11.5.sp,
                            fontFamily = GeistMonoFamily,
                        )
                        if (candidate.description.isNotBlank()) {
                            Text(
                                text = candidate.description,
                                color = colors.textMid,
                                fontSize = 12.sp,
                            )
                        }
                        NavBeamDivider(Modifier.padding(vertical = 4.dp))
                        VerifySpecLine(
                            label = "Display",
                            value = "${candidate.display.width}×${candidate.display.height} ($shapeLabel) · ${candidate.display.activeBitrateBps / 1000} kbps",
                        )
                        VerifySpecLine(
                            label = "Wi-Fi",
                            value = "${candidate.network.defaultSsidPrefix}* → ${candidate.network.gatewayIp}",
                        )
                        VerifySpecLine(
                            label = "UDP Ports",
                            value = "TX :${candidate.network.controlTxPort} · RX :${candidate.network.controlRxPort} · RTP :${candidate.network.videoRtpPort}",
                        )
                        VerifySpecLine(
                            label = "Protocol",
                            value = "${candidate.protocol.magic} · ${candidate.protocol.authType}",
                        )
                        VerifySpecLine(
                            label = "Controls",
                            value = "${candidate.maneuvers.size} turn icons · ${candidate.inputs.size} buttons",
                        )
                    }
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(colors.primaryTint)
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                ) {
                    Icon(
                        imageVector = NavBeamIcons.Check,
                        contentDescription = null,
                        tint = colors.primary,
                        modifier = Modifier.size(15.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "Profile checks passed — ready to use.",
                        color = colors.primary,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Medium,
                        lineHeight = 15.sp,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text("Activate Profile", color = colors.primary, fontWeight = FontWeight.SemiBold)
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
private fun VerifySpecLine(label: String, value: String) {
    val colors = NavBeamTheme.colors
    Row(
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(
            text = label,
            color = colors.textLo,
            fontSize = 11.5.sp,
            fontFamily = GeistFamily,
        )
        Spacer(Modifier.width(12.dp))
        Text(
            text = value,
            color = colors.textHi,
            fontSize = 11.5.sp,
            fontFamily = GeistMonoFamily,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
