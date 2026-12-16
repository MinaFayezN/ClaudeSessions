/*
 * Copyright (C) 2026 Mina Fayez
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */
package dev.mina.claudesessions.settings

import com.intellij.openapi.components.PersistentStateComponent
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.State
import com.intellij.openapi.components.Storage
import com.intellij.openapi.components.StoragePathMacros
import com.intellij.openapi.project.Project
import com.jediterm.terminal.CursorShape

enum class PinMode(val displayName: String) {
    ONCE("Next Launch (Once)"),
    PERMANENT("Permanent");

    override fun toString(): String = displayName
}

data class PinnedSessionState(
    var sessionId: String = "",
    var title: String = "",
    var mode: PinMode = PinMode.ONCE
)

data class RecentlyClosedSessionState(
    var sessionId: String = "",
    var closedAtEpochMs: Long = 0L,
    var title: String = ""
)

enum class HeaderDensity(
    val displayName: String,
    val headerHeightPx: Int,
    val twoLine: Boolean
) {
    COMPACT("Compact (1-line)", 40, false),
    COMFORTABLE("Comfortable (2-line)", 60, true),
    SPACIOUS("Spacious (2-line, large)", 68, true);

    override fun toString(): String = displayName
}

enum class TerminalCursorOption(
    val displayName: String,
    val jeditermShape: CursorShape
) {
    BLOCK("Block (blinking)", CursorShape.BLINK_BLOCK),
    STEADY_BLOCK("Block (steady)", CursorShape.STEADY_BLOCK),
    UNDERLINE("Underline", CursorShape.BLINK_UNDERLINE),
    VERTICAL_BAR("Vertical Bar", CursorShape.BLINK_VERTICAL_BAR);

    override fun toString(): String = displayName
}

@Service(Service.Level.PROJECT)
@State(
    name = "ClaudeSessionsSettings",
    storages = [Storage(StoragePathMacros.WORKSPACE_FILE)]
)
class ClaudeSessionsSettings : PersistentStateComponent<ClaudeSessionsSettings.State> {

    data class State(
        // Header & View
        var showDashboard: Boolean = false,
        var headerDensity: HeaderDensity = HeaderDensity.COMFORTABLE,
        var showStatusSubtitle: Boolean = true,
        var showElapsedTime: Boolean = true,
        var showToolWindowBadge: Boolean = true,

        // Behavior & Alerts
        var confirmCloseRunning: Boolean = true,
        var autoStartFirstSession: Boolean = false,
        var notifyOnAttention: Boolean = false,

        // Claude CLI & Terminal
        var claudeExecutablePath: String = "",
        var extraArguments: String = "",
        var workingDirectory: String = "",
        var environmentVariables: String = "",
        var fontSizeOverride: Int = 0,
        var cursorShape: TerminalCursorOption = TerminalCursorOption.BLOCK,
        var copyOnSelection: Boolean = false,
        var audibleBell: Boolean = false,
        var scrollbackLines: Int = DEFAULT_SCROLLBACK_LINES,

        // Pinned sessions to auto-open on next IDE/plugin launch
        var pinnedSessions: MutableList<PinnedSessionState> = mutableListOf(),

        // Recently closed sessions (most-recently closed first) for Recent Sessions ordering
        var recentlyClosedSessions: MutableList<RecentlyClosedSessionState> = mutableListOf()
    )

    @Volatile
    private var myState = State()
    private val pinLock = Any()

    override fun getState(): State = synchronized(pinLock) {
        myState.copy(
            pinnedSessions = myState.pinnedSessions.map { it.copy() }.toMutableList(),
            recentlyClosedSessions = myState.recentlyClosedSessions.map { it.copy() }.toMutableList()
        )
    }

    override fun loadState(state: State) {
        synchronized(pinLock) {
            myState = state.copy(
                fontSizeOverride = clampFontSize(state.fontSizeOverride),
                scrollbackLines = clampScrollback(state.scrollbackLines),
                pinnedSessions = state.pinnedSessions.map { it.copy() }.toMutableList(),
                recentlyClosedSessions = state.recentlyClosedSessions.map { it.copy() }.toMutableList()
            )
        }
    }

