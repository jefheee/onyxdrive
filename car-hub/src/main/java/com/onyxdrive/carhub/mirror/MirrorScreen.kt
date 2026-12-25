package com.onyxdrive.carhub.mirror

import android.annotation.SuppressLint
import android.view.Gravity
import android.view.MotionEvent
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ExitToApp
import androidx.compose.material.icons.automirrored.rounded.ScreenShare
import androidx.compose.material.icons.rounded.AccessibilityNew
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.BrightnessLow
import androidx.compose.material.icons.rounded.CastConnected
import androidx.compose.material.icons.rounded.ChevronLeft
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CropFree
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.FitScreen
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.ScreenRotation
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.onyxdrive.carhub.design.CarTouchButton
import com.onyxdrive.carhub.design.LocalCarGeometry
import com.onyxdrive.carhub.design.LocalOnyxPalette
import com.onyxdrive.carhub.design.OnyxPalette
import com.onyxdrive.carhub.design.onyxGlassCard
import com.onyxdrive.proxy.AaStarterAccessibilityService
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * Curated DRM (`FLAG_SECURE`) streaming shortcuts launched with 1 tap into CarHub Browser
 * (which renders HTML5 Widevine video without MediaProjection black-screen protection).
 */
private data class DrmStreamingShortcut(
    val name: String,
    val badge: String,
    val url: String,
    val accentHex: Long,
)

private val DRM_STREAMING_SHORTCUTS = listOf(
    DrmStreamingShortcut("Netflix", "NF", "https://www.netflix.com", 0xFFE50914L),
    DrmStreamingShortcut("Prime Video", "PV", "https://www.primevideo.com", 0xFF00A8E1L),
    DrmStreamingShortcut("Disney+", "D+", "https://www.disneyplus.com", 0xFF1A6DFFL),
    DrmStreamingShortcut("Globoplay", "GP", "https://globoplay.globo.com", 0xFFFF3B2FL),
)

private const val LONG_PRESS_THRESHOLD_MS = 500L
private const val MIN_SWIPE_DURATION_MS = 80L
private const val MAX_SWIPE_DURATION_MS = 600L

/**
 * Hardware-accelerated Zero-Copy 60 FPS Screen Mirror view with:
 * - Direct `SurfaceView` -> `VirtualDisplay` rendering (no CPU bitmap copies)
 * - Bidirectional touch forwarding via [TouchCoordinateMapper] + [AaStarterAccessibilityService]
 * - Retractable floating sidebar with `56dp` targets (Voltar, Home, Recentes, Girar Tela,
 *   Escurecer Celular, Ajustar/Preencher, Sair p/ OnyxDrive)
 * - Smart DRM (`FLAG_SECURE`) dismissible banner & 1-tap CarHub Browser quick menu
 */
