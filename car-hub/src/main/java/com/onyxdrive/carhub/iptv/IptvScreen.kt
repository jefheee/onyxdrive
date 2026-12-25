package com.onyxdrive.carhub.iptv

import android.content.res.Configuration
import android.view.KeyEvent
import android.view.ViewGroup
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.rounded.CloseFullscreen
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.LiveTv
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.onyxdrive.carhub.media.CarPlaybackController
import com.onyxdrive.carhub.media.PlaybackSource
import kotlinx.coroutines.launch

@OptIn(UnstableApi::class)
@Composable
fun IptvScreen(
    repository: IptvRepository,
    playbackController: CarPlaybackController,
    modifier: Modifier = Modifier
) {
    val configuration = LocalConfiguration.current
    val isNightMode = (configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
    val scope = rememberCoroutineScope()

    val channels by repository.channelsFlow.collectAsState(initial = IptvRepository.DEFAULT_FREE_CHANNELS)
    val playbackState by playbackController.stateFlow.collectAsState()

    var selectedGroup by remember { mutableStateOf("Todos") }
    var isFullscreen by remember { mutableStateOf(false) }
    var showImportDialog by remember { mutableStateOf(false) }
    var importInput by remember { mutableStateOf("") }
    var importFeedback by remember { mutableStateOf<String?>(null) }

    val groups = remember(channels) {
        listOf("Todos") + channels.map { it.group }.distinct()
    }

    val filteredChannels = remember(channels, selectedGroup) {
        if (selectedGroup == "Todos") channels else channels.filter { it.group == selectedGroup }
    }

    val isIptvSource = playbackState.source == PlaybackSource.IPTV
    val iptvAudioOnly = isIptvSource && playbackState.isAudioOnly

    // Auto-start first playable channel when entering IPTV with no active IPTV playback
    LaunchedEffect(channels) {
        val playable = channels.filterNot { it.preferWebPlayer }
        if (playable.isNotEmpty() && !isIptvSource) {
            playbackController.setChannelList(playable, startIndex = 0)
        }
    }

    val surfaceBg = if (isNightMode) Color(0xFF0E1117) else MaterialTheme.colorScheme.background
    val panelBg = if (isNightMode) Color(0xFF171B24) else MaterialTheme.colorScheme.surfaceContainerHigh
    val cardBg = if (isNightMode) Color(0xFF1E2433) else MaterialTheme.colorScheme.surfaceContainer
    val primaryText = if (isNightMode) Color(0xFFF3F6FA) else MaterialTheme.colorScheme.onSurface
    val secondaryText = if (isNightMode) Color(0xFFA0AEC0) else MaterialTheme.colorScheme.onSurfaceVariant

    Row(
        modifier = modifier
            .fillMaxSize()
            .background(surfaceBg)
            .onPreviewKeyEvent { keyEvent ->
                if (keyEvent.type == KeyEventType.KeyDown) {
                    when (keyEvent.nativeKeyEvent.keyCode) {
                        KeyEvent.KEYCODE_MEDIA_NEXT,
                        KeyEvent.KEYCODE_CHANNEL_UP -> {
                            playbackController.nextChannel()
                            true
                        }

                        KeyEvent.KEYCODE_MEDIA_PREVIOUS,
                        KeyEvent.KEYCODE_CHANNEL_DOWN -> {
                            playbackController.previousChannel()
                            true
                        }

                        KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> {
                            playbackController.togglePlayPause()
                            true
                        }

                        else -> false
                    }
                } else {
                    false
                }
            }
            .padding(if (isFullscreen) 0.dp else 12.dp),
        horizontalArrangement = Arrangement.spacedBy(if (isFullscreen) 0.dp else 12.dp)
    ) {
        // Left Video Canvas (ExoPlayer HLS/DASH PlayerView)
        Box(
            modifier = Modifier
                .weight(if (isFullscreen) 1f else 0.66f)
                .fillMaxHeight()
                .clip(RoundedCornerShape(if (isFullscreen) 0.dp else 24.dp))
                .background(Color.Black)
        ) {
            val player = remember(playbackController) { playbackController.getPlayer() }

            if (!iptvAudioOnly) {
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { ctx ->
                        PlayerView(ctx).apply {
                            layoutParams = ViewGroup.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.MATCH_PARENT
                            )
                            useController = false
                            resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                            keepScreenOn = true
                            this.player = player
                        }
                    },
                    update = { playerView ->
                        if (playerView.player !== player) {
                            playerView.player = player
                        }
                    }
                )
            } else {
                // Clean Audio-Only Mode Canvas
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color(0xFF101521))
                        .padding(24.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Box(
                        modifier = Modifier
                            .size(84.dp)
                            .clip(CircleShape)
                            .background(Color(0xFF25324D)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Headphones,
                            contentDescription = null,
                            tint = Color(0xFF6EA8FE),
                            modifier = Modifier.size(44.dp)
                        )
                    }
                    Spacer(Modifier.height(16.dp))
                    Text(
                        text = "Modo Áudio Ativo",
                        color = Color.White,
                        fontSize = 22.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = if (isIptvSource) playbackState.title.ifBlank { "Transmissão IPTV" } else "Selecione um canal",
                        color = Color(0xFFA8B5CC),
                        fontSize = 15.sp
                    )
                }
            }

            // Top-Left AO VIVO badge & Channel Title Overlay
            Row(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(14.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(Color.Black.copy(alpha = 0.65f))
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color(0xFFE53935))
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(Color.White)
                    )
                    Text(
                        text = "AO VIVO",
                        color = Color.White,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.ExtraBold
                    )
                }

                Column {
                    Text(
                        text = if (isIptvSource) playbackState.title.ifBlank { "Selecione um canal" } else "Selecione um canal",
                        color = Color.White,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (isIptvSource && playbackState.subtitle.isNotBlank()) {
                        Text(
                            text = playbackState.subtitle,
                            color = Color(0xFFCBD5E1),
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            // Buffering Spinner
            if (playbackState.isBuffering) {
                Box(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .clip(RoundedCornerShape(20.dp))
                        .background(Color.Black.copy(alpha = 0.72f))
                        .padding(horizontal = 20.dp, vertical = 14.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(26.dp),
                            color = Color(0xFF6EA8FE),
                            strokeWidth = 3.dp
                        )
                        Text(
                            text = playbackState.errorMessage ?: "Conectando stream...",
                            color = Color.White,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
            } else if (!playbackState.errorMessage.isNullOrBlank()) {
                // Reconnect / Error Overlay with 1-Tap Retry
                Column(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .clip(RoundedCornerShape(22.dp))
                        .background(Color.Black.copy(alpha = 0.82f))
                        .padding(20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = playbackState.errorMessage.orEmpty(),
                        color = Color(0xFFFFB4AB),
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Spacer(Modifier.height(12.dp))
                    Button(
                        onClick = { playbackController.retryCurrentStream() },
                        modifier = Modifier.height(52.dp),
                        shape = RoundedCornerShape(18.dp)
                    ) {
                        Icon(Icons.Rounded.Refresh, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text("Reconectar Agora", fontWeight = FontWeight.Bold)
                    }
                }
            }

            // Bottom Car Transport Bar (56dp minimum touch targets)
            Row(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .background(Color.Black.copy(alpha = 0.65f))
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    FilledTonalIconButton(
                        onClick = { playbackController.previousChannel() },
                        modifier = Modifier.size(56.dp),
                        shape = RoundedCornerShape(18.dp),
                        colors = IconButtonDefaults.filledTonalIconButtonColors(
                            containerColor = Color(0xFF232B3A),
                            contentColor = Color.White
                        )
                    ) {
                        Icon(Icons.Rounded.SkipPrevious, contentDescription = "Canal anterior")
                    }

                    FilledTonalIconButton(
                        onClick = { playbackController.togglePlayPause() },
                        modifier = Modifier.size(56.dp),
                        shape = RoundedCornerShape(18.dp),
                        colors = IconButtonDefaults.filledTonalIconButtonColors(
                            containerColor = Color(0xFF4F8CFF),
                            contentColor = Color.White
                        )
                    ) {
                        Icon(
                            imageVector = if (playbackState.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                            contentDescription = if (playbackState.isPlaying) "Pausar" else "Reproduzir",
                            modifier = Modifier.size(28.dp)
                        )
                    }

                    FilledTonalIconButton(
                        onClick = { playbackController.nextChannel() },
                        modifier = Modifier.size(56.dp),
                        shape = RoundedCornerShape(18.dp),
                        colors = IconButtonDefaults.filledTonalIconButtonColors(
                            containerColor = Color(0xFF232B3A),
                            contentColor = Color.White
                        )
                    ) {
                        Icon(Icons.Rounded.SkipNext, contentDescription = "Próximo canal")
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    FilledTonalButton(
                        onClick = { playbackController.setAudioOnlyMode(!playbackState.isAudioOnly) },
                        modifier = Modifier.height(56.dp),
                        shape = RoundedCornerShape(18.dp),
                        colors = ButtonDefaults.filledTonalButtonColors(
                            containerColor = if (playbackState.isAudioOnly) Color(0xFF1B5E20) else Color(0xFF232B3A),
                            contentColor = Color.White
                        )
                    ) {
                        Icon(Icons.Rounded.Headphones, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = if (playbackState.isAudioOnly) "Áudio ON" else "Só Áudio",
                            fontWeight = FontWeight.Bold
                        )
                    }

                    FilledTonalIconButton(
                        onClick = { isFullscreen = !isFullscreen },
                        modifier = Modifier.size(56.dp),
                        shape = RoundedCornerShape(18.dp),
                        colors = IconButtonDefaults.filledTonalIconButtonColors(
                            containerColor = Color(0xFF232B3A),
                            contentColor = Color.White
                        )
                    ) {
                        Icon(
                            imageVector = if (isFullscreen) Icons.Rounded.CloseFullscreen else Icons.Rounded.Fullscreen,
                            contentDescription = if (isFullscreen) "Sair tela cheia" else "Tela cheia"
                        )
                    }
                }
            }
        }

        // Right Ultra-Fast 1-Tap Zapping Channel List (hidden in fullscreen)
        if (!isFullscreen) {
            Column(
                modifier = Modifier
                    .weight(0.34f)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(24.dp))
                    .background(panelBg)
                    .padding(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.LiveTv,
                            contentDescription = null,
                            tint = Color(0xFF6EA8FE)
                        )
                        Text(
                            text = "Canais (${filteredChannels.size})",
                            color = primaryText,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }

                    FilledTonalIconButton(
                        onClick = {
                            importFeedback = null
                            showImportDialog = true
                        },
                        modifier = Modifier.size(48.dp),
                        shape = RoundedCornerShape(16.dp)
                    ) {
                        Icon(Icons.AutoMirrored.Rounded.PlaylistAdd, contentDescription = "Importar M3U")
                    }
                }

                // Group Filter Chips
                if (groups.size > 1) {
                    Spacer(Modifier.height(8.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        groups.forEach { group ->
                            FilterChip(
                                selected = selectedGroup == group,
                                onClick = { selectedGroup = group },
                                label = { Text(group, maxLines = 1) }
                            )
                        }
                    }
                }

                Spacer(Modifier.height(10.dp))

                LazyColumn(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    contentPadding = PaddingValues(bottom = 8.dp)
                ) {
                    itemsIndexed(filteredChannels, key = { _, ch -> ch.id }) { _, channel ->
                        val isCurrent = isIptvSource && playbackState.currentUrl == channel.url
                        val fullIndex = channels.indexOfFirst { it.id == channel.id }.coerceAtLeast(0)

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(64.dp)
                                .clip(RoundedCornerShape(18.dp))
                                .background(if (isCurrent) Color(0xFF283755) else cardBg)
                                .border(
                                    width = if (isCurrent) 1.5.dp else 0.dp,
                                    color = if (isCurrent) Color(0xFF6EA8FE) else Color.Transparent,
                                    shape = RoundedCornerShape(18.dp)
                                )
                                .clickable {
                                    playbackController.setChannelList(channels, startIndex = fullIndex)
                                }
                                .padding(horizontal = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(40.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(if (isCurrent) Color(0xFF4F8CFF) else Color(0xFF2A3242)),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = channel.channelNumber.ifBlank { "${fullIndex + 1}" },
                                    color = Color.White,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 12.sp
                                )
                            }

                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = channel.name,
                                    color = primaryText,
                                    fontSize = 15.sp,
                                    fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = channel.group,
                                    color = secondaryText,
                                    fontSize = 12.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }

                            if (isCurrent) {
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = Color(0xFFE53935)
                                ) {
                                    Text(
                                        text = "NO AR",
                                        color = Color.White,
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.ExtraBold,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showImportDialog) {
        AlertDialog(
            onDismissRequest = { showImportDialog = false },
            title = { Text("Importar Playlist M3U") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "Cole uma URL .m3u/.m3u8 ou o conteúdo da playlist:",
                        fontSize = 13.sp
                    )
                    OutlinedTextField(
                        value = importInput,
                        onValueChange = { importInput = it },
                        modifier = Modifier.fillMaxWidth(),
                        placeholder = { Text("https://... ou #EXTM3U...") },
                        maxLines = 4
                    )
                    if (!importFeedback.isNullOrBlank()) {
                        Text(
                            text = importFeedback.orEmpty(),
                            color = MaterialTheme.colorScheme.primary,
                            fontSize = 12.sp
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val trimmed = importInput.trim()
                        scope.launch {
                            if (trimmed.startsWith("http://", true) || trimmed.startsWith("https://", true)) {
                                val res = repository.importFromUrl(trimmed)
                                res.onSuccess { count ->
                                    importFeedback = "$count canais importados!"
                                    showImportDialog = false
                                }.onFailure { err ->
                                    importFeedback = err.message ?: "Erro ao importar URL"
                                }
                            } else {
                                val count = repository.importFromM3uText(trimmed)
                                if (count > 0) {
                                    importFeedback = "$count canais importados!"
                                    showImportDialog = false
                                } else {
                                    importFeedback = "Nenhum canal válido detectado."
                                }
                            }
                        }
                    }
                ) {
                    Text("Importar")
                }
            },
            dismissButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(
                        onClick = {
                            scope.launch {
                                repository.loadDefaultFreeChannels()
                                showImportDialog = false
                            }
                        }
                    ) {
                        Text("Canais Abertos")
                    }
                    TextButton(onClick = { showImportDialog = false }) {
                        Text("Fechar")
                    }
                }
            }
        )
    }
}
