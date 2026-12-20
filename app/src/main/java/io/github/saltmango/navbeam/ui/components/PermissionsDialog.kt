package io.github.saltmango.navbeam.ui.components

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.app.ActivityCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import io.github.saltmango.navbeam.core.AppPermissionAction
import io.github.saltmango.navbeam.core.AppPermissionGrantStatus
import io.github.saltmango.navbeam.core.AppPermissionId
import io.github.saltmango.navbeam.core.AppPermissionItem
import io.github.saltmango.navbeam.core.AppPermissionsCatalog
import io.github.saltmango.navbeam.core.DeviceReadiness
import io.github.saltmango.navbeam.ui.NavBeamIcons
import io.github.saltmango.navbeam.ui.theme.GeistFamily
import io.github.saltmango.navbeam.ui.theme.NavBeamTheme
import io.github.saltmango.navbeam.viewmodel.ThemeMode

/**
 * Reusable modal listing app permissions with live grant status and per-item enable actions.
 * Used both on first Home open (`includeLocation = false`) and from Menu settings (`includeLocation = true`).
 */
@Composable
fun PermissionsModalDialog(
    includeLocation: Boolean,
    title: String,
    subtitle: String,
    noteText: String? = null,
    primaryDismissLabel: String = "Done",
    onPermissionsChanged: () -> Unit = {},
    onDismiss: () -> Unit,
) {
    val ctx = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    var items by remember(includeLocation) {
        mutableStateOf(AppPermissionsCatalog.snapshot(ctx, includeLocation = includeLocation))
    }

    fun refresh() {
        items = AppPermissionsCatalog.snapshot(ctx, includeLocation = includeLocation)
        onPermissionsChanged()
    }

    DisposableEffect(lifecycleOwner, includeLocation) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                refresh()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val settingsLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) {
        refresh()
    }

    var pendingSingleRuntime by remember { mutableStateOf<Pair<List<String>, Boolean>?>(null) }
    val runtimeLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { results ->
        refresh()
        val pending = pendingSingleRuntime
        pendingSingleRuntime = null
        if (pending != null) {
            val (perms, hadRationaleBefore) = pending
            val allGranted = perms.all { results[it] == true }
            if (!allGranted) {
                val activity = ctx.findActivity()
                val hasRationaleAfter = activity != null && perms.any {
                    ActivityCompat.shouldShowRequestPermissionRationale(activity, it)
                }
                if (!hadRationaleBefore && !hasRationaleAfter) {
                    Toast.makeText(ctx, "Enable this permission in App Settings", Toast.LENGTH_SHORT).show()
                    val opened = runCatching {
                        settingsLauncher.launch(DeviceReadiness.appSettingsIntent(ctx, forActivityResult = true))
                    }.isSuccess
                    if (!opened) {
                        Toast.makeText(ctx, "Unable to open App Settings", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
    }

    val missingRuntime = remember(items) {
        AppPermissionsCatalog.missingRuntimePermissions(items)
    }

    fun launchSpecialSettings(action: AppPermissionAction.SpecialSettings) {
        val launched = runCatching {
            settingsLauncher.launch(action.primaryIntent)
        }.isSuccess || (
            action.fallbackIntent != null && runCatching {
                settingsLauncher.launch(action.fallbackIntent)
            }.isSuccess
        )
        if (!launched) {
            Toast.makeText(ctx, "Unable to open permission settings", Toast.LENGTH_SHORT).show()
        }
    }

    fun enableItem(item: AppPermissionItem) {
        when (val action = AppPermissionsCatalog.actionFor(ctx, item.spec)) {
            is AppPermissionAction.Runtime -> {
                val activity = ctx.findActivity()
                val hadRationale = activity != null && action.permissions.any {
                    ActivityCompat.shouldShowRequestPermissionRationale(activity, it)
                }
                pendingSingleRuntime = action.permissions to hadRationale
                runtimeLauncher.launch(action.permissions.toTypedArray())
            }
            is AppPermissionAction.SpecialSettings -> launchSpecialSettings(action)
        }
    }

    fun enableAllRuntime() {
        if (missingRuntime.isEmpty()) return
        pendingSingleRuntime = null
        runtimeLauncher.launch(missingRuntime.toTypedArray())
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        PermissionsDialogCard(
            title = title,
            subtitle = subtitle,
            noteText = noteText,
            items = items,
            hasMissingRuntime = missingRuntime.isNotEmpty(),
            primaryDismissLabel = primaryDismissLabel,
            onEnableItem = ::enableItem,
            onEnableAllRuntime = ::enableAllRuntime,
            onOpenAppSettings = {
                launchSpecialSettings(
                    AppPermissionAction.SpecialSettings(
                        primaryIntent = DeviceReadiness.appSettingsIntent(ctx, forActivityResult = true),
                    ),
                )
            },
            onDismiss = onDismiss,
        )
    }
}

@Composable
private fun PermissionsDialogCard(
    title: String,
    subtitle: String,
    noteText: String?,
    items: List<AppPermissionItem>,
    hasMissingRuntime: Boolean,
    primaryDismissLabel: String,
    onEnableItem: (AppPermissionItem) -> Unit,
    onEnableAllRuntime: () -> Unit,
    onOpenAppSettings: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = NavBeamTheme.colors
    val dialogShape = RoundedCornerShape(24.dp)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 24.dp)
            .widthIn(max = 440.dp)
            .heightIn(max = 640.dp)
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
                .weight(1f, fill = false)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 16.dp),
        ) {
            if (!noteText.isNullOrBlank()) {
                Text(
                    text = noteText,
                    color = colors.textMid,
                    fontSize = 12.5.sp,
                    lineHeight = 18.sp,
                    fontFamily = GeistFamily,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(colors.surf2.copy(alpha = 0.65f))
                        .border(1.dp, colors.line, RoundedCornerShape(12.dp))
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                )
            }

            items.forEach { item ->
                PermissionEntryRow(
                    item = item,
                    onEnable = { onEnableItem(item) },
                )
            }
        }

        NavBeamDivider()

        Column(
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 20.dp, end = 20.dp, top = 14.dp, bottom = 18.dp),
        ) {
            if (hasMissingRuntime) {
                NavBeamButton(
                    label = "Enable All",
                    icon = NavBeamIcons.Verified,
                    variant = BtnVariant.Primary,
                    size = BtnSize.Md,
                    onClick = onEnableAllRuntime,
                    modifier = Modifier.fillMaxWidth(),
                )
                NavBeamButton(
                    label = primaryDismissLabel,
                    variant = BtnVariant.Ghost,
                    size = BtnSize.Sm,
                    onClick = onDismiss,
                    modifier = Modifier.fillMaxWidth(),
                )
            } else {
                NavBeamButton(
                    label = primaryDismissLabel,
                    variant = BtnVariant.Primary,
                    size = BtnSize.Md,
                    onClick = onDismiss,
                    modifier = Modifier.fillMaxWidth(),
                )
                NavBeamButton(
                    label = "Open App Settings",
                    icon = NavBeamIcons.OpenInNew,
                    variant = BtnVariant.Ghost,
                    size = BtnSize.Sm,
                    onClick = onOpenAppSettings,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

@Composable
private fun PermissionEntryRow(
    item: AppPermissionItem,
    onEnable: () -> Unit,
) {
    val colors = NavBeamTheme.colors
    val icon = when (item.spec.id) {
        AppPermissionId.LOCATION -> NavBeamIcons.LocationPin
        AppPermissionId.NEARBY_WIFI -> NavBeamIcons.Wifi
        AppPermissionId.BLUETOOTH -> NavBeamIcons.Bt
        AppPermissionId.NOTIFICATIONS -> NavBeamIcons.Bell
        AppPermissionId.CALLS -> NavBeamIcons.Phone
        AppPermissionId.MICROPHONE -> NavBeamIcons.Mic
        AppPermissionId.BATTERY_OPTIMIZATION -> NavBeamIcons.Zap
        AppPermissionId.NOTIFICATION_ACCESS -> NavBeamIcons.Bell
        AppPermissionId.INSTALL_UNKNOWN_APPS -> NavBeamIcons.Download
    }
    val canEnable = item.status != AppPermissionGrantStatus.GRANTED
    val (statusLabel, statusTone) = when (item.status) {
        AppPermissionGrantStatus.GRANTED -> "Allowed" to ChipTone.Success
        AppPermissionGrantStatus.APPROXIMATE -> "Approximate" to ChipTone.Warn
        AppPermissionGrantStatus.DENIED -> "Not allowed" to ChipTone.Warn
    }
    val (iconBg, iconFg) = when (item.status) {
        AppPermissionGrantStatus.GRANTED -> colors.successTint to colors.success
        AppPermissionGrantStatus.APPROXIMATE,
        AppPermissionGrantStatus.DENIED,
        -> colors.warnTint to colors.warn
    }

    val actionLabel = if (item.status == AppPermissionGrantStatus.APPROXIMATE) "Precise" else "Enable"

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(colors.surf2.copy(alpha = 0.65f))
            .border(1.dp, colors.line, RoundedCornerShape(14.dp))
            .then(
                if (canEnable) {
                    Modifier.clickable(onClickLabel = actionLabel, onClick = onEnable)
                } else {
                    Modifier
                },
            )
            .padding(horizontal = 12.dp, vertical = 12.dp),
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(36.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(iconBg),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = iconFg,
                modifier = Modifier.size(18.dp),
            )
        }

        Spacer(Modifier.width(12.dp))

        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = item.spec.title,
                color = colors.textHi,
                fontSize = 13.5.sp,
                fontWeight = FontWeight.SemiBold,
                fontFamily = GeistFamily,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = item.spec.description,
                color = colors.textMid,
                fontSize = 11.5.sp,
                lineHeight = 16.sp,
                fontFamily = GeistFamily,
                modifier = Modifier.padding(top = 2.dp),
            )
            Spacer(Modifier.height(6.dp))
            NavBeamChip(
                label = statusLabel,
                tone = statusTone,
                dot = true,
            )
        }

        if (canEnable) {
            Spacer(Modifier.width(10.dp))
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .clip(RoundedCornerShape(9.dp))
                    .background(colors.primaryTint)
                    .border(1.dp, colors.primary.copy(alpha = 0.35f), RoundedCornerShape(9.dp))
                    .padding(horizontal = 12.dp, vertical = 7.dp),
            ) {
                Text(
                    text = actionLabel,
                    color = colors.primary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    fontFamily = GeistFamily,
                )
            }
        }
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

@Preview(showBackground = true)
@Composable
private fun PermissionsDialogDarkPreview() {
    val specs = AppPermissionsCatalog.specsForSdk(sdkInt = 34, includeLocation = true)
    val previewItems = specs.mapIndexed { idx, spec ->
        val status = when {
            idx == 0 -> AppPermissionGrantStatus.APPROXIMATE
            idx % 2 == 1 -> AppPermissionGrantStatus.GRANTED
            else -> AppPermissionGrantStatus.DENIED
        }
        AppPermissionItem(spec = spec, status = status)
    }
    NavBeamTheme(mode = ThemeMode.Dark) {
        Box(
            modifier = Modifier
                .background(NavBeamTheme.colors.bg1)
                .padding(8.dp),
        ) {
            PermissionsDialogCard(
                title = "Permissions",
                subtitle = "4 of 9 permissions enabled",
                noteText = null,
                items = previewItems,
                hasMissingRuntime = true,
                primaryDismissLabel = "Done",
                onEnableItem = {},
                onEnableAllRuntime = {},
                onOpenAppSettings = {},
                onDismiss = {},
            )
        }
    }
}
