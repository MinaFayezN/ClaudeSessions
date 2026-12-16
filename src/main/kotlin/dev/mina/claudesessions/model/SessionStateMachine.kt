/*
 * Copyright (C) 2026 Mina Fayez
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */
package dev.mina.claudesessions.model

import dev.mina.claudesessions.terminal.ClaudeTerminalFooterParser
import java.nio.charset.StandardCharsets
import java.util.Locale

/**
 * Pure, thread-safe state machine for a single Claude session.
 *
 * Design invariants:
 * - Starts in [SessionStatus.IDLE] to prevent boot flicker and false unread badges.
 * - [SessionStatus.EXITED] is strictly terminal within a process generation so delayed hooks
 *   arriving after exit cannot resurrect a dead session.
 * - [SessionStatus.UNREAD_RESULT] is entered only when a turn finishes while the user is not
 *   actively viewing the session, and clears immediately to [SessionStatus.IDLE] on [markViewed]
 *   or any user input.
 * - [SessionStatus.WAITING_FOR_ACTION] clears immediately when the user submits an approval,
 *   reply, or cancel key in the terminal (while ignoring arrow-key menu navigation), so a session
 *   never stays stuck in Waiting after the user responds.
 */
class SessionStateMachine(
    private val clock: () -> Long = System::currentTimeMillis
) {
    private val lock = Any()

    @Volatile
    var status: SessionStatus = SessionStatus.IDLE
        private set

    @Volatile
    var statusDetail: String? = null
        private set

    @Volatile
    var exitCode: Int? = null
        private set

    @Volatile
    var generation: Int = 1
        private set

    @Volatile
    var stateEnteredEpochMs: Long = clock()
        private set

    @Volatile
    var lastActivityEpochMs: Long = stateEnteredEpochMs
        private set

    @Volatile
    private var activeSubagentCount: Int = 0

    @Volatile
    private var activeMonitorCount: Int = 0

    @Volatile
    private var activeCronCount: Int = 0

    @Volatile
    private var activeBackgroundProcessCount: Int = 0

    @Volatile
    private var footerBackgroundState: ClaudeTerminalFooterParser.FooterBackgroundState =
        ClaudeTerminalFooterParser.FooterBackgroundState.EMPTY

    @Volatile
    private var statusFileShellActive: Boolean = false

    private fun computeBackgroundCountsLocked(): BackgroundCounts {
        if (status == SessionStatus.EXITED) return BackgroundCounts.EMPTY
        val footer = footerBackgroundState
        val monitors = maxOf(activeMonitorCount, footer.monitors)
        val agents = maxOf(activeSubagentCount, footer.agents)
        val crons = maxOf(activeCronCount, footer.crons)
        // Monitors often own a child shell PID; subtract active monitors so a monitor isn't double-counted as a shell.
        val osShells = (activeBackgroundProcessCount - monitors).coerceAtLeast(0)
        val fileShells = if (statusFileShellActive) 1 else 0
        val shells = maxOf(footer.shells, osShells, fileShells)
        val specificTotal = monitors + agents + crons + shells
        val genericTasks = if (specificTotal == 0) footer.genericTasks else 0
        return BackgroundCounts(
            monitors = monitors,
            agents = agents,
            crons = crons,
            shells = shells,
            genericTasks = genericTasks
        )
    }

    val backgroundWorkCount: Int
        get() = synchronized(lock) { computeBackgroundCountsLocked().total }

    val hasBackgroundWork: Boolean
        get() = backgroundWorkCount > 0

    fun snapshot(): Snapshot = synchronized(lock) {
        val bg = computeBackgroundCountsLocked()
        Snapshot(
            status = status,
            statusDetail = statusDetail,
            exitCode = exitCode,
            generation = generation,
            stateEnteredEpochMs = stateEnteredEpochMs,
            lastActivityEpochMs = lastActivityEpochMs,
            backgroundWorkCount = bg.total,
            backgroundMonitors = bg.monitors,
            backgroundAgents = bg.agents,
            backgroundCrons = bg.crons,
            backgroundShells = bg.shells
        )
    }

    /**
     * Applies a deterministic hook event from Claude Code.
     *
     * @param event Hook event received from the local callback server.
     * @param isCurrentlyViewed True if the user is actively viewing this session right now.
     * @return True if status or statusDetail changed.
     */
    fun onHookEvent(event: ClaudeHookEvent, isCurrentlyViewed: Boolean): Boolean = synchronized(lock) {
        if (event.generation != generation) return false
        if (status == SessionStatus.EXITED) return false

        val previousStatus = status
        val previousDetail = statusDetail
        val previousBg = computeBackgroundCountsLocked()

        when (event.type) {
            ClaudeHookEventType.USER_PROMPT_SUBMIT -> {
                setStatusLocked(SessionStatus.RUNNING, "Thinking...")
            }

            ClaudeHookEventType.PRE_TOOL_USE -> {
                val detail = event.detail?.takeIf { it.isNotBlank() }?.let { "Running $it..." } ?: "Running tool..."
                setStatusLocked(SessionStatus.RUNNING, detail)
            }

            ClaudeHookEventType.POST_TOOL_USE -> {
                val tool = event.detail?.trim()
                when {
                    tool.equals("Monitor", ignoreCase = true) -> {
                        activeMonitorCount += 1
                    }
                    tool.equals("CronCreate", ignoreCase = true) || tool.equals("ScheduleWakeup", ignoreCase = true) -> {
                        activeCronCount += 1
                    }
                    tool.equals("CronDelete", ignoreCase = true) -> {
                        activeCronCount = (activeCronCount - 1).coerceAtLeast(0)
                    }
                    tool.equals("TaskStop", ignoreCase = true) -> {
                        if (activeMonitorCount > 0) {
                            activeMonitorCount -= 1
                        } else if (activeSubagentCount > 0) {
                            activeSubagentCount -= 1
                        }
                    }
                }
                val detail = tool?.takeIf { it.isNotBlank() }?.let { "Finished $it..." } ?: "Processing result..."
                setStatusLocked(SessionStatus.RUNNING, detail)
            }

            ClaudeHookEventType.POST_TOOL_USE_FAILURE -> {
                setStatusLocked(SessionStatus.RUNNING, "Handling tool error...")
            }

            ClaudeHookEventType.SUBAGENT_START -> {
                activeSubagentCount += 1
            }

            ClaudeHookEventType.SUBAGENT_STOP -> {
                activeSubagentCount = (activeSubagentCount - 1).coerceAtLeast(0)
            }

            ClaudeHookEventType.TASK_COMPLETED -> {
                when {
                    activeMonitorCount > 0 -> activeMonitorCount -= 1
                    activeSubagentCount > 0 -> activeSubagentCount -= 1
                }
            }

            ClaudeHookEventType.PERMISSION_REQUEST -> {
                val detail = event.detail?.takeIf { it.isNotBlank() }
                    ?.let { "Approve $it" }
                    ?: "Permission requested"
                setStatusLocked(SessionStatus.WAITING_FOR_ACTION, detail)
            }

            ClaudeHookEventType.NOTIFICATION -> {
                val notifType = event.notificationType?.lowercase(Locale.ROOT)?.trim()
                when (notifType) {
                    "idle_prompt" -> {
                        if (status == SessionStatus.RUNNING || status == SessionStatus.WAITING_FOR_ACTION) {
                            transitionToTurnFinishedLocked(isCurrentlyViewed)
                        }
                    }

                    "permission_prompt", "elicitation_dialog" -> {
                        val detail = event.detail?.takeIf { it.isNotBlank() } ?: "Waiting for your input"
                        setStatusLocked(SessionStatus.WAITING_FOR_ACTION, detail)
                    }

                    else -> {
                        // Informational notifications (e.g. auth_success) should not falsely lock
                        // the session into WAITING_FOR_ACTION.
                        return false
                    }
                }
            }

            ClaudeHookEventType.STOP -> {
                transitionToTurnFinishedLocked(isCurrentlyViewed)
            }

            ClaudeHookEventType.SESSION_END -> {
                clearBackgroundCountersLocked()
                setStatusLocked(SessionStatus.IDLE, null)
            }

            ClaudeHookEventType.UNKNOWN -> {
                return false
            }
        }

        lastActivityEpochMs = clock()
        val newBg = computeBackgroundCountsLocked()
        return status != previousStatus || statusDetail != previousDetail || newBg != previousBg
    }

    /**
     * Updates the number of active background shell processes detected under this session's PTY.
     * When tracked OS processes drain from >0 back to 0, also clears finished shell-backed monitors.
     * Returns true if the visible background work summary changed.
     */
    fun updateBackgroundProcessCount(count: Int): Boolean = synchronized(lock) {
        if (status == SessionStatus.EXITED) return false
        val clamped = count.coerceAtLeast(0)
        val previousBg = computeBackgroundCountsLocked()
        val hadProcesses = activeBackgroundProcessCount > 0
        activeBackgroundProcessCount = clamped
        if (hadProcesses && clamped == 0 && activeMonitorCount > 0) {
            activeMonitorCount = 0
        }
        val newBg = computeBackgroundCountsLocked()
        if (newBg == previousBg) return false
        lastActivityEpochMs = clock()
        true
    }

    /**
     * Updates live background state observed from Claude Code's rendered terminal footer
     * (`1 monitor`, `1 shell`, `2 background tasks`, `1 local agent`, `1 cron`) and native
     * `~/.claude/sessions/{pid}.json` status file (`status = "shell"`).
     *
     * Self-clears stale hook monitor counts when Claude's own live footer and OS processes
     * both report zero background activity while Idle.
     */
    fun updateObservedBackgroundState(
        footer: ClaudeTerminalFooterParser.FooterBackgroundState?,
        sessionFileStatus: String?
    ): Boolean = synchronized(lock) {
        if (status == SessionStatus.EXITED) return false
        val previousBg = computeBackgroundCountsLocked()

        val nextFooter = footer ?: ClaudeTerminalFooterParser.FooterBackgroundState.EMPTY
        val nextFileShell = sessionFileStatus.equals("shell", ignoreCase = true)
        footerBackgroundState = nextFooter
        statusFileShellActive = nextFileShell

        if (footer != null && footer.isEmpty && !nextFileShell && activeBackgroundProcessCount == 0 && status == SessionStatus.IDLE) {
            activeMonitorCount = 0
        }

        val newBg = computeBackgroundCountsLocked()
        if (newBg == previousBg) return false
        lastActivityEpochMs = clock()
        true
    }

    private fun clearBackgroundCountersLocked() {
        activeSubagentCount = 0
        activeMonitorCount = 0
        activeCronCount = 0
        activeBackgroundProcessCount = 0
        footerBackgroundState = ClaudeTerminalFooterParser.FooterBackgroundState.EMPTY
        statusFileShellActive = false
    }

    /**
     * Observes raw bytes written by the user into the session's PTY.
     *
     * Guarantees that approving a permission prompt, replying to a question, or pressing Ctrl+C
     * immediately clears [SessionStatus.WAITING_FOR_ACTION] (or [SessionStatus.UNREAD_RESULT]),
     * while arrow-key navigation sequences inside interactive menus leave Waiting intact.
     */
    fun onUserInput(bytes: ByteArray): Boolean = synchronized(lock) {
        if (bytes.isEmpty() || status == SessionStatus.EXITED) return false

        val previousStatus = status
        val previousDetail = statusDetail

        // Ctrl+C (ETX 0x03) cancels an active turn or waiting prompt.
        if (bytes.any { it == CTRL_C }) {
            if (status == SessionStatus.WAITING_FOR_ACTION || status == SessionStatus.RUNNING || status == SessionStatus.UNREAD_RESULT) {
                setStatusLocked(SessionStatus.IDLE, "Interrupted")
                lastActivityEpochMs = clock()
                return status != previousStatus || statusDetail != previousDetail
            }
            return false
        }

        when (status) {
            SessionStatus.UNREAD_RESULT -> {
                setStatusLocked(SessionStatus.IDLE, null)
                lastActivityEpochMs = clock()
                return true
            }

            SessionStatus.WAITING_FOR_ACTION -> {
                if (isEscapeNavigationSequence(bytes)) {
                    // User is moving selection up/down/left/right in Claude's prompt menu.
                    return false
                }
                if (isWaitingResponseInput(bytes)) {
                    setStatusLocked(SessionStatus.RUNNING, "Resuming...")
                    lastActivityEpochMs = clock()
                    return true
                }
                return false
            }

            else -> return false
        }
    }

    private fun setStatusLocked(newStatus: SessionStatus, newDetail: String?) {
        if (status != newStatus) {
            stateEnteredEpochMs = clock()
        }
        status = newStatus
        statusDetail = newDetail
    }

    private fun transitionToTurnFinishedLocked(isCurrentlyViewed: Boolean) {
        if (isCurrentlyViewed) {
            setStatusLocked(SessionStatus.IDLE, null)
        } else {
            setStatusLocked(SessionStatus.UNREAD_RESULT, "Result ready (unread)")
        }
    }

    /**
     * Called when the user navigates to or focuses this session.
     * Clears [SessionStatus.UNREAD_RESULT] to [SessionStatus.IDLE].
     */
    fun markViewed(): Boolean = synchronized(lock) {
        if (status != SessionStatus.UNREAD_RESULT) return false
        setStatusLocked(SessionStatus.IDLE, null)
        lastActivityEpochMs = clock()
        return true
    }

    /**
     * Marks the underlying process as exited for the given generation.
     * Strictly terminal until [resetForRestart] is called.
     */
    fun onProcessExited(code: Int, expectedGeneration: Int? = null): Boolean = synchronized(lock) {
        val targetGen = expectedGeneration ?: generation
        if (targetGen != generation) return false
        if (status == SessionStatus.EXITED) return false
        exitCode = code
        clearBackgroundCountersLocked()
        val detail = if (code == 0) "Exited cleanly" else "Exited (code $code)"
        setStatusLocked(SessionStatus.EXITED, detail)
        lastActivityEpochMs = clock()
        return true
    }

    /**
     * Resets state for an in-place session restart, advancing the generation counter so any
     * late callbacks from the previous process are discarded.
     */
    fun resetForRestart(): Int = synchronized(lock) {
        generation += 1
        exitCode = null
        val now = clock()
        stateEnteredEpochMs = now
        lastActivityEpochMs = now
        status = SessionStatus.IDLE
        statusDetail = null
        clearBackgroundCountersLocked()
        generation
    }

    private data class BackgroundCounts(
        val monitors: Int,
        val agents: Int,
        val crons: Int,
        val shells: Int,
        val genericTasks: Int = 0
    ) {
        val total: Int get() = monitors + agents + crons + shells + genericTasks

        companion object {
            val EMPTY = BackgroundCounts(0, 0, 0, 0, 0)
        }
    }

    data class Snapshot(
        val status: SessionStatus,
        val statusDetail: String?,
        val exitCode: Int?,
        val generation: Int,
        val stateEnteredEpochMs: Long,
        val lastActivityEpochMs: Long,
        val backgroundWorkCount: Int = 0,
        val backgroundMonitors: Int = 0,
        val backgroundAgents: Int = 0,
        val backgroundCrons: Int = 0,
        val backgroundShells: Int = 0
    ) {
        val hasBackgroundWork: Boolean
            get() = backgroundWorkCount > 0 && status != SessionStatus.EXITED

        /**
         * Compact human-readable badge text:
         * `1 monitor`, `2 monitors`, `1 agent`, `1 cron`, `1 shell`, or `N bg` when mixed.
         */
        val backgroundCompactLabel: String?
            get() {
                if (!hasBackgroundWork) return null
                val activeKinds = listOf(backgroundMonitors, backgroundAgents, backgroundCrons, backgroundShells).count { it > 0 }
                if (activeKinds > 1) return "$backgroundWorkCount bg"
                return when {
                    backgroundMonitors > 0 -> "$backgroundMonitors ${if (backgroundMonitors == 1) "monitor" else "monitors"}"
                    backgroundAgents > 0 -> "$backgroundAgents ${if (backgroundAgents == 1) "agent" else "agents"}"
                    backgroundCrons > 0 -> "$backgroundCrons ${if (backgroundCrons == 1) "cron" else "crons"}"
                    backgroundShells > 0 -> "$backgroundShells ${if (backgroundShells == 1) "shell" else "shells"}"
                    else -> "$backgroundWorkCount bg"
                }
            }

        /**
         * Detailed breakdown for tooltips (e.g. `"1 monitor, 1 shell running in background"`).
         */
        val backgroundTooltipDetail: String?
            get() {
                if (!hasBackgroundWork) return null
                val parts = buildList {
                    if (backgroundMonitors > 0) add("$backgroundMonitors ${if (backgroundMonitors == 1) "monitor" else "monitors"}")
                    if (backgroundAgents > 0) add("$backgroundAgents ${if (backgroundAgents == 1) "agent" else "agents"}")
                    if (backgroundCrons > 0) add("$backgroundCrons ${if (backgroundCrons == 1) "cron" else "crons"}")
                    if (backgroundShells > 0) add("$backgroundShells ${if (backgroundShells == 1) "shell" else "shells"}")
                }
                val summary = parts.joinToString(", ").ifEmpty { "$backgroundWorkCount background ${if (backgroundWorkCount == 1) "task" else "tasks"}" }
                return "$summary running in background"
            }
    }

    companion object {
        private const val CTRL_C: Byte = 0x03
        private const val ESC: Byte = 0x1B

        /**
         * Returns true for ANSI CSI/SS3 navigation sequences such as arrow keys (`ESC [ A`),
         * Home/End, PageUp/PageDown, or Tab/BackTab inside Claude's interactive selection menus.
         */
        internal fun isEscapeNavigationSequence(bytes: ByteArray): Boolean {
            if (bytes.size >= 2 && bytes[0] == ESC && (bytes[1] == '['.code.toByte() || bytes[1] == 'O'.code.toByte())) {
                // Bracketed paste (ESC[200~ ... ESC[201~) carries user text/Enter and is not arrow navigation.
                if (bytes.size >= 6 &&
                    bytes[1] == '['.code.toByte() &&
                    bytes[2] == '2'.code.toByte() &&
                    bytes[3] == '0'.code.toByte() &&
                    bytes[4] == '0'.code.toByte() &&
                    bytes[5] == '~'.code.toByte()
                ) {
                    return false
                }
                return true
            }
            return false
        }

        /**
         * Returns true when the user sends a decisive response to a waiting prompt:
         * Enter/Return, standalone Esc, or quick confirmation keys (`y`/`n`/`1`..`9`).
         */
        internal fun isWaitingResponseInput(bytes: ByteArray): Boolean {
            if (bytes.size == 1 && bytes[0] == ESC) return true
            val text = String(bytes, StandardCharsets.UTF_8)
            if (text.contains('\r') || text.contains('\n')) return true
            if (text.length == 1) {
                val ch = text[0]
                if (ch == 'y' || ch == 'Y' || ch == 'n' || ch == 'N' || ch in '1'..'9') {
                    return true
                }
            }
            return false
        }
    }
}
