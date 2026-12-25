package com.onyxdrive.proxy

import java.text.Normalizer
import java.util.Locale

/**
 * Outcome of an automated Head Unit Server start/stop attempt via [AaStarterAccessibilityService].
 */
enum class AaStarterResult {
    ON,
    OFF,
    LOCKED,
    NO_HELPER,
    NOT_INSTALLED,
    FAILED,
    NO_AA_WINDOW,
    MENU_UNAVAILABLE,
    START_UNAVAILABLE,
    STOP_UNAVAILABLE,
    ACTION_REJECTED,
    NOT_CONFIRMED,
    FOCUS_LOST
}

/**
 * Pure Kotlin label matcher for Android Auto Head Unit Server menu commands across
 * Portuguese (pt-BR / pt-PT) and English (en) on Samsung One UI (Android 15/16/17).
 */
object AaStarterMatcher {
    const val GEARHEAD_PACKAGE = "com.google.android.projection.gearhead"

    val START_LABELS: Set<String> = setOf(
        "Iniciar servidor da unidade principal",
        "Iniciar o servidor da unidade principal",
        "Iniciar servidor da unidade",
        "Servidor da unidade principal",
        "Start head unit server",
        "Head unit server"
    )

    val STOP_LABELS: Set<String> = setOf(
        "Parar servidor da unidade principal",
        "Parar o servidor da unidade principal",
        "Parar servidor da unidade",
        "Interromper servidor da unidade principal",
        "Stop head unit server"
    )

    val OVERFLOW_LABELS: Set<String> = setOf(
        "Mais opções",
        "Mais opcoes",
        "Outras opções",
        "Outras opcoes",
        "Opções",
        "Opcoes",
        "More options"
    )

    private val normalizedStart: Set<String> = START_LABELS.map(::normalize).toSet()
    private val normalizedStop: Set<String> = STOP_LABELS.map(::normalize).toSet()
    private val normalizedOverflow: Set<String> = OVERFLOW_LABELS.map(::normalize).toSet()

    enum class NodeRole {
        START_SERVER,
        STOP_SERVER,
        OVERFLOW_MENU,
        NONE
    }

    /**
     * Normalizes text by trimming, collapsing whitespace, removing diacritics (accents),
     * and lowercasing in [Locale.ROOT].
     */
    fun normalize(raw: CharSequence?): String {
        if (raw.isNullOrBlank()) return ""
        val decomposed = Normalizer.normalize(raw.toString().trim(), Normalizer.Form.NFD)
        val noMarks = buildString(decomposed.length) {
            var prevSpace = false
            for (ch in decomposed) {
                if (Character.getType(ch) == Character.NON_SPACING_MARK.toInt()) continue
                if (ch.isWhitespace()) {
                    if (!prevSpace) {
                        append(' ')
                        prevSpace = true
                    }
                } else {
                    append(ch.lowercaseChar())
                    prevSpace = false
                }
            }
        }
        return noMarks.trim()
    }

    /**
     * Returns true if [text] represents the "Stop head unit server" action in Portuguese or English.
     * Checked before start labels so "Parar servidor da unidade principal" is never mistaken for start.
     */
    fun isStopCommand(text: CharSequence?, extraStopLabels: Set<String> = emptySet()): Boolean {
        val norm = normalize(text)
        if (norm.isEmpty()) return false
        if (norm in normalizedStop) return true
        if (extraStopLabels.any { normalize(it) == norm }) return true
        return (norm.contains("parar") || norm.contains("interromper") || norm.contains("stop")) &&
            (norm.contains("unidade principal") || norm.contains("head unit server"))
    }

    /**
     * Returns true if [text] represents the "Start head unit server" / "Head unit server" action
     * in Portuguese or English.
     */
    fun isStartCommand(
        text: CharSequence?,
        extraStartLabels: Set<String> = emptySet(),
        extraStopLabels: Set<String> = emptySet()
    ): Boolean {
        val norm = normalize(text)
        if (norm.isEmpty()) return false
        if (isStopCommand(norm, extraStopLabels)) return false
        if (norm in normalizedStart) return true
        if (extraStartLabels.any { normalize(it) == norm }) return true
        val mentionsServer = norm.contains("servidor da unidade principal") ||
            norm.contains("head unit server")
        if (!mentionsServer) return false
        return norm.startsWith("iniciar") ||
            norm.startsWith("ativar") ||
            norm.startsWith("start") ||
            norm == "servidor da unidade principal" ||
            norm == "head unit server"
    }

