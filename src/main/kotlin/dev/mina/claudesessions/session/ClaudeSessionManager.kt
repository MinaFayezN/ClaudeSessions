/*
 * Copyright (C) 2026 Mina Fayez
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */
package dev.mina.claudesessions.session

import com.intellij.ide.trustedProjects.TrustedProjects
import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.Service
import com.intellij.openapi.diagnostic.ControlFlowException
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.util.text.StringUtil
import com.intellij.openapi.wm.WindowManager
import com.intellij.util.concurrency.AppExecutorUtil
import dev.mina.claudesessions.hooks.HookCallbackServer
import dev.mina.claudesessions.model.ClaudeHookEvent
import dev.mina.claudesessions.model.ClaudeHookEventType
import dev.mina.claudesessions.model.SessionStatus
import dev.mina.claudesessions.settings.ClaudeCliLocator
import dev.mina.claudesessions.settings.ClaudeSessionsSettings
import dev.mina.claudesessions.settings.PinMode
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * Project-level coordinator for all active Claude Code terminal sessions.
 *
 * Manages session creation, selection, unread-result clearing, attention prioritization,
 * hook callback routing, opt-in notifications, and deterministic cleanup on project close.
 */
@Service(Service.Level.PROJECT)
class ClaudeSessionManager(private val project: Project) : Disposable {

    interface Listener {
        fun onSessionsChanged()
    }

    sealed class CreateSessionResult {
        data class Created(val session: ClaudeSession) : CreateSessionResult()
        data class CliNotFound(val searchedLocations: List<String>) : CreateSessionResult()
        data class StartFailed(val reason: String) : CreateSessionResult()
    }

    data class AttentionSummary(
        val waitingCount: Int,
        val unreadCount: Int,
        val runningCount: Int,
        val exitedCount: Int,
        val highestPriorityStatus: SessionStatus?,
        val backgroundWorkSessionsCount: Int = 0
    ) {
        val totalAttentionCount: Int
            get() = waitingCount + unreadCount
    }

    private val logger = Logger.getInstance(ClaudeSessionManager::class.java)
    private val sessionsList = CopyOnWriteArrayList<ClaudeSession>()
    private val sessionsMutationLock = Any()
    private val listeners = CopyOnWriteArrayList<Listener>()
    private val sessionCounter = AtomicInteger(0)
    private val startupPinsRestored = AtomicBoolean(false)
    private val hookServerLock = Any()

    @Volatile
    private var hookServer: HookCallbackServer? = null

    @Volatile
    var activeSessionId: String? = null
        private set

    @Volatile
    private var isToolWindowVisible = false

    @Volatile
    private var isDisposed = false

    private val backgroundPollFuture: ScheduledFuture<*> =
        AppExecutorUtil.getAppScheduledExecutorService().scheduleWithFixedDelay(
            { pollBackgroundWorkAcrossSessions() },
            2L,
            2L,
            TimeUnit.SECONDS
        )

    val sessions: List<ClaudeSession>
        get() = sessionsList.toList()

    val activeSession: ClaudeSession?
        get() {
            val id = activeSessionId ?: return null
            return sessionsList.firstOrNull { it.id == id }
        }

    fun addListener(listener: Listener, parentDisposable: Disposable) {
        listeners.add(listener)
        Disposer.register(parentDisposable) {
            listeners.remove(listener)
        }
    }

