package com.onyxdrive.proxy

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.accessibilityservice.GestureDescription
import android.app.KeyguardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.Resources
import android.graphics.Path
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * User-enabled AccessibilityService powering four strictly scoped capabilities:
 * 1. **Gearhead HUS auto-start** (strictly scoped to `com.google.android.projection.gearhead`):
 *    Automates starting/stopping Android Auto's Head Unit Server in Portuguese and English via
 *    bounded BFS node lookup + `ACTION_CLICK`.
 * 2. **TouchInjector gesture dispatch** (`canPerformGestures`): Forwards car-screen taps,
 *    long-presses, swipes, and global navigation actions (Back / Home / Recents) to the phone
 *    during full-screen mirroring.
 * 3. **SystemUI MediaProjection prompt auto-accept fallback** (strictly scoped to
 *    `com.android.systemui`): Confirms the screen-capture dialog hands-free when `PROJECT_MEDIA`
 *    app-op has not been granted.
 * 4. **ScreenDimmer touch wake** (`TYPE_TOUCH_INTERACTION_START`): Restores phone brightness for
 *    10 seconds when the user touches a dimmed phone screen.
 *
 * Ported & unified from `refs/ft-app/AaStarterAccessibilityService.kt`,
 * `refs/MyCar/app/src/main/java/com/example/mycar/touch/TouchInjectorService.kt`, and
 * `refs/Fermata/fermata/src/auto/java/me/aap/fermata/auto/AccessibilityEventDispatcherService.java`.
 */
class AaStarterAccessibilityService : AccessibilityService() {

    private class Request(
        val token: Any,
        val attempt: AaStarterAttempt,
        val completed: (AaStarterResult, Boolean) -> Unit
    ) {
        var job: Job? = null
        var finishing: Boolean = false
        var lastObservation: String? = null
    }

    private val handler = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var request: Request? = null
    private var dynamicOverflowLabels: Set<String> = emptySet()

    /** Cooldown timestamp so SystemUI's capture prompt is only clicked once per appearance. */
    private var lastAutoAcceptAt: Long = 0L

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        _connected.value = true
        dynamicOverflowLabels = loadSystemOverflowLabels()
        Log.i(
            TAG,
            "AaStarterAccessibilityService connected " +
                "(overflowLabels=${dynamicOverflowLabels.size}, gestures=${hasGestureCapability()})"
        )
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val source = event ?: return
        val eventType = source.eventType

        // 1. Touch on a dimmed phone wakes brightness for 10s.
        if (eventType == AccessibilityEvent.TYPE_TOUCH_INTERACTION_START) {
            ScreenDimmer.onUserTouch(this)
            return
        }

        // 2. Hands-free fallback for SystemUI MediaProjection confirmation dialog.
        val pkg = source.packageName?.toString()
        if (pkg == SYSTEMUI_PACKAGE &&
            (eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED ||
                eventType == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED ||
                eventType == AccessibilityEvent.TYPE_WINDOWS_CHANGED)
        ) {
            autoAcceptCapturePrompt(source)
            return
        }