@Composable
fun MirrorScreen(
    engine: ScreenMirrorEngine,
    onRequestScreenCapture: () -> Unit,
    onOpenInCarBrowser: (String) -> Unit,
    onExitToOnyxDrive: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalOnyxPalette.current
    val geometry = LocalCarGeometry.current
    val uiState by engine.uiState.collectAsStateWithLifecycle()

    var sidebarExpanded by remember { mutableStateOf(true) }
    var drmBannerDismissed by remember { mutableStateOf(false) }
    var showDrmQuickMenu by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        engine.refreshCapabilities()
    }

    if (!uiState.isMirroring) {
        MirrorSetupScreen(
            uiState = uiState,
            palette = palette,
            onStartMirror = onRequestScreenCapture,
            onOpenAccessibility = { engine.openAccessibilitySettings() },
            onOpenWriteSettings = { engine.openWriteSettingsPermission() },
            onOpenInCarBrowser = onOpenInCarBrowser,
            onDismissStatus = { engine.dismissStatusMessage() },
            modifier = modifier,
        )
        return
    }

    var containerWidthPx by remember { mutableIntStateOf(geometry.widthPx) }
    var containerHeightPx by remember { mutableIntStateOf(geometry.heightPx) }

    val viewport = remember(
        containerWidthPx,
        containerHeightPx,
        uiState.sourceWidth,
        uiState.sourceHeight,
        uiState.scaleMode,
    ) {
        MirrorViewport(
            containerWidth = containerWidthPx.toFloat(),
            containerHeight = containerHeightPx.toFloat(),
            sourceWidth = uiState.sourceWidth.toFloat(),
            sourceHeight = uiState.sourceHeight.toFloat(),
            scaleMode = uiState.scaleMode,
        )
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black)
            .clipToBounds()
            .onSizeChanged { size ->
                if (size.width > 0 && size.height > 0) {
                    containerWidthPx = size.width
                    containerHeightPx = size.height
                }
            },
    ) {
        // 1. Hardware SurfaceView + Bidirectional Touch Forwarding
        MirrorHardwareSurface(
            viewport = viewport,
            engine = engine,
            modifier = Modifier.fillMaxSize(),
        )

        // 2. Smart DRM (FLAG_SECURE) Dismissible Banner + Accessibility status hint
        Column(
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(top = 10.dp, start = 12.dp, end = if (sidebarExpanded) 108.dp else 74.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            AnimatedVisibility(
                visible = !drmBannerDismissed,
                enter = fadeIn(),
                exit = fadeOut(),
            ) {
                DrmInfoBanner(
                    palette = palette,
                    onOpenDrmMenu = { showDrmQuickMenu = true },
                    onDismiss = { drmBannerDismissed = true },
                )
            }

            if (!uiState.isTouchInjectionReady) {
                TouchInjectionHintChip(
                    palette = palette,
                    onActivate = { engine.openAccessibilitySettings() },
                )
            }

            val bannerMsg = uiState.statusBannerMessage
            if (!bannerMsg.isNullOrBlank()) {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(16.dp))
                        .background(palette.surface.copy(alpha = 0.92f))
                        .border(1.dp, palette.warning.copy(alpha = 0.7f), RoundedCornerShape(16.dp))
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = bannerMsg,
                        color = palette.textPrimary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "Fechar aviso",
                        tint = palette.textSecondary,
                        modifier = Modifier
                            .size(20.dp)
                            .clickable { engine.dismissStatusMessage() },
                    )
                }
            }
        }

        // 3. Retractable Floating Sidebar (56dp ergonomic targets)
        Row(
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .fillMaxHeight()
                .padding(vertical = 8.dp, horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            // Always-accessible retract/expand pill handle (56dp target)
            Box(
                modifier = Modifier
                    .defaultMinSize(minWidth = 36.dp, minHeight = 56.dp)
                    .clip(RoundedCornerShape(topStart = 18.dp, bottomStart = 18.dp, topEnd = 10.dp, bottomEnd = 10.dp))
                    .background(palette.surface.copy(alpha = 0.86f))
                    .border(
                        width = 1.dp,
                        color = palette.glassBorder,
                        shape = RoundedCornerShape(topStart = 18.dp, bottomStart = 18.dp, topEnd = 10.dp, bottomEnd = 10.dp),
                    )
                    .clickable(
                        role = Role.Button,
                        onClick = { sidebarExpanded = !sidebarExpanded },
                    )
                    .semantics {
                        contentDescription = if (sidebarExpanded) {
                            "Recolher barra lateral"
                        } else {
                            "Expandir barra lateral"
                        }
                    }
                    .padding(horizontal = 6.dp),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = if (sidebarExpanded) Icons.Rounded.ChevronRight else Icons.Rounded.ChevronLeft,
                    contentDescription = null,
                    tint = palette.textPrimary,
                    modifier = Modifier.size(24.dp),
                )
            }

            AnimatedVisibility(
                visible = sidebarExpanded,
                enter = slideInHorizontally(initialOffsetX = { it }) + fadeIn(),
                exit = slideOutHorizontally(targetOffsetX = { it }) + fadeOut(),
            ) {
                MirrorFloatingSidebar(
                    uiState = uiState,
                    palette = palette,
                    onBack = { AaStarterAccessibilityService.performGlobalBack() },
                    onHome = { AaStarterAccessibilityService.performGlobalHome() },
                    onRecents = { AaStarterAccessibilityService.performGlobalRecents() },
                    onRotate = { engine.toggleRotation() },
                    onToggleDimmer = { engine.toggleDimmer() },
                    onToggleScaleMode = { engine.toggleScaleMode() },
                    onOpenDrmMenu = { showDrmQuickMenu = !showDrmQuickMenu },
                    onExitToOnyxDrive = {
                        engine.stopMirroring()
                        onExitToOnyxDrive()
                    },
                )
            }
        }

        // 4. Smart DRM Quick Menu Overlay (1-tap CarHub Browser launch)
        AnimatedVisibility(
            visible = showDrmQuickMenu,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.fillMaxSize(),
        ) {
            DrmQuickMenuOverlay(
                palette = palette,
                onSelectStreaming = { shortcut ->
                    showDrmQuickMenu = false
                    engine.stopMirroring()
                    onOpenInCarBrowser(shortcut.url)
                },
                onDismiss = { showDrmQuickMenu = false },
            )
        }
    }
}

