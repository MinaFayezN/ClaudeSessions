/*
 * Copyright (C) 2026 Mina Fayez
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */
package dev.mina.claudesessions.session

import com.intellij.openapi.Disposable
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.util.SystemInfo
import com.intellij.terminal.JBTerminalWidget
import com.intellij.util.concurrency.AppExecutorUtil
import com.intellij.util.EnvironmentUtil
import com.pty4j.PtyProcess
import com.pty4j.PtyProcessBuilder
import dev.mina.claudesessions.hooks.HookCallbackServer
import dev.mina.claudesessions.model.SessionStateMachine
import dev.mina.claudesessions.model.SessionStatus
import dev.mina.claudesessions.settings.ClaudeSessionsSettings
import dev.mina.claudesessions.terminal.ClaudeTerminalFooterParser
import dev.mina.claudesessions.terminal.ClaudeTerminalSettingsProvider
import dev.mina.claudesessions.terminal.OscTitleExtractor
import dev.mina.claudesessions.terminal.SessionTtyConnector
import java.awt.event.FocusAdapter
import java.awt.event.FocusEvent
import java.awt.event.KeyEvent
import java.nio.file.Path
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import javax.swing.JComponent

/**
 * Owns a single embedded Claude Code PTY terminal widget, its underlying OS process,
 * its session-scoped hook settings file, and its [SessionStateMachine].
 */