    fun createSession(
        resumeTargetId: String? = null,
        initialCustomName: String? = null
    ): CreateSessionResult {
        if (isDisposed) return CreateSessionResult.StartFailed("Project is closing")
        if (!isProjectTrusted(project)) {
            return CreateSessionResult.StartFailed(UNTRUSTED_PROJECT_MESSAGE)
        }

        val normalizedResume = if (resumeTargetId != null) {
            ClaudeCliLocator.normalizeResumeId(resumeTargetId)
                ?: return CreateSessionResult.StartFailed("Invalid Claude session ID")
        } else {
            null
        }

        val settings = ClaudeSessionsSettings.getInstance(project)
        val resolution = ClaudeCliLocator.resolve(configuredPath = settings.claudeExecutablePath)
        val executablePath = resolution.executablePath
            ?: return CreateSessionResult.CliNotFound(resolution.searchedLocations)

        val workingDir = resolveWorkingDirectory(settings)
            ?: return CreateSessionResult.StartFailed("Unable to determine a valid working directory")
        val extraArgs = ClaudeCliLocator.parseCommandArguments(settings.extraArguments)
        val extraEnv = ClaudeSessionsSettings.parseEnvironmentVariables(settings.environmentVariables)
        val server = getOrCreateHookServer()

        val defaultTitle = if (normalizedResume != null) {
            val shortId = if (normalizedResume.length > 14) {
                normalizedResume.substring(0, 13) + "…"
            } else {
                normalizedResume
            }
            "Resume: $shortId"
        } else {
            val number = sessionCounter.incrementAndGet()
            "Session $number"
        }

        val session = ClaudeSession(
            project = project,
            defaultName = defaultTitle,
            resumeTargetId = normalizedResume
        ).apply {
            if (!initialCustomName.isNullOrBlank()) {
                setCustomName(initialCustomName)
            }
        }

        return try {
            session.startProcess(
                workingDirectory = workingDir,
                executablePath = executablePath,
                extraArgs = extraArgs,
                extraEnv = extraEnv,
                settings = settings,
                hookServer = server,
                generation = session.stateMachine.generation,
                onStateChanged = { notifyListenersOnEdt() },
                onTitleChanged = { notifyListenersOnEdt() },
                onFocusGained = { onTerminalFocusGained(session.id) }
            )
            val added = synchronized(sessionsMutationLock) {
                if (isDisposed) {
                    false
                } else {
                    sessionsList.add(session)
                    activeSessionId = session.id
                    true
                }
            }
            if (!added) {
                Disposer.dispose(session)
                return CreateSessionResult.StartFailed("Project is closing")
            }
            notifyListenersOnEdt()
            CreateSessionResult.Created(session)
        } catch (e: Exception) {
            logger.warn("Failed to start Claude Code session", e)
            Disposer.dispose(session)
            CreateSessionResult.StartFailed(e.message ?: "Unable to launch Claude Code process")
        }
    }

    /**
     * Registers a pre-built [ClaudeSession] (used by automated UI/platform tests to exercise
     * switching, state transitions, and rendering deterministically without spawning an OS process).
     */
    internal fun registerTestSession(session: ClaudeSession, select: Boolean = true) {
        sessionsList.add(session)
        if (select || activeSessionId == null) {
            activeSessionId = session.id
        }
        notifyListenersOnEdt()
    }

    fun restartSession(sessionId: String): CreateSessionResult {
        if (isDisposed) return CreateSessionResult.StartFailed("Project is closing")
        if (!isProjectTrusted(project)) {
            return CreateSessionResult.StartFailed(UNTRUSTED_PROJECT_MESSAGE)
        }
        val session = sessionsList.firstOrNull { it.id == sessionId }
            ?: return CreateSessionResult.StartFailed("Session not found")

        val settings = ClaudeSessionsSettings.getInstance(project)
        val resolution = ClaudeCliLocator.resolve(configuredPath = settings.claudeExecutablePath)
        val executablePath = resolution.executablePath
            ?: return CreateSessionResult.CliNotFound(resolution.searchedLocations)

        val workingDir = resolveWorkingDirectory(settings)
            ?: return CreateSessionResult.StartFailed("Unable to determine a valid working directory")
        val extraArgs = ClaudeCliLocator.parseCommandArguments(settings.extraArguments)
        val extraEnv = ClaudeSessionsSettings.parseEnvironmentVariables(settings.environmentVariables)
        val server = getOrCreateHookServer()
        val nextGeneration = session.stateMachine.resetForRestart()

        return try {
            session.startProcess(
                workingDirectory = workingDir,
                executablePath = executablePath,
                extraArgs = extraArgs,
                extraEnv = extraEnv,
                settings = settings,
                hookServer = server,
                generation = nextGeneration,
                onStateChanged = { notifyListenersOnEdt() },
                onTitleChanged = { notifyListenersOnEdt() },
                onFocusGained = { onTerminalFocusGained(session.id) }
            )
            activeSessionId = session.id
            notifyListenersOnEdt()
            CreateSessionResult.Created(session)
        } catch (e: Exception) {
            logger.warn("Failed to restart Claude Code session", e)
            session.stateMachine.onProcessExited(-1, nextGeneration)
            notifyListenersOnEdt()
            CreateSessionResult.StartFailed(e.message ?: "Unable to restart Claude Code process")
        }
    }

    fun selectSession(sessionId: String) {
        val target = sessionsList.firstOrNull { it.id == sessionId } ?: return
        activeSessionId = sessionId
        target.stateMachine.markViewed()
        notifyListenersOnEdt()
    }