@SuppressLint("ClickableViewAccessibility")
@Composable
private fun MirrorHardwareSurface(
    viewport: MirrorViewport,
    engine: ScreenMirrorEngine,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val densityDpi = context.resources.displayMetrics.densityDpi
    val touchSlopPx = remember(context) { ViewConfiguration.get(context).scaledTouchSlop.toFloat() }

    val viewportHolder = remember { mutableStateOf(viewport) }
    viewportHolder.value = viewport

    val boundSurfaceRef = remember { mutableStateOf<android.view.Surface?>(null) }

    DisposableEffect(engine) {
        onDispose {
            boundSurfaceRef.value?.let { engine.detachSurface(it) }
            boundSurfaceRef.value = null
        }
    }

    AndroidView(
        modifier = modifier,
        factory = { ctx ->
            val container = FrameLayout(ctx).apply {
                clipChildren = true
                clipToPadding = true
                setBackgroundColor(android.graphics.Color.BLACK)
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                )
            }

            val surfaceView = SurfaceView(ctx).apply {
                layoutParams = FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    Gravity.CENTER,
                )
                holder.addCallback(object : SurfaceHolder.Callback {
                    override fun surfaceCreated(holder: SurfaceHolder) {
                        val surface = holder.surface
                        boundSurfaceRef.value = surface
                        val vp = viewportHolder.value
                        engine.attachSurface(
                            surface = surface,
                            containerWidth = vp.containerWidth.roundToInt(),
                            containerHeight = vp.containerHeight.roundToInt(),
                            densityDpi = densityDpi,
                        )
                    }

                    override fun surfaceChanged(
                        holder: SurfaceHolder,
                        format: Int,
                        width: Int,
                        height: Int,
                    ) {
                        val surface = holder.surface
                        boundSurfaceRef.value = surface
                        val vp = viewportHolder.value
                        engine.attachSurface(
                            surface = surface,
                            containerWidth = vp.containerWidth.roundToInt().coerceAtLeast(width),
                            containerHeight = vp.containerHeight.roundToInt().coerceAtLeast(height),
                            densityDpi = densityDpi,
                        )
                    }

                    override fun surfaceDestroyed(holder: SurfaceHolder) {
                        val surface = holder.surface
                        engine.detachSurface(surface)
                        if (boundSurfaceRef.value === surface) {
                            boundSurfaceRef.value = null
                        }
                    }
                })
            }

            container.addView(surfaceView)

            // Bidirectional touch forwarding: ACTION_DOWN / ACTION_MOVE / ACTION_UP -> TouchCoordinateMapper
            var downX = 0f
            var downY = 0f
            var downTimeMs = 0L
            var maxMoveDist = 0f
            var tracking = false

            container.setOnTouchListener { _, event ->
                val vp = viewportHolder.value
                if (!vp.isValid) return@setOnTouchListener false

                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        downX = event.x
                        downY = event.y
                        downTimeMs = event.eventTime
                        maxMoveDist = 0f
                        tracking = true
                        true
                    }

                    MotionEvent.ACTION_MOVE -> {
                        if (tracking) {
                            val dist = hypot(event.x - downX, event.y - downY)
                            if (dist > maxMoveDist) {
                                maxMoveDist = dist
                            }
                        }
                        true
                    }

                    MotionEvent.ACTION_UP -> {
                        if (!tracking) return@setOnTouchListener false
                        tracking = false
                        val upX = event.x
                        val upY = event.y
                        val durationMs = (event.eventTime - downTimeMs).coerceAtLeast(1L)
                        val totalDist = maxOf(maxMoveDist, hypot(upX - downX, upY - downY))

                        if (AaStarterAccessibilityService.isGestureInjectionReady()) {
                            if (totalDist < touchSlopPx) {
                                val mapped = TouchCoordinateMapper.mapPoint(downX, downY, vp)
                                if (durationMs >= LONG_PRESS_THRESHOLD_MS) {
                                    AaStarterAccessibilityService.injectLongPress(
                                        x = mapped.x,
                                        y = mapped.y,
                                        durationMs = durationMs.coerceIn(550L, 1_200L),
                                    )
                                } else {
                                    AaStarterAccessibilityService.injectTap(mapped.x, mapped.y)
                                }
                            } else {
                                val (start, end) = TouchCoordinateMapper.mapSwipe(
                                    startX = downX,
                                    startY = downY,
                                    endX = upX,
                                    endY = upY,
                                    viewport = vp,
                                )
                                AaStarterAccessibilityService.injectSwipe(
                                    x1 = start.x,
                                    y1 = start.y,
                                    x2 = end.x,
                                    y2 = end.y,
                                    durationMs = durationMs.coerceIn(MIN_SWIPE_DURATION_MS, MAX_SWIPE_DURATION_MS),
                                )
                            }
                        }
                        true
                    }

                    MotionEvent.ACTION_CANCEL -> {
                        tracking = false
                        true
                    }

                    else -> false
                }
            }

            container
        },
        update = { container ->
            val surfaceView = container.getChildAt(0) as? SurfaceView ?: return@AndroidView
            val rect = TouchCoordinateMapper.computeContentRect(viewport)
            val targetW = rect.width.roundToInt().coerceAtLeast(2)
            val targetH = rect.height.roundToInt().coerceAtLeast(2)
            val lp = surfaceView.layoutParams as? FrameLayout.LayoutParams
                ?: FrameLayout.LayoutParams(targetW, targetH, Gravity.CENTER)
            if (lp.width != targetW || lp.height != targetH || lp.gravity != Gravity.CENTER) {
                lp.width = targetW
                lp.height = targetH
                lp.gravity = Gravity.CENTER
                surfaceView.layoutParams = lp
            }
        },
    )
}

