package com.onyxdrive.carhub.cockpit

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BrightnessAuto
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.DataSaverOn
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.onyxdrive.carhub.design.AdaptiveGeometry
import com.onyxdrive.carhub.design.LocalCarGeometry
import com.onyxdrive.carhub.design.LocalOnyxPalette
import com.onyxdrive.carhub.design.ThemeMode
import com.onyxdrive.carhub.design.onyxGlassCard

/**
 * Optional quick-controls sheet styled in Chevrolet Onix Plus LTZ OEM tokens.
 * Primary toggles live directly inside Cockpit's Travel Mode card.
 */
@Composable
fun QuickSettingsScreen(
    themeMode: ThemeMode,
    onThemeModeChange: (ThemeMode) -> Unit,
    isAudioOnlyMode: Boolean,
    onAudioOnlyModeChange: (Boolean) -> Unit,
    isDataSaverEnabled: Boolean,
    onDataSaverEnabledChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalOnyxPalette.current
    val geometry = LocalCarGeometry.current

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(geometry.outerPadding),
        verticalArrangement = Arrangement.spacedBy(geometry.sectionSpacing),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(geometry.sectionSpacing),
        ) {
            Column(
                modifier = Modifier
                    .weight(1.2f)
                    .onyxGlassCard(palette = palette, cornerRadius = geometry.cardCornerRadius)
                    .padding(geometry.cardPadding),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = "Aparência Dia / Noite",
                    color = palette.textPrimary,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ThemeOptionButton(
                        label = "Auto",
                        icon = Icons.Rounded.BrightnessAuto,
                        selected = themeMode == ThemeMode.AUTO,
                        onClick = { onThemeModeChange(ThemeMode.AUTO) },
                        modifier = Modifier.weight(1f),
                    )
                    ThemeOptionButton(
                        label = "Dia",
                        icon = Icons.Rounded.LightMode,
                        selected = themeMode == ThemeMode.DAY,
                        onClick = { onThemeModeChange(ThemeMode.DAY) },
                        modifier = Modifier.weight(1f),
                    )
                    ThemeOptionButton(
                        label = "Noite",
                        icon = Icons.Rounded.DarkMode,
                        selected = themeMode == ThemeMode.NIGHT,
                        onClick = { onThemeModeChange(ThemeMode.NIGHT) },
                        modifier = Modifier.weight(1f),
                    )
                }
            }

            Column(
                modifier = Modifier
                    .weight(1f)
                    .onyxGlassCard(palette = palette, cornerRadius = geometry.cardCornerRadius)
                    .padding(geometry.cardPadding),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(Icons.Rounded.Headphones, contentDescription = null, tint = palette.accent)
                        Text("Modo Áudio", color = palette.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                    }
                    Switch(checked = isAudioOnlyMode, onCheckedChange = onAudioOnlyModeChange)
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(Icons.Rounded.DataSaverOn, contentDescription = null, tint = palette.accent)
                        Text("Economia de Dados", color = palette.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                    }
                    Switch(checked = isDataSaverEnabled, onCheckedChange = onDataSaverEnabledChange)
                }
            }
        }
    }
}

@Composable
private fun ThemeOptionButton(
    label: String,
    icon: ImageVector,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalOnyxPalette.current
    val geometry = LocalCarGeometry.current
    val shape = RoundedCornerShape(AdaptiveGeometry.DefaultButtonCornerRadius)
    val bg = if (selected) palette.accent else palette.surfaceElevated
    val fg = if (selected) palette.onAccent else palette.textPrimary

    Box(
        modifier = modifier
            .defaultMinSize(minHeight = geometry.minTouchTarget)
            .clip(shape)
            .background(bg, shape)
            .border(1.dp, if (selected) palette.accent else palette.borderElevated, shape)
            .clickable(role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(imageVector = icon, contentDescription = null, tint = fg, modifier = Modifier.size(20.dp))
            Spacer(modifier = Modifier.height(2.dp))
            Text(text = label, color = fg, fontSize = 12.sp, fontWeight = FontWeight.Bold)
        }
    }
}
