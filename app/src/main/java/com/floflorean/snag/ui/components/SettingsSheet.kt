package com.floflorean.snag.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.GifBox
import androidx.compose.material.icons.rounded.Logout
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import com.floflorean.snag.ui.theme.SnagTheme
import com.floflorean.snag.ui.theme.SnagType

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsSheet(
    autoDownloadOnShare: Boolean,
    saveToGallery: Boolean,
    convertGifsToGif: Boolean,
    hasInstagramSession: Boolean,
    historyCount: Int,
    onDismiss: () -> Unit,
    onToggleAutoDownload: (Boolean) -> Unit,
    onToggleSaveToGallery: (Boolean) -> Unit,
    onToggleConvertGifsToGif: (Boolean) -> Unit,
    onInstagramSignIn: () -> Unit,
    onInstagramSignOut: () -> Unit,
    onClearHistory: () -> Unit
) {
    val colors = SnagTheme.colors
    val haptics = rememberAppHaptics()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = if (colors.isDark) colors.surfaceCard else colors.bg,
        dragHandle = {
            Box(
                modifier = Modifier
                    .padding(top = 12.dp, bottom = 6.dp)
                    .width(36.dp)
                    .height(4.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(colors.dividerStrong)
            )
        }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp)
                .padding(bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Text(
                text = "Settings",
                color = colors.textPrimary,
                style = SnagType.TitleNav,
                modifier = Modifier.padding(horizontal = 4.dp)
            )

            // Downloads group (borderless Inset Grouped)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(if (colors.isDark) colors.surfaceHigh else colors.surfaceCard)
            ) {
                SettingsToggleRow(
                    icon = Icons.Rounded.Bolt,
                    title = "Auto-download on share",
                    subtitle = "Start immediately from the Share Sheet",
                    checked = autoDownloadOnShare,
                    onCheckedChange = {
                        haptics.toggle(it)
                        onToggleAutoDownload(it)
                    }
                )
                HorizontalDivider(
                    thickness = 0.5.dp,
                    color = colors.divider,
                    modifier = Modifier.padding(start = 52.dp)
                )
                SettingsToggleRow(
                    icon = Icons.Rounded.PhotoLibrary,
                    title = "Save to Gallery album",
                    subtitle = if (saveToGallery) "Pictures/Snag & Movies/Snag" else "Downloads/Snag",
                    checked = saveToGallery,
                    onCheckedChange = {
                        haptics.toggle(it)
                        onToggleSaveToGallery(it)
                    }
                )
                HorizontalDivider(
                    thickness = 0.5.dp,
                    color = colors.divider,
                    modifier = Modifier.padding(start = 52.dp)
                )
                SettingsToggleRow(
                    icon = Icons.Rounded.GifBox,
                    title = "Convert GIFs to .gif",
                    subtitle = if (convertGifsToGif) {
                        "Auto-convert X GIFs from MP4 to looping .gif"
                    } else {
                        "Keep original MP4"
                    },
                    checked = convertGifsToGif,
                    onCheckedChange = {
                        haptics.toggle(it)
                        onToggleConvertGifsToGif(it)
                    }
                )
            }

            // Account group
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(if (colors.isDark) colors.surfaceHigh else colors.surfaceCard)
            ) {
                SettingsActionRow(
                    icon = if (hasInstagramSession) Icons.Rounded.Logout else Icons.Rounded.Person,
                    title = if (hasInstagramSession) "Sign out of Instagram" else "Sign in to Instagram",
                    subtitle = if (hasInstagramSession) {
                        "Connected for Stories and restricted posts"
                    } else {
                        "Optional — only needed for Stories or blocked posts"
                    },
                    tint = colors.textPrimary,
                    onClick = {
                        haptics.tick()
                        onDismiss()
                        if (hasInstagramSession) onInstagramSignOut() else onInstagramSignIn()
                    }
                )
            }

            if (historyCount > 0) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(if (colors.isDark) colors.surfaceHigh else colors.surfaceCard)
                ) {
                    SettingsActionRow(
                        icon = Icons.Rounded.DeleteOutline,
                        title = "Clear history",
                        subtitle = "$historyCount saved entries",
                        tint = colors.coral,
                        showChevron = false,
                        onClick = {
                            haptics.tick()
                            onDismiss()
                            onClearHistory()
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun SettingsToggleRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    val colors = SnagTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = colors.textPrimary,
            modifier = Modifier.size(20.dp)
        )
        Spacer(Modifier.width(16.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                color = colors.textPrimary,
                style = SnagType.RowTitle
            )
            Text(
                text = subtitle,
                color = colors.textSecondary,
                style = SnagType.Caption
            )
        }
        Spacer(Modifier.width(12.dp))
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color.White,
                checkedTrackColor = colors.accentSolid,
                uncheckedThumbColor = colors.textSecondary,
                uncheckedTrackColor = if (colors.isDark) colors.surfaceCard else colors.surfaceHigh,
                uncheckedBorderColor = Color.Transparent
            )
        )
    }
}

@Composable
private fun SettingsActionRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    tint: Color,
    showChevron: Boolean = true,
    onClick: () -> Unit
) {
    val colors = SnagTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(20.dp)
        )
        Spacer(Modifier.width(16.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                color = tint,
                style = SnagType.RowTitle
            )
            Text(
                text = subtitle,
                color = colors.textSecondary,
                style = SnagType.Caption
            )
        }
        if (showChevron) {
            Spacer(Modifier.width(8.dp))
            Icon(
                imageVector = Icons.Rounded.ChevronRight,
                contentDescription = null,
                tint = colors.textTertiary,
                modifier = Modifier.size(18.dp)
            )
        }
    }
}