@Composable
private fun MirrorFloatingSidebar(
    uiState: MirrorUiState,
    palette: OnyxPalette,
    onBack: () -> Unit,
    onHome: () -> Unit,
    onRecents: () -> Unit,
    onRotate: () -> Unit,
    onToggleDimmer: () -> Unit,
    onToggleScaleMode: () -> Unit,
    onOpenDrmMenu: () -> Unit,
    onExitToOnyxDrive: () -> Unit,
) {
    val shape = RoundedCornerShape(22.dp)
    Column(
        modifier = Modifier
            .clip(shape)
            .background(palette.surface.copy(alpha = 0.90f), shape)
            .border(1.dp, palette.glassBorder, shape)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 6.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        SidebarActionButton(
            icon = Icons.AutoMirrored.Rounded.ArrowBack,
            label = "Voltar",
            palette = palette,
            onClick = onBack,
        )
        SidebarActionButton(
            icon = Icons.Rounded.Home,
            label = "Home",
            palette = palette,
            onClick = onHome,
        )
        SidebarActionButton(
            icon = Icons.Rounded.Apps,
            label = "Recentes",
            palette = palette,
            onClick = onRecents,
        )
        SidebarActionButton(
            icon = Icons.Rounded.ScreenRotation,
            label = "Girar",
            palette = palette,
            active = uiState.isLandscapeLocked,
            onClick = onRotate,
        )
        SidebarActionButton(
            icon = if (uiState.isDimmed) Icons.Rounded.DarkMode else Icons.Rounded.BrightnessLow,
            label = "Escurecer",
            palette = palette,
            active = uiState.isDimmed,
            onClick = onToggleDimmer,
        )
        SidebarActionButton(
            icon = if (uiState.scaleMode == MirrorScaleMode.ASPECT_FIT) {
                Icons.Rounded.FitScreen
            } else {
                Icons.Rounded.CropFree
            },
            label = uiState.scaleMode.label,
            palette = palette,
            active = uiState.scaleMode == MirrorScaleMode.FILL,
            onClick = onToggleScaleMode,
        )
        SidebarActionButton(
            icon = Icons.Rounded.Movie,
            label = "DRM Web",
            palette = palette,
            onClick = onOpenDrmMenu,
        )
        SidebarActionButton(
            icon = Icons.AutoMirrored.Rounded.ExitToApp,
            label = "Sair Hub",
            palette = palette,
            tintOverride = palette.danger,
            onClick = onExitToOnyxDrive,
        )
    }
}