    var showDashboard: Boolean
        get() = myState.showDashboard
        set(value) { myState.showDashboard = value }

    var headerDensity: HeaderDensity
        get() = myState.headerDensity
        set(value) { myState.headerDensity = value }

    var showStatusSubtitle: Boolean
        get() = myState.showStatusSubtitle
        set(value) { myState.showStatusSubtitle = value }

    var showElapsedTime: Boolean
        get() = myState.showElapsedTime
        set(value) { myState.showElapsedTime = value }

    var showToolWindowBadge: Boolean
        get() = myState.showToolWindowBadge
        set(value) { myState.showToolWindowBadge = value }

    var confirmCloseRunning: Boolean
        get() = myState.confirmCloseRunning
        set(value) { myState.confirmCloseRunning = value }

    var autoStartFirstSession: Boolean
        get() = myState.autoStartFirstSession
        set(value) { myState.autoStartFirstSession = value }

    var notifyOnAttention: Boolean
        get() = myState.notifyOnAttention
        set(value) { myState.notifyOnAttention = value }

    var claudeExecutablePath: String
        get() = myState.claudeExecutablePath
        set(value) { myState.claudeExecutablePath = value }

    var extraArguments: String
        get() = myState.extraArguments
        set(value) { myState.extraArguments = value }

    var workingDirectory: String
        get() = myState.workingDirectory
        set(value) { myState.workingDirectory = value }

    var environmentVariables: String
        get() = myState.environmentVariables
        set(value) { myState.environmentVariables = value }

    var fontSizeOverride: Int
        get() = myState.fontSizeOverride
        set(value) { myState.fontSizeOverride = clampFontSize(value) }

    var cursorShape: TerminalCursorOption
        get() = myState.cursorShape
        set(value) { myState.cursorShape = value }

    var copyOnSelection: Boolean
        get() = myState.copyOnSelection
        set(value) { myState.copyOnSelection = value }

    var audibleBell: Boolean
        get() = myState.audibleBell
        set(value) { myState.audibleBell = value }

    var scrollbackLines: Int
        get() = myState.scrollbackLines
        set(value) { myState.scrollbackLines = clampScrollback(value) }

    fun pinModeFor(claudeSessionId: String): PinMode? = synchronized(pinLock) {
        if (claudeSessionId.isBlank()) return null
        myState.pinnedSessions.firstOrNull { it.sessionId == claudeSessionId }?.mode
    }

    fun setPin(claudeSessionId: String, title: String, mode: PinMode) {
        synchronized(pinLock) {
            val cleanId = claudeSessionId.trim()
            if (cleanId.isEmpty()) return
            val existing = myState.pinnedSessions.firstOrNull { it.sessionId == cleanId }
            if (existing != null) {
                existing.title = title.trim()
                existing.mode = mode
            } else {
                myState.pinnedSessions.add(PinnedSessionState(cleanId, title.trim(), mode))
            }
        }
    }

    fun unpin(claudeSessionId: String) {
        synchronized(pinLock) {
            myState.pinnedSessions.removeIf { it.sessionId == claudeSessionId }
        }
    }

    /**
     * Returns all pinned sessions to auto-open on startup and immediately removes any
     * [PinMode.ONCE] pins so they only auto-open once.
     */
    fun consumePinnedSessionsForStartup(): List<PinnedSessionState> = synchronized(pinLock) {
        if (myState.pinnedSessions.isEmpty()) return emptyList()
        val toOpen = myState.pinnedSessions.map { it.copy() }
        myState.pinnedSessions.removeIf { it.mode == PinMode.ONCE }
        toOpen
    }