    fun closeSession(sessionId: String) {
        val removed = synchronized(sessionsMutationLock) {
            val idx = sessionsList.indexOfFirst { it.id == sessionId }
            if (idx < 0) return
            val item = sessionsList.removeAt(idx)
            if (activeSessionId == sessionId) {
                val replacement = sessionsList.getOrNull(idx)
                    ?: sessionsList.getOrNull(idx - 1)
                activeSessionId = replacement?.id
                replacement?.stateMachine?.markViewed()
            }
            item
        }

        ClaudeSessionsSettings.getInstance(project).recordClosedSession(
            claudeSessionId = removed.claudeConversationId,
            title = removed.customName ?: ""
        )
        Disposer.dispose(removed)
        notifyListenersOnEdt()
    }

    fun closeExitedSessions() {
        closeMatchingSessions { it.status == SessionStatus.EXITED }
    }

    fun closeIdleSessions() {
        closeMatchingSessions { it.status == SessionStatus.IDLE }
    }

    private fun closeMatchingSessions(predicate: (ClaudeSession) -> Boolean) {
        val removed = synchronized(sessionsMutationLock) {
            val toRemove = sessionsList.filter(predicate)
            if (toRemove.isEmpty()) return
            sessionsList.removeAll(toRemove.toSet())
            if (activeSessionId != null && sessionsList.none { it.id == activeSessionId }) {
                val replacement = sessionsList.lastOrNull()
                activeSessionId = replacement?.id
                replacement?.stateMachine?.markViewed()
            }
            toRemove
        }
        val settings = ClaudeSessionsSettings.getInstance(project)
        val baseTime = System.currentTimeMillis()
        removed.forEachIndexed { idx, item ->
            settings.recordClosedSession(
                claudeSessionId = item.claudeConversationId,
                title = item.customName ?: "",
                closedAtEpochMs = baseTime + idx
            )
            Disposer.dispose(item)
        }
        notifyListenersOnEdt()
    }

    fun renameSession(sessionId: String, newName: String?) {
        val target = sessionsList.firstOrNull { it.id == sessionId } ?: return
        target.setCustomName(newName)
        val settings = ClaudeSessionsSettings.getInstance(project)
        val currentPin = settings.pinModeFor(target.claudeConversationId)
        if (currentPin != null) {
            settings.setPin(target.claudeConversationId, target.displayTitle, currentPin)
        }
        notifyListenersOnEdt()
    }

    fun pinSession(sessionId: String, mode: PinMode) {
        val target = sessionsList.firstOrNull { it.id == sessionId } ?: return
        ClaudeSessionsSettings.getInstance(project)
            .setPin(target.claudeConversationId, target.displayTitle, mode)
        notifyListenersOnEdt()
    }

    fun unpinSession(sessionId: String) {
        val target = sessionsList.firstOrNull { it.id == sessionId } ?: return
        ClaudeSessionsSettings.getInstance(project).unpin(target.claudeConversationId)
        notifyListenersOnEdt()
    }

    fun pinModeFor(session: ClaudeSession): PinMode? {
        return ClaudeSessionsSettings.getInstance(project).pinModeFor(session.claudeConversationId)
    }

    /**
     * Auto-opens all pinned sessions once per project launch. [PinMode.ONCE] pins are removed
     * immediately upon opening; [PinMode.PERMANENT] pins remain saved for future launches.
     */
    fun restorePinnedSessionsOnStartup(): Int {
        if (isDisposed || !isProjectTrusted(project)) return 0
        if (!startupPinsRestored.compareAndSet(false, true)) return 0
        val settings = ClaudeSessionsSettings.getInstance(project)
        val pinned = settings.consumePinnedSessionsForStartup()
        if (pinned.isEmpty()) return 0

        var opened = 0
        for (entry in pinned) {
            val result = createSession(
                resumeTargetId = entry.sessionId,
                initialCustomName = entry.title.takeIf { it.isNotBlank() }
            )
            if (result is CreateSessionResult.Created) {
                opened++
            }
        }
        return opened
    }

    fun notifySettingsChanged() {
        val app = ApplicationManager.getApplication()
        if (app == null || app.isDispatchThread) {
            sessionsList.forEach { it.applyLiveTerminalSettings() }
        } else {
            app.invokeLater {
                if (!isDisposed) {
                    sessionsList.forEach { it.applyLiveTerminalSettings() }
                }
            }
        }
        notifyListenersOnEdt()
    }

    fun onToolWindowVisibilityChanged(visible: Boolean) {
        isToolWindowVisible = visible
        if (visible && isIdeFrameActive()) {
            val current = activeSession
            if (current != null && current.stateMachine.markViewed()) {
                notifyListenersOnEdt()
            }
        }
    }

