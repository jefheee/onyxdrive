package com.onyxdrive.carhub.cockpit

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.onyxdrive.carhub.ExternalMediaState
import com.onyxdrive.carhub.design.LocalCarGeometry
import com.onyxdrive.carhub.design.ThemeMode
import com.onyxdrive.carhub.media.CarPlaybackState

/**
 * Chevrolet Onix Plus LTZ OEM Cockpit Home Dashboard.
 * Strictly zero-scroll, zero-clipping 2-column (60% / 40%) layout:
 * - Left 60%: Refined Now Playing (~45%) + Fixed 2x3 Direct Access Grid (~55%).
 * - Right 40%: Weather & Clock (~48%) + Quick Access & Travel Mode (~52%).
 */
@Composable
fun CockpitScreen(
    internalPlayback: CarPlaybackState,
    externalMedia: ExternalMediaState?,
    notificationAccessEnabled: Boolean,
    weatherState: WeatherUiState,
    lastMedia: LastMediaEntry?,
    isAudioOnly: Boolean,
    isDataSaverEnabled: Boolean,
    themeMode: ThemeMode,
    onPlayPause: () -> Unit,
    onNext: () -> Unit,
    onPrevious: () -> Unit,
    onDirectAccessSelected: (DirectAccessApp) -> Unit,
    onContinueLastMedia: () -> Unit,
    onToggleAudioOnly: () -> Unit,
    onToggleDataSaver: () -> Unit,
    onCycleThemeMode: () -> Unit,
    onRefreshWeather: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val geometry = LocalCarGeometry.current
    val outer = geometry.outerPadding
    val gap = geometry.sectionSpacing

    Row(
        modifier = modifier
            .fillMaxSize()
            .padding(outer),
        horizontalArrangement = Arrangement.spacedBy(gap),
    ) {
        // Left Column (60%): Now Playing (45%) + 2x3 Direct Access Grid (55%)
        Column(
            modifier = Modifier
                .weight(0.60f)
                .fillMaxHeight(),
            verticalArrangement = Arrangement.spacedBy(gap),
        ) {
            NowPlayingCard(
                internalPlayback = internalPlayback,
                externalMedia = externalMedia,
                notificationAccessEnabled = notificationAccessEnabled,
                onPlayPause = onPlayPause,
                onNext = onNext,
                onPrevious = onPrevious,
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(0.45f),
            )

            DirectAccessGrid(
                onAppSelected = onDirectAccessSelected,
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(0.55f),
            )
        }

        // Right Column (40%): Weather & Clock (48%) + Quick Access & Travel Mode (52%)
        Column(
            modifier = Modifier
                .weight(0.40f)
                .fillMaxHeight(),
            verticalArrangement = Arrangement.spacedBy(gap),
        ) {
            WeatherClockCard(
                weatherState = weatherState,
                onRefresh = onRefreshWeather,
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(0.48f),
            )

            QuickAccessTravelCard(
                lastMedia = lastMedia,
                isAudioOnly = isAudioOnly,
                isDataSaverEnabled = isDataSaverEnabled,
                themeMode = themeMode,
                onContinueLastMedia = onContinueLastMedia,
                onToggleAudioOnly = onToggleAudioOnly,
                onToggleDataSaver = onToggleDataSaver,
                onCycleThemeMode = onCycleThemeMode,
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(0.52f),
            )
        }
    }
}
