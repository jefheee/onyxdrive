package com.onyxdrive.carhub.mirror

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.provider.Settings
import android.util.Log
import android.view.Surface
import com.onyxdrive.proxy.AaStarterAccessibilityService
import com.onyxdrive.proxy.ProxyPreferencesRepository
import com.onyxdrive.proxy.RotationLock
import com.onyxdrive.proxy.ScreenDimmer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * UI-ready snapshot exposed by [ScreenMirrorEngine] to [MirrorScreen] and [com.onyxdrive.carhub.cockpit.CarHubRoot].
 */
data class MirrorUiState(
    val isMirroring: Boolean = false,
    val isStarting: Boolean = false,
    val hasSurfaceAttached: Boolean = false,
    val sourceWidth: Int = TouchCoordinateMapper.DEFAULT_CAPTURE_WIDTH,
    val sourceHeight: Int = TouchCoordinateMapper.DEFAULT_CAPTURE_HEIGHT,
    val captureWidth: Int = TouchCoordinateMapper.DEFAULT_CAPTURE_WIDTH,
    val captureHeight: Int = TouchCoordinateMapper.DEFAULT_CAPTURE_HEIGHT,
    val scaleMode: MirrorScaleMode = MirrorScaleMode.ASPECT_FIT,
    val isDimmed: Boolean = false,
    val lockLandscapeOnMirror: Boolean = true,
    val isLandscapeLocked: Boolean = false,
    val isTouchInjectionReady: Boolean = false,
    val canWriteSettings: Boolean = false,
    val statusBannerMessage: String? = null,
)

/**
 * Controller bridging Android's `MediaProjectionManager.createScreenCaptureIntent()` permission
 * flow, [ScreenMirrorForegroundService], [RotationLock], [ScreenDimmer], and
 * [ProxyPreferencesRepository.settingsFlow] (`lockLandscapeOnMirror`).
 */