    /**
     * Records a session as closed so the Recent Sessions list orders the most recently closed
     * sessions first.
     */
    fun recordClosedSession(
        claudeSessionId: String,
        title: String = "",
        closedAtEpochMs: Long = System.currentTimeMillis()
    ) {
        synchronized(pinLock) {
            val cleanId = claudeSessionId.trim()
            if (cleanId.isEmpty()) return
            myState.recentlyClosedSessions.removeIf { it.sessionId == cleanId }
            myState.recentlyClosedSessions.add(
                0,
                RecentlyClosedSessionState(cleanId, closedAtEpochMs, title.trim())
            )
            while (myState.recentlyClosedSessions.size > MAX_RECENTLY_CLOSED) {
                myState.recentlyClosedSessions.removeAt(myState.recentlyClosedSessions.lastIndex)
            }
        }
    }

    fun recentlyClosedTimestamps(): Map<String, Long> = synchronized(pinLock) {
        if (myState.recentlyClosedSessions.isEmpty()) return emptyMap()
        val map = LinkedHashMap<String, Long>(myState.recentlyClosedSessions.size)
        for (entry in myState.recentlyClosedSessions) {
            if (entry.sessionId.isNotBlank()) {
                map[entry.sessionId] = entry.closedAtEpochMs
            }
        }
        map
    }

    fun recentlyClosedTitles(): Map<String, String> = synchronized(pinLock) {
        if (myState.recentlyClosedSessions.isEmpty()) return emptyMap()
        val map = LinkedHashMap<String, String>(myState.recentlyClosedSessions.size)
        for (entry in myState.recentlyClosedSessions) {
            if (entry.sessionId.isNotBlank() && entry.title.isNotBlank()) {
                map[entry.sessionId] = entry.title
            }
        }
        map
    }

    companion object {
        const val MAX_RECENTLY_CLOSED = 60
        const val MIN_FONT_SIZE = 9
        const val MAX_FONT_SIZE = 28
        const val MIN_SCROLLBACK_LINES = 500
        const val MAX_SCROLLBACK_LINES = 50000
        const val DEFAULT_SCROLLBACK_LINES = 5000

        fun getInstance(project: Project): ClaudeSessionsSettings =
            project.getService(ClaudeSessionsSettings::class.java)

        fun clampFontSize(size: Int): Int {
            return if (size <= 0) 0 else size.coerceIn(MIN_FONT_SIZE, MAX_FONT_SIZE)
        }

        fun clampScrollback(lines: Int): Int {
            return lines.coerceIn(MIN_SCROLLBACK_LINES, MAX_SCROLLBACK_LINES)
        }

        private val ENV_ASSIGNMENT_REGEX = Regex("^[A-Za-z_][A-Za-z0-9_]*=.*")

        /**
         * Parses custom environment variables specified as `KEY=VALUE` pairs separated by
         * newlines (or semicolons when every single-line segment is itself a `KEY=VALUE` entry,
         * preserving Windows `PATH=C:\a;C:\b` values). Blank lines and `#` comments are ignored.
         */
        fun parseEnvironmentVariables(raw: String): Map<String, String> {
            if (raw.isBlank()) return emptyMap()
            val result = LinkedHashMap<String, String>()
            for (line in raw.split('\n', '\r')) {
                val trimmedLine = line.trim()
                if (trimmedLine.isEmpty() || trimmedLine.startsWith("#")) continue
                val semiParts = trimmedLine.split(';')
                val nonBlankParts = semiParts.map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }
                val entries = if (nonBlankParts.size > 1 && nonBlankParts.all { ENV_ASSIGNMENT_REGEX.matches(it) }) {
                    semiParts
                } else {
                    listOf(trimmedLine)
                }
                for (entry in entries) {
                    val trimmed = entry.trim()
                    if (trimmed.isEmpty() || trimmed.startsWith("#")) continue
                    val eq = trimmed.indexOf('=')
                    if (eq <= 0) continue
                    val key = trimmed.substring(0, eq).trim()
                    val value = trimmed.substring(eq + 1).trim()
                    if (key.isNotEmpty()) {
                        result[key] = value
                    }
                }
            }
            return result
        }
    }
}