    /**
     * Returns true if the node's content description or class name corresponds to a toolbar overflow
     * ("Mais opções" / "More options") button on Android Auto / Samsung One UI.
     */
    fun isOverflowButton(
        contentDescription: CharSequence?,
        className: CharSequence? = null,
        extraOverflowLabels: Set<String> = emptySet()
    ): Boolean {
        val cls = className?.toString().orEmpty()
        if (cls.endsWith("OverflowMenuButton")) return true
        val norm = normalize(contentDescription)
        if (norm.isEmpty()) return false
        if (norm in normalizedOverflow) return true
        return extraOverflowLabels.any { normalize(it) == norm }
    }

    fun classify(
        text: CharSequence?,
        contentDescription: CharSequence?,
        className: CharSequence? = null,
        extraStartLabels: Set<String> = emptySet(),
        extraStopLabels: Set<String> = emptySet(),
        extraOverflowLabels: Set<String> = emptySet()
    ): NodeRole = when {
        isStopCommand(text, extraStopLabels) || isStopCommand(contentDescription, extraStopLabels) ->
            NodeRole.STOP_SERVER
        isStartCommand(text, extraStartLabels, extraStopLabels) ||
            isStartCommand(contentDescription, extraStartLabels, extraStopLabels) ->
            NodeRole.START_SERVER
        isOverflowButton(contentDescription, className, extraOverflowLabels) ->
            NodeRole.OVERFLOW_MENU
        else -> NodeRole.NONE
    }
}

/**
 * Pure, unit-testable state machine for a single bounded Head Unit Server start/stop attempt.
 * Ported & modernized from `refs/ft-app/AaStarterAttempt.kt`.
 */
class AaStarterAttempt(
    private val deadlineMs: Long,
    private val stopping: Boolean = false
) {
    enum class Action { WAIT, OPEN_MENU, START, STOP, ON, OFF, LOCKED, FAILED }

    var observedAa: Boolean = false
        private set

    var openedMenu: Boolean = false
        private set

    var dispatchedToggle: Boolean = false
        private set

    private var drivingWindowInterrupted: Boolean = false
    private var mayReopenMenu: Boolean = false

    fun pauseForDrivingWindow(): Boolean {
        if (stopping) return false
        dispatchedToggle = false
        drivingWindowInterrupted = true
        mayReopenMenu = true
        return true
    }

    fun expired(nowMs: Long): Boolean = nowMs >= deadlineMs

    fun timeoutResult(): AaStarterResult = when {
        dispatchedToggle -> AaStarterResult.NOT_CONFIRMED
        drivingWindowInterrupted -> AaStarterResult.FOCUS_LOST
        openedMenu && stopping -> AaStarterResult.STOP_UNAVAILABLE
        openedMenu -> AaStarterResult.START_UNAVAILABLE
        observedAa -> AaStarterResult.MENU_UNAVAILABLE
        else -> AaStarterResult.NO_AA_WINDOW
    }

    fun next(
        nowMs: Long,
        locked: Boolean,
        aaWindow: Boolean?,
        serverOn: Boolean? = null,
        startVisible: Boolean = false,
        stopVisible: Boolean = false,
        overflowVisible: Boolean = false,
        drivingWindow: Boolean = false
    ): Action {
        if (locked) return Action.LOCKED
        if (expired(nowMs)) return Action.FAILED

        if (dispatchedToggle) {
            return when {
                stopping && serverOn == false -> Action.OFF
                !stopping && serverOn == true -> Action.ON
                else -> Action.WAIT
            }
        }

        if (drivingWindow && pauseForDrivingWindow()) {
            return if (serverOn == true) Action.ON else Action.WAIT
        }
        if (aaWindow == true && drivingWindowInterrupted) {
            drivingWindowInterrupted = false
        }
        if (aaWindow == false && observedAa) return Action.FAILED
        if (aaWindow == true) observedAa = true
        if (stopping && serverOn == false) return Action.OFF
        if (!stopping && (serverOn == true || (aaWindow == true && stopVisible))) return Action.ON
        if (aaWindow != true) return Action.WAIT

        if (if (stopping) stopVisible else startVisible) {
            dispatchedToggle = true
            return if (stopping) Action.STOP else Action.START
        }

        if (overflowVisible && (!openedMenu || mayReopenMenu)) {
            mayReopenMenu = false
            openedMenu = true
            return Action.OPEN_MENU
        }
        return Action.WAIT
    }
}