@Composable
private fun SidebarActionButton(
    icon: ImageVector,
    label: String,
    palette: OnyxPalette,
    onClick: () -> Unit,
    active: Boolean = false,
    tintOverride: Color? = null,
) {
    val bgColor = when {
        active -> palette.accent
        else -> palette.surfaceElevated
    }
    val fgColor = when {
        active -> palette.onAccent
        tintOverride != null -> tintOverride
        else -> palette.textPrimary
    }

    CarTouchButton(
        onClick = onClick,
        contentDescription = label,
        containerColor = bgColor,
        cornerRadius = 16.dp,
        minSize = 56.dp,
        selected = active,
        modifier = Modifier.width(68.dp),
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
            modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = fgColor,
                modifier = Modifier.size(22.dp),
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = label,
                color = fgColor,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun DrmInfoBanner(
    palette: OnyxPalette,
    onOpenDrmMenu: () -> Unit,
    onDismiss: () -> Unit,
) {
    val shape = RoundedCornerShape(18.dp)
    Row(
        modifier = Modifier
            .clip(shape)
            .background(palette.surface.copy(alpha = 0.92f), shape)
            .border(1.dp, palette.accent.copy(alpha = 0.55f), shape)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(
            imageVector = Icons.Rounded.Info,
            contentDescription = null,
            tint = palette.accent,
            modifier = Modifier.size(20.dp),
        )
        Column(modifier = Modifier.weight(1f, fill = false)) {
            Text(
                text = "Apps com DRM (FLAG_SECURE) ficam pretos no espelhamento",
                color = palette.textPrimary,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = "Abra Netflix, Prime, Disney+ ou Globoplay direto no Navegador Widevine do OnyxDrive.",
                color = palette.textSecondary,
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Box(
            modifier = Modifier
                .defaultMinSize(minHeight = 40.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(palette.accent)
                .clickable(role = Role.Button, onClick = onOpenDrmMenu)
                .padding(horizontal = 12.dp, vertical = 8.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = "Streamings",
                color = palette.onAccent,
                fontSize = 12.sp,
                fontWeight = FontWeight.ExtraBold,
            )
        }
        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(CircleShape)
                .background(palette.surfaceElevated)
                .clickable(role = Role.Button, onClick = onDismiss)
                .semantics { contentDescription = "Dispensar aviso DRM" },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Rounded.Close,
                contentDescription = null,
                tint = palette.textPrimary,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

@Composable
private fun TouchInjectionHintChip(
    palette: OnyxPalette,
    onActivate: () -> Unit,
) {
    val shape = RoundedCornerShape(14.dp)
    Row(
        modifier = Modifier
            .clip(shape)
            .background(palette.surface.copy(alpha = 0.90f), shape)
            .border(1.dp, palette.warning, shape)
            .clickable(role = Role.Button, onClick = onActivate)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(
            imageVector = Icons.Rounded.TouchApp,
            contentDescription = null,
            tint = palette.warning,
            modifier = Modifier.size(18.dp),
        )
        Text(
            text = "Ative Acessibilidade do OnyxDrive para controlar o celular pelo toque",
            color = palette.textPrimary,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

@Composable
private fun DrmQuickMenuOverlay(
    palette: OnyxPalette,
    onSelectStreaming: (DrmStreamingShortcut) -> Unit,
    onDismiss: () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.68f))
            .clickable(onClick = onDismiss),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .width(560.dp)
                .onyxGlassCard(palette = palette, cornerRadius = 24.dp)
                .clickable(enabled = false) {}
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Abrir Streaming sem Bloqueio DRM",
                        color = palette.textPrimary,
                        fontSize = 19.sp,
                        fontWeight = FontWeight.ExtraBold,
                    )
                    Text(
                        text = "Inicia em 1 toque no Navegador CarHub com suporte Widevine HTML5",
                        color = palette.textSecondary,
                        fontSize = 12.sp,
                    )
                }
                CarTouchButton(
                    onClick = onDismiss,
                    contentDescription = "Fechar menu DRM",
                    minSize = 48.dp,
                    cornerRadius = 14.dp,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = null,
                        tint = palette.textPrimary,
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                DRM_STREAMING_SHORTCUTS.forEach { shortcut ->
                    val brandColor = Color(shortcut.accentHex)
                    CarTouchButton(
                        onClick = { onSelectStreaming(shortcut) },
                        contentDescription = "Abrir ${shortcut.name} no Navegador CarHub",
                        containerColor = palette.surfaceElevated,
                        cornerRadius = 18.dp,
                        minSize = 64.dp,
                        modifier = Modifier
                            .weight(1f)
                            .height(104.dp),
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.padding(8.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(44.dp)
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(brandColor.copy(alpha = 0.22f))
                                    .border(1.dp, brandColor.copy(alpha = 0.65f), RoundedCornerShape(14.dp)),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = shortcut.badge,
                                    color = palette.textPrimary,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                )
                            }
                            Text(
                                text = shortcut.name,
                                color = palette.textPrimary,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MirrorSetupScreen(
    uiState: MirrorUiState,
    palette: OnyxPalette,
    onStartMirror: () -> Unit,
    onOpenAccessibility: () -> Unit,
    onOpenWriteSettings: () -> Unit,
    onOpenInCarBrowser: (String) -> Unit,
    onDismissStatus: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val geometry = LocalCarGeometry.current

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(geometry.sectionSpacing),
        verticalArrangement = Arrangement.spacedBy(geometry.sectionSpacing),
    ) {
        // Primary Zero-Copy Launch Card
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .onyxGlassCard(palette = palette, cornerRadius = geometry.cardCornerRadius)
                .padding(geometry.cardPadding),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(if (geometry.isCompact) 56.dp else 68.dp)
                    .clip(RoundedCornerShape(20.dp))
                    .background(palette.accentContainer),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.ScreenShare,
                    contentDescription = null,
                    tint = palette.accent,
                    modifier = Modifier.size(if (geometry.isCompact) 30.dp else 36.dp),
                )
            }

            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = "Espelhamento Zero-Copy 60 FPS",
                    color = palette.textPrimary,
                    fontSize = if (geometry.isCompact) 18.sp else 22.sp,
                    fontWeight = FontWeight.ExtraBold,
                )
                Text(
                    text = "Espelhe qualquer app do celular na multimídia com toque bidirecional, rotação paisagem e escurecimento OLED.",
                    color = palette.textSecondary,
                    fontSize = if (geometry.isCompact) 12.sp else 13.sp,
                )
            }

            Button(
                onClick = onStartMirror,
                enabled = !uiState.isStarting,
                shape = RoundedCornerShape(18.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = palette.accent,
                    contentColor = palette.onAccent,
                ),
                modifier = Modifier
                    .defaultMinSize(minWidth = 180.dp, minHeight = geometry.minTouchTarget),
            ) {
                Icon(
                    imageVector = if (uiState.isStarting) Icons.Rounded.CastConnected else Icons.AutoMirrored.Rounded.ScreenShare,
                    contentDescription = null,
                    modifier = Modifier.size(22.dp),
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = if (uiState.isStarting) "Conectando..." else "Espelhar Agora",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.ExtraBold,
                )
            }
        }

        if (!uiState.statusBannerMessage.isNullOrBlank()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .background(palette.surfaceElevated)
                    .border(1.dp, palette.warning, RoundedCornerShape(18.dp))
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = uiState.statusBannerMessage,
                    color = palette.textPrimary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = "Fechar aviso",
                    tint = palette.textSecondary,
                    modifier = Modifier
                        .size(22.dp)
                        .clickable(onClick = onDismissStatus),
                )
            }
        }

        // Capabilities & Permissions Row
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(geometry.sectionSpacing),
        ) {
            CapabilityCard(
                title = "Toque Bidirecional",
                subtitle = if (uiState.isTouchInjectionReady) {
                    "Acessibilidade ativa — toque, segure e arraste direto na multimídia"
                } else {
                    "Pendente — toque aqui para habilitar o serviço de Acessibilidade"
                },
                icon = Icons.Rounded.AccessibilityNew,
                ready = uiState.isTouchInjectionReady,
                palette = palette,
                onClick = onOpenAccessibility,
                modifier = Modifier.weight(1f),
            )

            CapabilityCard(
                title = "Girar Tela & Escurecer OLED",
                subtitle = if (uiState.canWriteSettings) {
                    "Permissão ativa — trava paisagem e protege a tela OLED do celular"
                } else {
                    "Pendente — toque aqui para liberar Modificar Configurações"
                },
                icon = Icons.Rounded.ScreenRotation,
                ready = uiState.canWriteSettings,
                palette = palette,
                onClick = onOpenWriteSettings,
                modifier = Modifier.weight(1f),
            )
        }

        // Smart DRM Fallback Strip (1-tap CarHub Browser launch)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .onyxGlassCard(palette = palette, cornerRadius = geometry.cardCornerRadius)
                .padding(geometry.cardPadding),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Movie,
                    contentDescription = null,
                    tint = palette.accent,
                    modifier = Modifier.size(20.dp),
                )
                Text(
                    text = "Streamings Protegidos por DRM (FLAG_SECURE) — 1 Toque no Navegador",
                    color = palette.textPrimary,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                DRM_STREAMING_SHORTCUTS.forEach { shortcut ->
                    val brandColor = Color(shortcut.accentHex)
                    CarTouchButton(
                        onClick = { onOpenInCarBrowser(shortcut.url) },
                        contentDescription = "Abrir ${shortcut.name} no navegador CarHub",
                        containerColor = palette.surfaceElevated,
                        cornerRadius = 18.dp,
                        minSize = geometry.minTouchTarget,
                        modifier = Modifier.weight(1f),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(32.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(brandColor.copy(alpha = 0.24f)),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = shortcut.badge,
                                    color = palette.textPrimary,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                )
                            }
                            Text(
                                text = shortcut.name,
                                color = palette.textPrimary,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CapabilityCard(
    title: String,
    subtitle: String,
    icon: ImageVector,
    ready: Boolean,
    palette: OnyxPalette,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val geometry = LocalCarGeometry.current
    val statusColor = if (ready) palette.good else palette.warning

    Row(
        modifier = modifier
            .onyxGlassCard(palette = palette, cornerRadius = geometry.cardCornerRadius)
            .clickable(enabled = !ready, role = Role.Button, onClick = onClick)
            .padding(geometry.cardPadding),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(statusColor.copy(alpha = 0.16f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = statusColor,
                modifier = Modifier.size(22.dp),
            )
        }
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = title,
                    color = palette.textPrimary,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = if (ready) "ATIVO" else "ATIVAR",
                    color = statusColor,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.ExtraBold,
                )
            }
            Text(
                text = subtitle,
                color = palette.textSecondary,
                fontSize = 12.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
