package io.github.saltmango.navbeam.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.saltmango.navbeam.ui.NavBeamIcons
import io.github.saltmango.navbeam.ui.theme.GeistFamily
import io.github.saltmango.navbeam.ui.theme.GeistMonoFamily
import io.github.saltmango.navbeam.ui.theme.NavBeamTheme

@Composable
fun NavBeamSegmentedControl(
    options: List<String>,
    selected: String,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = NavBeamTheme.colors
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(colors.bg1)
            .border(1.dp, colors.line, RoundedCornerShape(12.dp))
            .padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        options.forEach { opt ->
            val active = opt == selected
            val itemShape = RoundedCornerShape(9.dp)
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .weight(1f)
                    .height(36.dp)
                    .then(
                        if (active) {
                            Modifier
                                .border(1.dp, colors.line, itemShape)
                        } else {
                            Modifier
                        },
                    )
                    .clip(itemShape)
                    .background(if (active) colors.surf1 else Color.Transparent)
                    .clickable { onSelect(opt) },
            ) {
                Text(
                    text = opt,
                    color = if (active) colors.primary else colors.textLo,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    fontFamily = GeistFamily,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
fun NavBeamSearchBar(
    query: String,
    onQueryChange: (String) -> Unit,
    onClear: () -> Unit,
    placeholder: String = "Search…",
    modifier: Modifier = Modifier,
    onSearch: () -> Unit = {},
) {
    val colors = NavBeamTheme.colors
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(54.dp)
            .clip(NavBeamTheme.shapes.button)
            .background(colors.surf1)
            .border(1.dp, colors.line2, NavBeamTheme.shapes.button)
            .padding(horizontal = 14.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Icon(NavBeamIcons.Search, contentDescription = null, tint = colors.textMid, modifier = Modifier.size(19.dp))
            Spacer(Modifier.width(10.dp))

            Box(modifier = Modifier.weight(1f)) {
                if (query.isEmpty()) {
                    Text(
                        text = placeholder,
                        color = colors.textLo,
                        style = NavBeamTheme.typography.body,
                    )
                }
                BasicTextField(
                    value = query,
                    onValueChange = onQueryChange,
                    textStyle = NavBeamTheme.typography.body.copy(color = colors.textHi),
                    cursorBrush = SolidColor(colors.primary),
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { onSearch() }),
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            if (query.isNotEmpty()) {
                Spacer(Modifier.width(8.dp))
                Icon(
                    imageVector = NavBeamIcons.X,
                    contentDescription = "Clear",
                    tint = colors.textLo,
                    modifier = Modifier
                        .size(17.dp)
                        .clickable(onClick = onClear),
                )
            }
        }
    }
}

enum class IconTone { Neutral, Primary, Success, Warn, Alert }

@Composable
fun NavBeamRow(
    title: String,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    iconTone: IconTone = IconTone.Neutral,
    sub: String? = null,
    right: String? = null,
    rightSub: String? = null,
    accentRight: Boolean = false,
    trailingIcon: Boolean = false,
    trailingContent: (@Composable () -> Unit)? = null,
    onClick: (() -> Unit)? = null,
) {
    val colors = NavBeamTheme.colors
    val (iconBg, iconFg) = when (iconTone) {
        IconTone.Primary -> colors.primaryTint to colors.primary
        IconTone.Success -> colors.successTint to colors.success
        IconTone.Alert   -> colors.alertTint to colors.alert
        IconTone.Warn    -> colors.warnTint to colors.warn
        IconTone.Neutral -> colors.surf2 to colors.textMid
    }

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(vertical = 13.dp, horizontal = 6.dp),
    ) {
        if (icon != null) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(40.dp)
                    .clip(NavBeamTheme.shapes.iconBadge)
                    .background(iconBg)
                    .border(1.dp, colors.line, NavBeamTheme.shapes.iconBadge),
            ) {
                Icon(icon, contentDescription = null, tint = iconFg, modifier = Modifier.size(19.dp))
            }
            Spacer(Modifier.width(14.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(
                text = title,
                color = colors.textHi,
                style = NavBeamTheme.typography.cardTitle,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (sub != null) {
                Text(
                    text = sub,
                    color = colors.textLo,
                    fontSize = 12.5.sp,
                    fontFamily = GeistFamily,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }
        if (right != null || rightSub != null) {
            Column(horizontalAlignment = Alignment.End) {
                if (right != null) {
                    Text(
                        text = right,
                        color = if (accentRight) colors.primary else colors.textHi,
                        fontSize = 14.5.sp,
                        fontWeight = FontWeight.Medium,
                        fontFamily = GeistMonoFamily,
                    )
                }
                if (rightSub != null) {
                    Text(rightSub, color = colors.textLo, fontSize = 11.5.sp, fontFamily = GeistFamily)
                }
            }
        }
        if (trailingContent != null) {
            Spacer(Modifier.width(8.dp))
            trailingContent()
        } else if (trailingIcon || (onClick != null && right == null)) {
            Spacer(Modifier.width(8.dp))
            Icon(
                Icons.Outlined.ChevronRight,
                contentDescription = null,
                tint = colors.textLo,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}