class ClaudeSession(
    private val project: Project,
    val defaultName: String,
    val id: String = UUID.randomUUID().toString(),
    val resumeTargetId: String? = null,
    private val testComponentOverride: JComponent? = null
) : Disposable {

    private val logger = Logger.getInstance(ClaudeSession::class.java)
    private val lifecycleLock = Any()

    val stateMachine = SessionStateMachine()

    @Volatile
    var customName: String? = null
        private set

    @Volatile
    var oscTitle: String? = null
        private set

    @Volatile
    private var isDisposed = false

    private val baselineDescendantPids = ConcurrentHashMap.newKeySet<Long>()
    private val trackedBackgroundPids = ConcurrentHashMap.newKeySet<Long>()

    @Volatile
    private var baselineCaptured = false

    @Volatile
    private var currentProcess: PtyProcess? = null

    @Volatile
    private var currentHookSettingsFile: Path? = null

    @Volatile
    private var hookServerRef: HookCallbackServer? = null

    @Volatile
    private var terminalWidget: JBTerminalWidget? = null

    val displayTitle: String
        get() = customName?.takeIf { it.isNotBlank() }
            ?: oscTitle?.takeIf { it.isNotBlank() }
            ?: defaultName

    val status: SessionStatus
        get() = stateMachine.status

    val component: JComponent?
        get() = testComponentOverride ?: terminalWidget?.component

    /**
     * The Claude Code conversation ID for this session (either the resumed ID or our generated UUID
     * passed to `claude --session-id`), enabling seamless pinning and resuming.
     */
    val claudeConversationId: String
        get() = resumeTargetId?.takeIf { it.isNotBlank() } ?: id

    /**
     * Unique Swing CardLayout key for the current process generation so restarts mount a fresh card.
     */
    val cardKey: String
        get() = "session:$id:${stateMachine.generation}"

    fun setCustomName(name: String?) {
        customName = name?.trim()?.takeIf { it.isNotEmpty() }
    }

    /**
     * Starts (or restarts) the Claude Code PTY process and attaches a fresh [JBTerminalWidget].
     */
    fun startProcess(
        workingDirectory: Path,
        executablePath: String,
        extraArgs: List<String>,
        extraEnv: Map<String, String>,
        settings: ClaudeSessionsSettings,
        hookServer: HookCallbackServer,
        generation: Int,
        onStateChanged: () -> Unit,
        onTitleChanged: () -> Unit,
        onFocusGained: () -> Unit
    ) {
        synchronized(lifecycleLock) {
            if (isDisposed) return

            teardownCurrentProcessLocked()
            hookServerRef = hookServer

            val hookSettingsFile = hookServer.createHookSettingsFile(id, generation)
            currentHookSettingsFile = hookSettingsFile

            val isWindows = SystemInfo.isWindows
            val command = buildCommandLine(
                executablePath = executablePath,
                hookSettingsFile = hookSettingsFile,
                resumeTargetId = resumeTargetId,
                sessionId = id,
                extraArgs = extraArgs,
                isWindows = isWindows
            )

            val env = buildProcessEnvironment(extraEnv)

            val builder = PtyProcessBuilder()
                .setCommand(command.toTypedArray())
                .setEnvironment(env)
                .setDirectory(workingDirectory.toAbsolutePath().toString())
                .setInitialColumns(120)
                .setInitialRows(30)
                .setConsole(false)
            if (isWindows) {
                builder.setUseWinConPty(true)
                builder.setWindowsAnsiColorEnabled(true)
            }
            val process = try {
                builder.start()
            } catch (e: Exception) {
                hookServer.deleteTempFile(hookSettingsFile)
                currentHookSettingsFile = null
                throw e
            }

            currentProcess = process

            val settingsProvider = ClaudeTerminalSettingsProvider(settings)
            val widget = JBTerminalWidget(project, settingsProvider, this)
            terminalWidget = widget

            widget.terminalPanel.addFocusListener(object : FocusAdapter() {
                override fun focusGained(e: FocusEvent?) {
                    if (!isDisposed) {
                        onFocusGained()
                    }
                }
            })

            val connector = SessionTtyConnector(
                ptyProcess = process,
                command = command,
                onTitleChanged = { newTitle ->
                    if (!isDisposed && oscTitle != newTitle) {
                        oscTitle = newTitle
                        onTitleChanged()
                    }
                },
                onUserInput = { bytes ->
                    if (!isDisposed && stateMachine.onUserInput(bytes)) {
                        onStateChanged()
                    }
                }
            )

            // Forward bare Esc directly to the PTY before IntelliJ's TerminalEscapeKeyListener
            // can intercept it and move focus away to the editor (critical for Claude Code menus like /mcp).
            widget.terminalPanel.addPreKeyEventHandler { keyEvent ->
                if (!isDisposed) {
                    forwardBareEscapeIfNeeded(keyEvent) {
                        AppExecutorUtil.getAppExecutorService().execute {
                            try {
                                connector.write(byteArrayOf(0x1B))
                            } catch (_: Exception) {
                                // Process may have exited concurrently
                            }
                        }
                    }
                }
            }

            widget.start(connector)

            process.onExit().thenAccept { exitedProcess ->
                if (isDisposed) return@thenAccept
                val exitCode = runCatching { exitedProcess.exitValue() }.getOrDefault(-1)
                if (stateMachine.onProcessExited(exitCode, generation)) {
                    onStateChanged()
                }
            }
        }
    }

    fun requestTerminalFocus() {
        val widget = terminalWidget ?: return
        widget.terminalPanel.requestFocusInWindow()
    }

    fun applyLiveTerminalSettings() {
        val widget = terminalWidget ?: return
        try {
            widget.terminalPanel.fontChanged()
            widget.terminalPanel.repaint()
        } catch (e: Exception) {
            logger.debug("Unable to apply live terminal settings", e)
        }
    }

    private fun buildProcessEnvironment(extraEnv: Map<String, String>): Map<String, String> {
        val env = LinkedHashMap<String, String>()
        fun putMerged(map: Map<String, String>) {
            if (!SystemInfo.isWindows) {
                env.putAll(map)
                return
            }
            for ((k, v) in map) {
                val existingKey = env.keys.firstOrNull { it.equals(k, ignoreCase = true) }
                if (existingKey != null && existingKey != k) {
                    env.remove(existingKey)
                }
                env[k] = v
            }
        }
        putMerged(System.getenv())
        try {
            putMerged(EnvironmentUtil.getEnvironmentMap())
        } catch (e: Exception) {
            logger.debug("Falling back to JVM environment map", e)
        }
        if (env.keys.none { it.equals("TERM", ignoreCase = true) }) env["TERM"] = "xterm-256color"
        if (env.keys.none { it.equals("COLORTERM", ignoreCase = true) }) env["COLORTERM"] = "truecolor"
        putMerged(extraEnv)
        return env
    }

    private fun teardownCurrentProcessLocked() {
        val proc = currentProcess
        currentProcess = null
        if (proc != null) {
            terminateProcessTree(proc)
        }

        val widget = terminalWidget
        terminalWidget = null
        if (widget != null) {
            try {
                Disposer.dispose(widget)
            } catch (e: Exception) {
                logger.debug("Error disposing terminal widget", e)
            }
        }

        val hookFile = currentHookSettingsFile
        currentHookSettingsFile = null
        hookServerRef?.deleteTempFile(hookFile)
        baselineDescendantPids.clear()
        trackedBackgroundPids.clear()
        baselineCaptured = false
    }

    /**
     * Captures the PIDs of long-lived helper children (e.g. MCP servers) while the session has no
     * tracked background shell commands, so they are never falsely reported as background work.
     */
    fun captureBaselineDescendants() {
        if (isDisposed || trackedBackgroundPids.isNotEmpty()) return
        val proc = currentProcess ?: return
        if (!proc.isAlive) return
        try {
            val alive = proc.toHandle().descendants().use { stream ->
                stream
                    .filter { it.isAlive }
                    .map { it.pid() }
                    .toList()
            }
            baselineDescendantPids.clear()
            baselineDescendantPids.addAll(alive)
            baselineCaptured = true
        } catch (_: Exception) {
            // Process may have exited concurrently
        }
    }

    /**
     * Scans descendant OS processes of this session's PTY for any surviving non-baseline child
     * processes (background shell commands launched via `run_in_background` or `Ctrl+B`).
     *
     * @return true if the session's background work count changed.
     */
    fun scanBackgroundDescendants(): Boolean {
        if (isDisposed) return false
        val proc = currentProcess ?: return false
        if (!proc.isAlive) {
            trackedBackgroundPids.clear()
            return stateMachine.updateBackgroundProcessCount(0)
        }
        return try {
            val currentAlive = proc.toHandle().descendants().use { stream ->
                stream
                    .filter { it.isAlive }
                    .map { it.pid() }
                    .toList()
                    .toSet()
            }
            // Prune exited PIDs and add any newly surviving non-baseline PIDs
            trackedBackgroundPids.retainAll(currentAlive)
            for (pid in currentAlive) {
                if (!baselineDescendantPids.contains(pid)) {
                    trackedBackgroundPids.add(pid)
                }
            }
            stateMachine.updateBackgroundProcessCount(trackedBackgroundPids.size)
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Polls all live background signals for this session:
     * 1. `~/.claude/sessions/{pid}.json` (Claude Code's native status file: `status = "shell"`, live `name`)
     * 2. Rendered bottom lines of `JBTerminalWidget.terminalTextBuffer` (`1 monitor`, `1 shell`, `2 background tasks`, `1 agent`, `1 cron`)
     * 3. Non-baseline OS child processes under the PTY (catches `run_in_background`, `Ctrl+B`, `! cmd &`)
     */
    fun pollLiveSignals(): Boolean {
        if (isDisposed) return false
        val proc = currentProcess ?: return false
        if (!proc.isAlive) {
            trackedBackgroundPids.clear()
            return stateMachine.updateBackgroundProcessCount(0)
        }

        var changed = false

        // 1. Native ~/.claude/sessions/{pid}.json status & live session name
        val statusFile = ClaudeSessionStatusFileReader.readForPid(proc.pid())
        val sanitizedName = statusFile?.name?.let { OscTitleExtractor.sanitizeTitle(it) }
        if (sanitizedName != null && customName.isNullOrBlank() && oscTitle != sanitizedName) {
            oscTitle = sanitizedName
            changed = true
        }

        // 2. Rendered terminal TUI footer (authoritative live truth for monitors, shells, agents, crons)
        val bottomLines = readTerminalBottomLines(maxLines = 6)
        val footerState = bottomLines?.let { ClaudeTerminalFooterParser.parse(it) }

        // 3. Baseline-filtered OS child processes (catches background shells even if scrolled/hidden)
        if (!baselineCaptured && stateMachine.status == SessionStatus.IDLE && statusFile?.status != "shell" && (footerState == null || footerState.isEmpty)) {
            captureBaselineDescendants()
        } else if (baselineCaptured) {
            if (scanBackgroundDescendants()) {
                changed = true
            }
        }

        if (stateMachine.updateObservedBackgroundState(footerState, statusFile?.status)) {
            changed = true
        }
        return changed
    }

    /**
     * Safely reads the bottom [maxLines] non-blank lines from JediTerm's screen buffer.
     */
    private fun readTerminalBottomLines(maxLines: Int): List<String>? {
        val widget = terminalWidget ?: return null
        val buffer = widget.terminalTextBuffer
        return try {
            buffer.lock()
            try {
                val screenHeight = buffer.screenLinesCount.coerceAtMost(buffer.height)
                if (screenHeight <= 0) return emptyList()
                val collected = ArrayList<String>(maxLines)
                for (row in (screenHeight - 1) downTo 0) {
                    val text = buffer.getLine(row).text.trim()
                    if (text.isNotEmpty()) {
                        collected.add(text)
                        if (collected.size >= maxLines) break
                    }
                }
                collected.reverse()
                collected
            } finally {
                buffer.unlock()
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun terminateProcessTree(process: PtyProcess) {
        try {
            val handle = process.toHandle()
            handle.descendants().use { stream ->
                stream.forEach { descendant ->
                    try { descendant.destroy() } catch (_: Exception) {}
                }
            }
            try { process.destroy() } catch (_: Exception) {}
            if (process.isAlive) {
                com.intellij.util.concurrency.AppExecutorUtil.getAppExecutorService().execute {
                    try {
                        process.waitFor(500, java.util.concurrent.TimeUnit.MILLISECONDS)
                        if (process.isAlive) {
                            handle.descendants().use { stream ->
                                stream.forEach { descendant ->
                                    try { descendant.destroyForcibly() } catch (_: Exception) {}
                                }
                            }
                            try { process.destroyForcibly() } catch (_: Exception) {}
                        }
                    } catch (_: Exception) {
                        try { process.destroyForcibly() } catch (_: Exception) {}
                    }
                }
            }
        } catch (e: Exception) {
            logger.debug("Error terminating Claude process tree", e)
            try { process.destroyForcibly() } catch (_: Exception) {}
        }
    }

    override fun dispose() {
        synchronized(lifecycleLock) {
            if (isDisposed) return
            isDisposed = true
            teardownCurrentProcessLocked()
            hookServerRef = null
        }
    }

    companion object {
        private val CMD_META_CHARS = Regex("[&|<>^%!\"\\r\\n\\u0000]")

        /**
         * Builds the process command array for launching `claude`, guarding Windows `.cmd`/`.bat`
         * wrapper invocations against `cmd.exe /c` shell metacharacter injection (BatBadBut).
         */
        internal fun buildCommandLine(
            executablePath: String,
            hookSettingsFile: Path,
            resumeTargetId: String?,
            sessionId: String,
            extraArgs: List<String>,
            isWindows: Boolean
        ): List<String> {
            val hookPathStr = hookSettingsFile.toAbsolutePath().toString()
            val isCmdWrapper = isWindows &&
                (executablePath.endsWith(".cmd", ignoreCase = true) || executablePath.endsWith(".bat", ignoreCase = true))

            val args = buildList {
                add(executablePath)
                add("--settings")
                add(hookPathStr)
                if (!resumeTargetId.isNullOrBlank()) {
                    add("--resume")
                    add(resumeTargetId)
                } else {
                    add("--session-id")
                    add(sessionId)
                }
                addAll(extraArgs)
            }

            if (isCmdWrapper) {
                for (arg in args) {
                    if (CMD_META_CHARS.containsMatchIn(arg)) {
                        throw IllegalArgumentException(
                            "Unsafe Windows cmd.exe metacharacter detected in launch arguments. " +
                                "Remove shell metacharacters (& | < > ^ % ! \") or install the native claude.exe binary."
                        )
                    }
                }
                return listOf("cmd.exe", "/c") + args
            }
            return args
        }

        /**
         * Intercepts a bare `Esc` `KEY_PRESSED` event before IntelliJ's `TerminalEscapeKeyListener`
         * can consume it to switch focus to the editor, forwarding `0x1B` directly to Claude Code.
         * Modified shortcuts like `Shift+Esc` are left untouched so users can still return focus to the editor.
         */
        internal fun forwardBareEscapeIfNeeded(event: KeyEvent, sendEscape: () -> Unit): Boolean {
            if (event.id == KeyEvent.KEY_PRESSED &&
                event.keyCode == KeyEvent.VK_ESCAPE &&
                event.modifiersEx == 0 &&
                !event.isConsumed
            ) {
                sendEscape()
                event.consume()
                return true
            }
            return false
        }
    }
}
