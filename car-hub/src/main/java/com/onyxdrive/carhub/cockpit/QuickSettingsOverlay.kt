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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BrightnessAuto
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.ScreenshotMonitor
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
import com.onyxdrive.carhub.design.CarDisplayPreset
import com.onyxdrive.carhub.design.CarTouchButton
import com.onyxdrive.carhub.design.LocalCarGeometry
import com.onyxdrive.carhub.design.LocalOnyxPalette
import com.onyxdrive.carhub.design.ThemeMode
import com.onyxdrive.carhub.design.onyxGlassCard

/**
 * Automotive Quick Settings panel tailored for 8" landscape head units.
 */
@Composable
fun QuickSettingsScreen(
    themeMode: ThemeMode,
    onThemeModeChange: (ThemeMode) -> Unit,
    isAudioOnlyMode: Boolean,
    onAudioOnlyModeChange: (Boolean) -> Unit,
    isStandalonePreview: Boolean,
    onSelectPreviewPreset: (CarDisplayPreset) -> Unit,
    notificationAccessEnabled: Boolean,
    onRefreshWeather: () -> Unit,
    onResetTrip: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalOnyxPalette.current
    val geometry = LocalCarGeometry.current

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(geometry.sectionSpacing),
        verticalArrangement = Arrangement.spacedBy(geometry.sectionSpacing),
    ) {
        Text(
            text = "Ajustes Rápidos do Cockpit",
            color = palette.textPrimary,
            fontSize = if (geometry.isCompact) 20.sp else 24.sp,
            fontWeight = FontWeight.ExtraBold,
        )

        // Row 1: Theme Day/Night + Background Audio Mode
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
                verticalArrangement = Arrangement.spacedBy(10.dp),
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
                        Icon(
                            imageVector = Icons.Rounded.Headphones,
                            contentDescription = null,
                            tint = palette.accent,
                        )
                        Text(
                            text = "Modo Áudio",
                            color = palette.textPrimary,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                    Switch(
                        checked = isAudioOnlyMode,
                        onCheckedChange = onAudioOnlyModeChange,
                    )
                }
                Text(
                    text = "Mantém áudio do YouTube/IPTV contínuo ao voltar para o Waze ou Google Maps.",
                    color = palette.textSecondary,
                    fontSize = 12.sp,
                )
            }
        }

        // Row 2: Display Geometry + System Integrations
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(geometry.sectionSpacing),
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .onyxGlassCard(palette = palette, cornerRadius = geometry.cardCornerRadius)
                    .padding(geometry.cardPadding),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.ScreenshotMonitor,
                        contentDescription = null,
                        tint = palette.accent,
                    )
                    Text(
                        text = "Tela 8\" (${geometry.widthPx}x${geometry.heightPx} · ${geometry.densityDpi} DPI)",
                        color = palette.textPrimary,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
                Text(
                    text = "Perfil ativo: ${geometry.preset.label} · Toque mín: ${geometry.minTouchTarget.value.toInt()}dp",
                    color = palette.textSecondary,
                    fontSize = 12.sp,
                )
                if (isStandalonePreview) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        CarTouchButton(
                            onClick = { onSelectPreviewPreset(CarDisplayPreset.HD_720P) },
                            contentDescription = "Simular 1280x720",
                            selected = geometry.preset == CarDisplayPreset.HD_720P,
                            modifier = Modifier.weight(1f),
                        ) {
                            Text(
                                text = "720p (8\" HD)",
                                color = palette.textPrimary,
                                fontWeight = FontWeight.Bold,
                                fontSize = 13.sp,
                            )
                        }
                        CarTouchButton(
                            onClick = { onSelectPreviewPreset(CarDisplayPreset.WVGA_480P) },
                            contentDescription = "Simular 800x480",
                            selected = geometry.preset == CarDisplayPreset.WVGA_480P,
                            modifier = Modifier.weight(1f),
                        ) {
                            Text(
                                text = "480p (WVGA)",
                                color = palette.textPrimary,
                                fontWeight = FontWeight.Bold,
                                fontSize = 13.sp,
                            )
                        }
                    }
                }
            }

            Column(
                modifier = Modifier
                    .weight(1f)
                    .onyxGlassCard(palette = palette, cornerRadius = geometry.cardCornerRadius)
                    .padding(geometry.cardPadding),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = "Ações e Diagnóstico",
                    color = palette.textPrimary,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = if (notificationAccessEnabled) {
                        "Mídia Externa (Spotify/YouTube): Conectado"
                    } else {
                        "Mídia Externa: Permissão de Notificações pendente"
                    },
                    color = if (notificationAccessEnabled) palette.good else palette.warning,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CarTouchButton(
                        onClick = onRefreshWeather,
                        contentDescription = "Atualizar Clima",
                        modifier = Modifier.weight(1f),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(Icons.Rounded.Refresh, null, tint = palette.accent, modifier = Modifier.size(18.dp))
                            Text("Clima", color = palette.textPrimary, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                        }
                    }
                    CarTouchButton(
                        onClick = onResetTrip,
                        contentDescription = "Zerar Viagem",
                        modifier = Modifier.weight(1f),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(Icons.Rounded.RestartAlt, null, tint = palette.warning, modifier = Modifier.size(18.dp))
                            Text("Zerar Trip", color = palette.textPrimary, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                        }
                    }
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
    val shape = RoundedCornerShape(16.dp)
    val bg = if (selected) palette.accent else palette.surfaceElevated
    val fg = if (selected) palette.onAccent else palette.textPrimary

    Box(
        modifier = modifier
            .defaultMinSize(minHeight = geometry.minTouchTarget)
            .clip(shape)
            .background(bg, shape)
            .border(1.dp, if (selected) palette.accent else palette.glassBorder, shape)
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