class ScreenMirrorEngine(
    context: Context,
    private val preferencesRepository: ProxyPreferencesRepository,
) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val _uiState = MutableStateFlow(
        MirrorUiState(
            isDimmed = ScreenDimmer.isDimmed(),
            isTouchInjectionReady = AaStarterAccessibilityService.isGestureInjectionReady(),
            canWriteSettings = RotationLock.isAllowed(appContext) && ScreenDimmer.isAllowed(appContext),
        )
    )
    val uiState: StateFlow<MirrorUiState> = _uiState.asStateFlow()

    @Volatile
    private var lockLandscapePref: Boolean = true

    @Volatile
    private var didLockRotation: Boolean = false

    @Volatile
    private var didDimScreen: Boolean = false

    init {
        scope.launch {
            preferencesRepository.settingsFlow.collectLatest { settings ->
                lockLandscapePref = settings.lockLandscapeOnMirror
                _uiState.update { it.copy(lockLandscapeOnMirror = settings.lockLandscapeOnMirror) }
                if (_uiState.value.isMirroring) {
                    if (settings.lockLandscapeOnMirror && !didLockRotation && RotationLock.isAllowed(appContext)) {
                        didLockRotation = RotationLock.lockLandscape(appContext)
                        _uiState.update { it.copy(isLandscapeLocked = didLockRotation) }
                    } else if (!settings.lockLandscapeOnMirror && didLockRotation) {
                        RotationLock.unlock(appContext)
                        didLockRotation = false
                        _uiState.update { it.copy(isLandscapeLocked = false) }
                    }
                }
            }
        }

        scope.launch {
            ScreenMirrorForegroundService.stateFlow.collectLatest { svc ->
                val wasMirroring = _uiState.value.isMirroring
                if (wasMirroring && !svc.isRunning) {
                    restorePhoneOverrides()
                }
                _uiState.update { current ->
                    current.copy(
                        isMirroring = svc.isRunning,
                        isStarting = if (svc.isRunning || svc.lastError != null) false else current.isStarting,
                        hasSurfaceAttached = svc.hasSurfaceAttached,
                        sourceWidth = svc.sourceWidth,
                        sourceHeight = svc.sourceHeight,
                        captureWidth = svc.captureWidth,
                        captureHeight = svc.captureHeight,
                        isDimmed = ScreenDimmer.isDimmed(),
                        isTouchInjectionReady = AaStarterAccessibilityService.isGestureInjectionReady(),
                        canWriteSettings = RotationLock.isAllowed(appContext),
                        statusBannerMessage = svc.lastError ?: current.statusBannerMessage,
                    )
                }
            }
        }
    }

    /**
     * Builds the system screen-capture consent [Intent] for `ActivityResultLauncher`.
     */
    fun createCaptureIntent(): Intent {
        _uiState.update { it.copy(isStarting = true, statusBannerMessage = null) }
        val projectionManager = appContext.getSystemService(MediaProjectionManager::class.java)
            ?: error("MediaProjectionManager indisponível neste dispositivo")
        return projectionManager.createScreenCaptureIntent()
    }

    /**
     * Handles the result from [createCaptureIntent] returned by `ActivityResultLauncher`.
     */
    fun onCapturePermissionResult(resultCode: Int, data: Intent?) {
        if (resultCode != Activity.RESULT_OK || data == null) {
            _uiState.update {
                it.copy(
                    isStarting = false,
                    statusBannerMessage = "Captura de tela cancelada pelo usuário.",
                )
            }
            return
        }

        if (lockLandscapePref && RotationLock.isAllowed(appContext)) {
            didLockRotation = RotationLock.lockLandscape(appContext)
        }

        _uiState.update {
            it.copy(
                isStarting = true,
                isLandscapeLocked = didLockRotation,
                statusBannerMessage = null,
            )
        }

        ScreenMirrorForegroundService.start(appContext, resultCode, data)
    }

    /**
     * Stops mirroring and restores any phone rotation/brightness overrides applied during the session.
     */
    fun stopMirroring() {
        ScreenMirrorForegroundService.stop(appContext)
        restorePhoneOverrides()
        _uiState.update {
            it.copy(
                isMirroring = false,
                isStarting = false,
                hasSurfaceAttached = false,
                isLandscapeLocked = false,
                isDimmed = ScreenDimmer.isDimmed(),
            )
        }
    }

    fun attachSurface(surface: Surface, containerWidth: Int, containerHeight: Int, densityDpi: Int) {
        ScreenMirrorForegroundService.attachSurface(surface, containerWidth, containerHeight, densityDpi)
    }

    fun detachSurface(surface: Surface) {
        ScreenMirrorForegroundService.detachSurface(surface)
    }

    fun toggleScaleMode() {
        _uiState.update { state ->
            val next = when (state.scaleMode) {
                MirrorScaleMode.ASPECT_FIT -> MirrorScaleMode.FILL
                MirrorScaleMode.FILL -> MirrorScaleMode.ASPECT_FIT
            }
            state.copy(scaleMode = next)
        }
    }

    /**
     * Rotates the phone display between portrait and landscape via [RotationLock].
     * Opens the system `WRITE_SETTINGS` permission screen if access has not yet been granted.
     */
    fun toggleRotation(): Boolean {
        if (!RotationLock.isAllowed(appContext)) {
            openWriteSettingsPermission()
            _uiState.update {
                it.copy(
                    canWriteSettings = false,
                    statusBannerMessage = "Autorize 'Modificar configurações do sistema' para girar a tela.",
                )
            }
            return false
        }
        val ok = RotationLock.togglePortraitLandscape(appContext)
        if (ok) {
            didLockRotation = lockLandscapePref
        }
        _uiState.update {
            it.copy(
                canWriteSettings = true,
                isLandscapeLocked = didLockRotation,
                statusBannerMessage = null,
            )
        }
        return ok
    }

    /**
     * Toggles OLED phone screen dimming via [ScreenDimmer].
     * Opens the system `WRITE_SETTINGS` permission screen if access has not yet been granted.
     */
    fun toggleDimmer(): Boolean {
        if (!ScreenDimmer.isAllowed(appContext)) {
            openWriteSettingsPermission()
            _uiState.update {
                it.copy(
                    canWriteSettings = false,
                    statusBannerMessage = "Autorize 'Modificar configurações do sistema' para escurecer o celular.",
                )
            }
            return false
        }
        val nowDimmed = ScreenDimmer.toggle(appContext)
        didDimScreen = nowDimmed
        _uiState.update {
            it.copy(
                isDimmed = nowDimmed,
                canWriteSettings = true,
                statusBannerMessage = null,
            )
        }
        return nowDimmed
    }

    /**
     * Refreshes Accessibility & Write Settings capability flags (e.g. when returning to the Mirror tab).
     */
    fun refreshCapabilities() {
        _uiState.update {
            it.copy(
                isTouchInjectionReady = AaStarterAccessibilityService.isGestureInjectionReady(),
                canWriteSettings = RotationLock.isAllowed(appContext) && ScreenDimmer.isAllowed(appContext),
                isDimmed = ScreenDimmer.isDimmed(),
            )
        }
    }

    fun dismissStatusMessage() {
        _uiState.update { it.copy(statusBannerMessage = null) }
    }

    fun openWriteSettingsPermission() {
        runCatching {
            val intent = RotationLock.permissionIntent(appContext)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            appContext.startActivity(intent)
        }.onFailure { err ->
            Log.w(TAG, "Unable to open WRITE_SETTINGS permission screen", err)
        }
    }

    fun openAccessibilitySettings() {
        runCatching {
            val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            appContext.startActivity(intent)
        }.onFailure { err ->
            Log.w(TAG, "Unable to open Accessibility settings", err)
        }
    }

    fun release() {
        if (_uiState.value.isMirroring) {
            stopMirroring()
        } else {
            restorePhoneOverrides()
        }
        scope.cancel()
    }

    private fun restorePhoneOverrides() {
        if (didLockRotation) {
            RotationLock.unlock(appContext)
            didLockRotation = false
        }
        if (didDimScreen || ScreenDimmer.isDimmed()) {
            ScreenDimmer.restore(appContext)
            didDimScreen = false
        }
    }

    companion object {
        private const val TAG = "OnyxScreenMirrorEngine"
    }
}