    fun onTerminalFocusGained(sessionId: String) {
        val target = sessionsList.firstOrNull { it.id == sessionId } ?: return
        if (target.stateMachine.markViewed()) {
            notifyListenersOnEdt()
        }
    }

    /**
     * Picks the next session requiring attention, prioritizing [SessionStatus.WAITING_FOR_ACTION]
     * over [SessionStatus.UNREAD_RESULT] and cycling smoothly after the active session.
     */
    fun nextAttentionSession(): ClaudeSession? {
        return nextSessionWithStatus(SessionStatus.WAITING_FOR_ACTION)
            ?: nextSessionWithStatus(SessionStatus.UNREAD_RESULT)
    }

    /**
     * Picks the next session in [targetStatus], cycling cleanly after the active session.
     */
    fun nextSessionWithStatus(targetStatus: SessionStatus): ClaudeSession? {
        val snapshot = sessionsList.toList()
        if (snapshot.isEmpty()) return null

        val activeIdx = snapshot.indexOfFirst { it.id == activeSessionId }
        val ordered = if (activeIdx >= 0) {
            snapshot.drop(activeIdx + 1) + snapshot.take(activeIdx + 1)
        } else {
            snapshot
        }

        return ordered.firstOrNull { it.status == targetStatus }
    }

    fun attentionSummary(): AttentionSummary {
        var waiting = 0
        var unread = 0
        var running = 0
        var exited = 0
        var backgroundSessions = 0
        var highest: SessionStatus? = null

        for (session in sessionsList) {
            val snap = session.stateMachine.snapshot()
            val st = snap.status
            when (st) {
                SessionStatus.WAITING_FOR_ACTION -> waiting++
                SessionStatus.UNREAD_RESULT -> unread++
                SessionStatus.RUNNING -> running++
                SessionStatus.EXITED -> exited++
                SessionStatus.IDLE -> Unit
            }
            if (snap.hasBackgroundWork) {
                backgroundSessions++
            }
            if (highest == null || st.attentionPriority > highest.attentionPriority) {
                highest = st
            }
        }

        return AttentionSummary(
            waitingCount = waiting,
            unreadCount = unread,
            runningCount = running,
            exitedCount = exited,
            highestPriorityStatus = highest,
            backgroundWorkSessionsCount = backgroundSessions
        )
    }

    internal fun dispatchHookEventForTesting(event: ClaudeHookEvent) {
        handleHookEvent(event)
    }

    private fun handleHookEvent(event: ClaudeHookEvent) {
        if (isDisposed) return
        val session = sessionsList.firstOrNull { it.id == event.sessionId } ?: return
        val previousStatus = session.status
        val viewed = isSessionCurrentlyViewed(session.id)

        // Capture idle helper PIDs (e.g. MCP servers) right before a tool executes so only genuine
        // background shell commands are tracked after PostToolUse / Stop.
        if (event.type == ClaudeHookEventType.PRE_TOOL_USE) {
            session.captureBaselineDescendants()
        }

        var changed = session.stateMachine.onHookEvent(event, viewed)
        val shouldScanChildren = event.type == ClaudeHookEventType.STOP ||
            (event.type == ClaudeHookEventType.POST_TOOL_USE && (
                event.isBackground ||
                    event.detail.equals("Monitor", ignoreCase = true) ||
                    event.detail.equals("Bash", ignoreCase = true) ||
                    event.detail.equals("TaskStop", ignoreCase = true)
                )) ||
            (event.type == ClaudeHookEventType.NOTIFICATION && event.notificationType.equals("idle_prompt", ignoreCase = true))
        if (shouldScanChildren) {
            if (session.scanBackgroundDescendants()) {
                changed = true
            }
        }

        if (changed) {
            val newStatus = session.status
            if (!viewed && newStatus != previousStatus && newStatus.needsAttention) {
                maybeShowAttentionNotification(session, newStatus)
            }
            notifyListenersOnEdt()
        }
    }

    private fun pollBackgroundWorkAcrossSessions() {
        if (isDisposed) return
        try {
            var anyChanged = false
            for (session in sessionsList) {
                try {
                    if (session.pollLiveSignals()) {
                        anyChanged = true
                    }
                } catch (t: Throwable) {
                    if (t is ControlFlowException) throw t
                    logger.debug("Error polling live signals for session ${session.id}", t)
                }
            }
            if (anyChanged && !isDisposed) {
                notifyListenersOnEdt()
            }
        } catch (t: Throwable) {
            if (t is ControlFlowException) throw t
            logger.debug("Error during background session poll", t)
        }
    }

