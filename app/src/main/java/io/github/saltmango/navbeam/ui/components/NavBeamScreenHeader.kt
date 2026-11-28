package io.github.saltmango.navbeam.ui.components

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.saltmango.navbeam.R
import io.github.saltmango.navbeam.ui.theme.GeistMonoFamily
import io.github.saltmango.navbeam.ui.theme.NavBeamTheme

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NavBeamScreenHeader(
    modifier: Modifier = Modifier,
    title: String? = null,
    eyebrow: String? = null,
    wordmark: Boolean = false,
    onBack: (() -> Unit)? = null,
    trailing: (@Composable RowScope.() -> Unit)? = null,
) {
    val colors = NavBeamTheme.colors
    Column(modifier = modifier.fillMaxWidth()) {
        TopAppBar(
            windowInsets = TopAppBarDefaults.windowInsets,
            title = {
                if (wordmark) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Icon(
                            painter = painterResource(id = R.drawable.ic_navbeam_brand),
                            contentDescription = "NavBeam Logo",
                            tint = Color.Unspecified,
                            modifier = Modifier.size(24.dp),
                        )
                        Text(
                            text = "NavBeam",
                            color = colors.textHi,
                            fontFamily = GeistMonoFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 20.sp,
                            letterSpacing = 0.14.sp,
                            maxLines = 1,
                        )
                    }
                } else {
                    Column(verticalArrangement = Arrangement.Center) {
                        if (eyebrow != null) {
                            Text(
                                text = eyebrow.uppercase(),
                                color = colors.textLo,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold,
                                fontFamily = GeistMonoFamily,
                                letterSpacing = 0.8.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (title != null) {
                            Text(
                                text = title,
                                color = colors.textHi,
                                style = NavBeamTheme.typography.screenTitle,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            },
            navigationIcon = {
                if (onBack != null) {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                            contentDescription = "Back",
                            tint = colors.textHi,
                        )
                    }
                }
            },
            actions = {
                if (trailing != null) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(end = 4.dp),
                        content = trailing,
                    )
                }
            },
            colors = TopAppBarDefaults.topAppBarColors(
                containerColor = colors.surf1,
                titleContentColor = colors.textHi,
                navigationIconContentColor = colors.textHi,
                actionIconContentColor = colors.textMid,
            ),
        )
        HorizontalDivider(thickness = 1.dp, color = colors.line)
    }
}