        // 3. Android Auto Head Unit Server auto-start (strictly Gearhead).
        val current = request ?: return
        if (current.finishing || current.attempt.dispatchedToggle) return
        if (pkg != AaStarterMatcher.GEARHEAD_PACKAGE) return
        inspect(current, serverOn = null)
    }

    override fun onInterrupt() {
        Log.i(TAG, "AaStarterAccessibilityService interrupted; cancelling active request")
        request?.let { finish(it, AaStarterResult.FAILED, immediately = true) }
    }

    override fun onUnbind(intent: Intent?): Boolean {
        onDisconnected("unbind")
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        onDisconnected("destroy")
        scope.cancel()
        super.onDestroy()
    }

    private fun onDisconnected(reason: String) {
        Log.i(TAG, "AaStarterAccessibilityService disconnected ($reason)")
        request?.let { finish(it, AaStarterResult.NO_HELPER, immediately = true) }
        if (instance === this) {
            instance = null
            _connected.value = false
        }
    }

    private fun hasGestureCapability(): Boolean {
        val caps = runCatching { serviceInfo?.capabilities }.getOrNull()
        return caps == null || (caps and AccessibilityServiceInfo.CAPABILITY_CAN_PERFORM_GESTURES) != 0
    }

    /**
     * Presses the positive confirmation button (`android:id/button1`) on SystemUI's
     * MediaProjection screen-capture prompt. Strictly scoped to `com.android.systemui` and
     * debounced by [AUTO_ACCEPT_COOLDOWN_MS] so unrelated system dialogs are never touched.
     */
    private fun autoAcceptCapturePrompt(event: AccessibilityEvent) {
        if (event.packageName?.toString() != SYSTEMUI_PACKAGE) return
        val now = SystemClock.uptimeMillis()
        if (now - lastAutoAcceptAt < AUTO_ACCEPT_COOLDOWN_MS) return

        val root = runCatching { rootInActiveWindow }.getOrNull() ?: return
        if (root.packageName?.toString() != SYSTEMUI_PACKAGE) return

        val isProjectionDialog =
            event.className?.toString()?.contains("MediaProjection", ignoreCase = true) == true ||
                root.findAccessibilityNodeInfosByViewId(PROJECTION_DIALOG_ID).isNotEmpty()
        if (!isProjectionDialog) return

        val buttons = root.findAccessibilityNodeInfosByViewId(POSITIVE_BUTTON_ID)
        val button = buttons.firstOrNull { it.isEnabled && it.isClickable }
            ?: buttons.firstOrNull()
            ?: return
        if (runCatching { button.performAction(AccessibilityNodeInfo.ACTION_CLICK) }.getOrDefault(false)) {
            lastAutoAcceptAt = now
            Log.i(TAG, "Auto-accepted SystemUI MediaProjection confirmation prompt")
        }
    }

    private fun dispatchTapGesture(x: Float, y: Float, durationMs: Long): Boolean {
        if (!isValidCoordinate(x, y)) return false
        val safeDuration = durationMs.coerceIn(1L, MAX_GESTURE_DURATION_MS)
        val path = Path().apply { moveTo(x, y) }
        val stroke = GestureDescription.StrokeDescription(path, 0L, safeDuration)
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        return runCatching { dispatchGesture(gesture, null, null) }.getOrDefault(false)
    }

    private fun dispatchSwipeGesture(
        x1: Float,
        y1: Float,
        x2: Float,
        y2: Float,
        durationMs: Long,
        onComplete: (() -> Unit)?
    ): Boolean {
        if (!isValidCoordinate(x1, y1) || !isValidCoordinate(x2, y2)) return false
        val safeDuration = durationMs.coerceIn(MIN_SWIPE_DURATION_MS, MAX_SWIPE_DURATION_MS)
        val path = Path().apply {
            moveTo(x1, y1)
            lineTo(x2, y2)
        }
        val stroke = GestureDescription.StrokeDescription(path, 0L, safeDuration)
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        if (onComplete == null) {
            return runCatching { dispatchGesture(gesture, null, null) }.getOrDefault(false)
        }
        // Fire callback on both completion and cancellation so drag serializers never stall.
        val callback = object : GestureResultCallback() {
            override fun onCompleted(gestureDescription: GestureDescription?) = onComplete()
            override fun onCancelled(gestureDescription: GestureDescription?) = onComplete()
        }
        return runCatching { dispatchGesture(gesture, callback, null) }.getOrDefault(false)
    }

    internal fun armForLaunch(
        token: Any,
        port: Int = DEFAULT_HUS_PORT,
        stopping: Boolean = false,
        completed: (AaStarterResult, Boolean) -> Unit = { _, _ -> }
    ): Boolean {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            handler.post { armForLaunch(token, port, stopping, completed) }
            return true
        }
        if (request != null) return false

        val attempt = AaStarterAttempt(SystemClock.elapsedRealtime() + TIMEOUT_MS, stopping)
        val current = Request(token, attempt, completed)
        request = current
        lastResult = null
        Log.i(TAG, "Armed Head Unit Server auto-starter (stopping=$stopping, port=$port)")

        handler.postDelayed({
            if (request === current) {
                finish(current, current.attempt.timeoutResult())
            }
        }, current, TIMEOUT_MS)

        current.job = scope.launch {
            while (request === current && !current.finishing) {
                val toggleDispatched = current.attempt.dispatchedToggle
                val running = withContext(Dispatchers.IO) { isHeadUnitServerRunning(port) }
                if (toggleDispatched == current.attempt.dispatchedToggle) {
                    inspect(current, serverOn = running)
                }
                delay(POLL_INTERVAL_MS)
            }
        }
        return true
    }

    internal fun cancel(token: Any) {
        request?.takeIf { it.token === token }?.let {
            finish(it, AaStarterResult.FAILED, immediately = true)
        }
    }

    private fun inspect(current: Request, serverOn: Boolean?) {
        if (request !== current || current.finishing) return
        try {
            val now = SystemClock.elapsedRealtime()
            if (current.attempt.expired(now)) {
                finish(current, current.attempt.timeoutResult())
                return
            }
            if (isDeviceLocked(this)) {
                finish(current, AaStarterResult.LOCKED)
                return
            }

            val root = if (current.attempt.dispatchedToggle) null else rootInActiveWindow
            val activePackage = root?.packageName?.toString()
            val aaWindow = activePackage?.let { it == AaStarterMatcher.GEARHEAD_PACKAGE }
            val drivingWindow = activePackage == OPPO_CAR_PACKAGE
            val nodes = if (aaWindow == true) {
                scanGearheadMenu(root, dynamicOverflowLabels)
            } else {
                MenuScanResult()
            }

            val obs = "aa=$aaWindow server=$serverOn visited=${nodes.visited} " +
                "start=${nodes.start != null} stop=${nodes.stop != null} overflow=${nodes.overflow != null}"
            if (current.lastObservation != obs) {
                current.lastObservation = obs
                Log.d(TAG, "Inspect: $obs")
            }

            when (
                current.attempt.next(
                    nowMs = now,
                    locked = false,
                    aaWindow = aaWindow,
                    serverOn = serverOn,
                    startVisible = nodes.start != null,
                    stopVisible = nodes.stop != null,
                    overflowVisible = nodes.overflow != null,
                    drivingWindow = drivingWindow
                )
            ) {
                AaStarterAttempt.Action.ON -> finish(current, AaStarterResult.ON)
                AaStarterAttempt.Action.OFF -> finish(current, AaStarterResult.OFF)
                AaStarterAttempt.Action.LOCKED -> finish(current, AaStarterResult.LOCKED)
                AaStarterAttempt.Action.FAILED -> finish(
                    current,
                    if (current.attempt.expired(now)) current.attempt.timeoutResult() else AaStarterResult.FOCUS_LOST
                )
                AaStarterAttempt.Action.OPEN_MENU -> clickNode(current, nodes.overflow!!, root!!.windowId, "open_menu")
                AaStarterAttempt.Action.START -> clickNode(current, nodes.start!!, root!!.windowId, "start_server")
                AaStarterAttempt.Action.STOP -> clickNode(current, nodes.stop!!, root!!.windowId, "stop_server")
                AaStarterAttempt.Action.WAIT -> Unit
            }
        } catch (e: Exception) {
            Log.w(TAG, "Accessibility inspection failed: ${e.javaClass.simpleName}")
            finish(current, AaStarterResult.FAILED)
        }
    }

    private fun clickNode(current: Request, node: AccessibilityNodeInfo, windowId: Int, action: String) {
        val active = rootInActiveWindow
        when {
            current.attempt.expired(SystemClock.elapsedRealtime()) ->
                finish(current, current.attempt.timeoutResult())
            isDeviceLocked(this) ->
                finish(current, AaStarterResult.LOCKED)
            active?.packageName?.toString() == OPPO_CAR_PACKAGE && current.attempt.pauseForDrivingWindow() ->
                Log.d(TAG, "Driving window interrupted before $action")
            active?.packageName?.toString() != AaStarterMatcher.GEARHEAD_PACKAGE || active.windowId != windowId ->
                finish(current, AaStarterResult.FOCUS_LOST)
            else -> {
                val accepted = clickNearestClickable(node, windowId)
                Log.i(TAG, "Dispatched accessibility click action=$action accepted=$accepted")
                if (!accepted) finish(current, AaStarterResult.ACTION_REJECTED)
            }
        }
    }

    private fun finish(current: Request, result: AaStarterResult, immediately: Boolean = false) {
        if (request !== current || (current.finishing && !immediately)) return
        current.finishing = true
        current.job?.cancel()
        handler.removeCallbacksAndMessages(current)
        val complete = Runnable {
            if (request !== current) return@Runnable
            request = null
            lastResult = result
            Log.i(TAG, "AaStarter finished with result=$result")
            current.completed(result, result == AaStarterResult.ON && current.attempt.dispatchedToggle)
        }
        if (immediately) complete.run() else handler.postDelayed(complete, current, FINISH_SETTLE_MS)
    }

    private fun loadSystemOverflowLabels(): Set<String> = buildSet {
        addAll(AaStarterMatcher.OVERFLOW_LABELS)
        runCatching {
            val res = packageManager.getResourcesForApplication(AaStarterMatcher.GEARHEAD_PACKAGE)
            for (name in listOf("abc_action_menu_overflow_description", "m3c_top_app_bar_overflow_description", "more_options")) {
                val id = res.getIdentifier(name, "string", AaStarterMatcher.GEARHEAD_PACKAGE)
                if (id != 0) add(res.getString(id))
            }
        }
        runCatching {
            val res = Resources.getSystem()
            val id = res.getIdentifier("action_menu_overflow_description", "string", "android")
            if (id != 0) add(res.getString(id))
        }
    }

    private data class MenuScanResult(
        val start: AccessibilityNodeInfo? = null,
        val stop: AccessibilityNodeInfo? = null,
        val overflow: AccessibilityNodeInfo? = null,
        val visited: Int = 0
    )

    private fun scanGearheadMenu(
        root: AccessibilityNodeInfo,
        overflowLabels: Set<String>
    ): MenuScanResult {
        if (root.packageName?.toString() != AaStarterMatcher.GEARHEAD_PACKAGE) return MenuScanResult()
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var start: AccessibilityNodeInfo? = null
        var stop: AccessibilityNodeInfo? = null
        var overflow: AccessibilityNodeInfo? = null
        var visited = 0

        while (queue.isNotEmpty() && visited++ < MAX_BFS_NODES) {
            val node = queue.removeFirst()
            if (!sameGearheadWindow(node, root.windowId)) continue
            if (isNodeActionable(node, root.windowId)) {
                when (
                    AaStarterMatcher.classify(
                        text = node.text,
                        contentDescription = node.contentDescription,
                        className = node.className,
                        extraOverflowLabels = overflowLabels
                    )
                ) {
                    AaStarterMatcher.NodeRole.START_SERVER -> if (start == null) start = node
                    AaStarterMatcher.NodeRole.STOP_SERVER -> if (stop == null) stop = node
                    AaStarterMatcher.NodeRole.OVERFLOW_MENU -> if (overflow == null) overflow = node
                    AaStarterMatcher.NodeRole.NONE -> Unit
                }
            }
            val childLimit = node.childCount.coerceAtMost(MAX_CHILDREN_PER_NODE)
            for (i in 0 until childLimit) {
                if (queue.size >= MAX_BFS_NODES) break
                node.getChild(i)?.let(queue::addLast)
            }
        }
        return MenuScanResult(start, stop, overflow, visited.coerceAtMost(MAX_BFS_NODES))
    }

    private fun sameGearheadWindow(node: AccessibilityNodeInfo, windowId: Int): Boolean =
        node.packageName?.toString() == AaStarterMatcher.GEARHEAD_PACKAGE && node.windowId == windowId

    private fun isNodeActionable(node: AccessibilityNodeInfo, windowId: Int): Boolean =
        sameGearheadWindow(node, windowId) && node.isVisibleToUser && node.isEnabled

    private fun clickNearestClickable(node: AccessibilityNodeInfo, windowId: Int): Boolean {
        var current: AccessibilityNodeInfo? = node
        repeat(8) {
            val candidate = current ?: return false
            if (!isNodeActionable(candidate, windowId)) return false
            if (candidate.isClickable) {
                return candidate.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            }
            current = candidate.parent
        }
        return false
    }

    companion object {
        private const val TAG = "OnyxAaStarter"
        internal const val TIMEOUT_MS = 8_000L
        private const val POLL_INTERVAL_MS = 150L
        private const val FINISH_SETTLE_MS = 200L
        private const val MAX_BFS_NODES = 512
        private const val MAX_CHILDREN_PER_NODE = 64
        private const val OPPO_CAR_PACKAGE = "com.oplus.ocar"

        private const val SYSTEMUI_PACKAGE = "com.android.systemui"
        private const val PROJECTION_DIALOG_ID = "com.android.systemui:id/screen_share_permission_dialog"
        private const val POSITIVE_BUTTON_ID = "android:id/button1"
        private const val AUTO_ACCEPT_COOLDOWN_MS = 2_000L

        private const val TAP_DURATION_MS = 60L
        private const val MIN_SWIPE_DURATION_MS = 10L
        private const val MAX_SWIPE_DURATION_MS = 2_000L
        private const val MAX_GESTURE_DURATION_MS = 10_000L

        const val DEFAULT_HUS_PORT = 5277

        @Volatile
        internal var instance: AaStarterAccessibilityService? = null
            private set

        private val _connected = MutableStateFlow(false)
        val connected: StateFlow<Boolean> = _connected.asStateFlow()

        @Volatile
        var lastResult: AaStarterResult? = null
            private set

        /** Returns `true` when the AccessibilityService is bound and capable of dispatching gestures. */
        fun isGestureInjectionReady(): Boolean {
            val service = instance ?: return false
            return service.hasGestureCapability()
        }

        /** Injects a single tap at phone display pixel `(x, y)`. Returns `false` if unavailable. */
        fun injectTap(x: Float, y: Float): Boolean {
            val service = instance ?: return false
            return service.dispatchTapGesture(x, y, TAP_DURATION_MS)
        }

        /** Injects a long press at phone display pixel `(x, y)` for [durationMs]. */
        fun injectLongPress(x: Float, y: Float, durationMs: Long = 550L): Boolean {
            val service = instance ?: return false
            return service.dispatchTapGesture(x, y, durationMs.coerceAtLeast(100L))
        }

        /**
         * Injects a linear swipe from `(x1, y1)` to `(x2, y2)` over [durationMs], invoking
         * [onComplete] when the gesture finishes or is cancelled. Returns `false` if unavailable
         * (in which case [onComplete] is not invoked).
         */
        fun injectSwipe(
            x1: Float,
            y1: Float,
            x2: Float,
            y2: Float,
            durationMs: Long = 180L,
            onComplete: (() -> Unit)? = null
        ): Boolean {
            val service = instance ?: return false
            return service.dispatchSwipeGesture(x1, y1, x2, y2, durationMs, onComplete)
        }

        /** Performs the system Back global action. Returns `false` if the service is not bound. */
        fun performGlobalBack(): Boolean =
            runCatching { instance?.performGlobalAction(GLOBAL_ACTION_BACK) == true }.getOrDefault(false)

        /** Performs the system Home global action. Returns `false` if the service is not bound. */
        fun performGlobalHome(): Boolean =
            runCatching { instance?.performGlobalAction(GLOBAL_ACTION_HOME) == true }.getOrDefault(false)

        /** Performs the system Recents global action. Returns `false` if the service is not bound. */
        fun performGlobalRecents(): Boolean =
            runCatching { instance?.performGlobalAction(GLOBAL_ACTION_RECENTS) == true }.getOrDefault(false)

        /**
         * Returns `true` if [AaStarterAccessibilityService] is currently enabled in Android's
         * Accessibility settings (or already actively bound in this process).
         */
        fun isAccessibilityEnabled(context: Context): Boolean {
            if (_connected.value) return true
            val appCtx = context.applicationContext
            return runCatching {
                val enabled = Settings.Secure.getInt(
                    appCtx.contentResolver,
                    Settings.Secure.ACCESSIBILITY_ENABLED,
                    0
                )
                if (enabled != 1) return false
                val enabledServices = Settings.Secure.getString(
                    appCtx.contentResolver,
                    Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
                ) ?: return false
                val expected = ComponentName(appCtx, AaStarterAccessibilityService::class.java)
                val full = expected.flattenToString()
                val short = expected.flattenToShortString()
                enabledServices.split(':').any { entry ->
                    entry.equals(full, ignoreCase = true) || entry.equals(short, ignoreCase = true)
                }
            }.getOrDefault(false)
        }

        fun aaSettingsIntent(): Intent =
            Intent("com.google.android.projection.gearhead.SETTINGS")
                .setPackage(AaStarterMatcher.GEARHEAD_PACKAGE)

        /**
         * Probes localhost TCP port [port] without consuming Android Auto's single pending session:
         * binding fails (`BindException`) precisely when the Head Unit Server is listening on [port].
         */
        fun isHeadUnitServerRunning(port: Int = DEFAULT_HUS_PORT): Boolean =
            runCatching {
                Socket().use { socket ->
                    socket.bind(InetSocketAddress(InetAddress.getLoopbackAddress(), port))
                }
                false
            }.getOrDefault(true)

        /**
         * Arms [AaStarterAccessibilityService] and launches Android Auto Settings so the
         * Head Unit Server is started automatically on Samsung One UI when the car connects.
         */
        fun requestAutoStart(
            context: Context,
            port: Int = DEFAULT_HUS_PORT,
            onCompleted: (AaStarterResult, Boolean) -> Unit = { _, _ -> }
        ): Boolean {
            val service = instance ?: return false
            val token = Any()
            val armed = service.armForLaunch(token, port = port, stopping = false, completed = onCompleted)
            if (!armed) return false
            val launched = runCatching {
                context.applicationContext.startActivity(
                    aaSettingsIntent().addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
                true
            }.getOrElse {
                Log.w(TAG, "Unable to launch Android Auto settings: ${it.message}")
                service.cancel(token)
                false
            }
            return launched
        }

        private fun isValidCoordinate(x: Float, y: Float): Boolean =
            x.isFinite() && y.isFinite() && x >= 0f && y >= 0f

        private fun isDeviceLocked(context: Context): Boolean =
            runCatching {
                context.getSystemService(KeyguardManager::class.java)?.isKeyguardLocked == true
            }.getOrDefault(false)
    }
}