    private fun maybeShowAttentionNotification(session: ClaudeSession, status: SessionStatus) {
        val settings = ClaudeSessionsSettings.getInstance(project)
        if (!settings.notifyOnAttention) return

        val app = ApplicationManager.getApplication() ?: return
        val content = formatNotificationContent(session.displayTitle, session.stateMachine.statusDetail)
        app.invokeLater {
            if (isDisposed || project.isDisposed) return@invokeLater
            try {
                val group = NotificationGroupManager.getInstance().getNotificationGroup(NOTIFICATION_GROUP_ID)
                val title = when (status) {
                    SessionStatus.WAITING_FOR_ACTION -> "Claude needs your action"
                    SessionStatus.UNREAD_RESULT -> "Claude result ready"
                    else -> return@invokeLater
                }
                group.createNotification(title, content, NotificationType.INFORMATION)
                    .notify(project)
            } catch (e: Exception) {
                logger.debug("Unable to show attention notification", e)
            }
        }
    }

    private fun isSessionCurrentlyViewed(sessionId: String): Boolean {
        return activeSessionId == sessionId && isToolWindowVisible && isIdeFrameActive()
    }

    private fun isIdeFrameActive(): Boolean {
        return try {
            WindowManager.getInstance().getFrame(project)?.isActive ?: false
        } catch (_: Exception) {
            false
        }
    }

    private fun getOrCreateHookServer(): HookCallbackServer {
        if (isDisposed) throw IllegalStateException("Project is closing")
        hookServer?.let { return it }
        synchronized(hookServerLock) {
            if (isDisposed) throw IllegalStateException("Project is closing")
            hookServer?.let { return it }
            val created = HookCallbackServer { event -> handleHookEvent(event) }
            hookServer = created
            return created
        }
    }

    private fun resolveWorkingDirectory(settings: ClaudeSessionsSettings): Path? {
        val userHome = System.getProperty("user.home", "")
        val configured = settings.workingDirectory.trim()
        if (configured.isNotEmpty()) {
            val expanded = ClaudeCliLocator.expandTilde(configured, userHome)
            val path = runCatching { Path.of(expanded) }.getOrNull()
            if (path != null && path.isAbsolute && Files.isDirectory(path)) {
                return path
            }
        }
        val basePath = project.basePath
        if (!basePath.isNullOrBlank()) {
            val path = runCatching { Path.of(basePath) }.getOrNull()
            if (path != null && Files.isDirectory(path)) {
                return path
            }
        }
        if (userHome.isNotBlank()) {
            val homePath = runCatching { Path.of(userHome) }.getOrNull()
            if (homePath != null && Files.isDirectory(homePath)) {
                return homePath
            }
        }
        return null
    }

    private fun notifyListenersOnEdt() {
        if (isDisposed) return
        val app = ApplicationManager.getApplication()
        if (app == null || app.isDispatchThread) {
            fireListeners()
        } else {
            app.invokeLater {
                if (!isDisposed) {
                    fireListeners()
                }
            }
        }
    }

    private fun fireListeners() {
        for (listener in listeners) {
            try {
                listener.onSessionsChanged()
            } catch (e: Throwable) {
                logger.warn("Error notifying ClaudeSessionManager listener", e)
            }
        }
    }

    override fun dispose() {
        val toDispose = synchronized(sessionsMutationLock) {
            isDisposed = true
            backgroundPollFuture.cancel(false)
            listeners.clear()
            val copy = sessionsList.toList()
            sessionsList.clear()
            activeSessionId = null
            copy
        }
        toDispose.forEach { session ->
            try { Disposer.dispose(session) } catch (_: Exception) {}
        }
        synchronized(hookServerLock) {
            hookServer?.let {
                try { Disposer.dispose(it) } catch (_: Exception) {}
            }
            hookServer = null
        }
    }

    companion object {
        const val NOTIFICATION_GROUP_ID = "Claude Sessions"
        const val UNTRUSTED_PROJECT_MESSAGE =
            "Project is not trusted. Trust this project in IntelliJ IDEA to start Claude Code sessions."

        fun getInstance(project: Project): ClaudeSessionManager =
            project.getService(ClaudeSessionManager::class.java)

        fun isProjectTrusted(project: Project): Boolean =
            TrustedProjects.isProjectTrusted(project)

        internal fun formatNotificationContent(sessionTitle: String, statusDetail: String?): String {
            val escapedTitle = StringUtil.escapeXmlEntities(sessionTitle)
            val escapedDetail = statusDetail?.takeIf { it.isNotBlank() }
                ?.let { " — ${StringUtil.escapeXmlEntities(it)}" }
                ?: ""
            return "$escapedTitle$escapedDetail"
        }
    }
}
