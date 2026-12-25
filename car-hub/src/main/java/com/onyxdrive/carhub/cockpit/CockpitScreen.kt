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
import com.onyxdrive.carhub.browser.BookmarkItem
import com.onyxdrive.carhub.design.LocalCarGeometry
import com.onyxdrive.carhub.media.CarPlaybackState

/**
 * Coolwalk + CarPlay Bento home cockpit dashboard for 8" landscape displays (1280x720 & 800x480).
 * Left column: Unified Now Playing + Quick Shortcuts Grid.
 * Right column: Minimalist GPS Speedometer/Compass/Trip + Open-Meteo Real-Time Weather.
 */
@Composable
fun CockpitScreen(
    internalPlayback: CarPlaybackState,
    externalMedia: ExternalMediaState?,
    notificationAccessEnabled: Boolean,
    telemetry: TelemetryState,
    weatherState: WeatherUiState,
    bookmarks: List<BookmarkItem>,
    onPlayPause: () -> Unit,
    onNext: () -> Unit,
    onPrevious: () -> Unit,
    onShortcutSelected: (CockpitShortcut) -> Unit,
    onResetTrip: () -> Unit,
    onRefreshWeather: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val geometry = LocalCarGeometry.current
    val gap = geometry.sectionSpacing

    Row(
        modifier = modifier
            .fillMaxSize()
            .padding(gap),
        horizontalArrangement = Arrangement.spacedBy(gap),
    ) {
        // Primary Entertainment Column (58%)
        Column(
            modifier = Modifier
                .weight(0.58f)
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
                    .weight(0.49f),
            )

            QuickShortcutsGrid(
                bookmarks = bookmarks,
                onShortcutSelected = onShortcutSelected,
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(0.51f),
            )
        }

        // Driving Telemetry & Weather Column (42%)
        Column(
            modifier = Modifier
                .weight(0.42f)
                .fillMaxHeight(),
            verticalArrangement = Arrangement.spacedBy(gap),
        ) {
            SpeedometerCard(
                telemetry = telemetry,
                onResetTrip = onResetTrip,
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(0.58f),
            )

            WeatherCard(
                weatherState = weatherState,
                onRefresh = onRefreshWeather,
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(0.42f),
            )
        }
    }
}
