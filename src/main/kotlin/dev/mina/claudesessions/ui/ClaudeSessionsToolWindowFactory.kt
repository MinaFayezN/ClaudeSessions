/*
 * Copyright (C) 2026 Mina Fayez
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */
package dev.mina.claudesessions.ui

import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.Project
import com.intellij.openapi.wm.ToolWindow
import com.intellij.openapi.wm.ToolWindowFactory
import com.intellij.openapi.wm.ToolWindowManager
import com.intellij.openapi.wm.ex.ToolWindowManagerListener
import com.intellij.ui.content.ContentFactory
import dev.mina.claudesessions.session.ClaudeSessionManager
import dev.mina.claudesessions.settings.ClaudeSessionsSettings
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Registers the "Claude Sessions" tool window and synchronizes visibility changes with
 * [ClaudeSessionManager] so unread-result badges clear accurately and pinned sessions
 * auto-open on launch.
 */
class ClaudeSessionsToolWindowFactory : ToolWindowFactory, DumbAware {

    override fun createToolWindowContent(project: Project, toolWindow: ToolWindow) {
        val panel = ClaudeSessionsPanel(project, toolWindow)
        val content = ContentFactory.getInstance().createContent(panel, "", false)
        content.setDisposer(panel)
        toolWindow.contentManager.addContent(content)

        val sessionManager = ClaudeSessionManager.getInstance(project)
        val autoStartAttempted = AtomicBoolean(false)
        handleVisibilityChange(project, toolWindow, panel, sessionManager, autoStartAttempted)

        val connection = project.messageBus.connect(panel)
        connection.subscribe(
            ToolWindowManagerListener.TOPIC,
            object : ToolWindowManagerListener {
                override fun stateChanged(toolWindowManager: ToolWindowManager) {
                    if (!toolWindow.isDisposed) {
                        handleVisibilityChange(project, toolWindow, panel, sessionManager, autoStartAttempted)
                    }
                }
            }
        )
    }

    private fun handleVisibilityChange(
        project: Project,
        toolWindow: ToolWindow,
        panel: ClaudeSessionsPanel,
        sessionManager: ClaudeSessionManager,
        autoStartAttempted: AtomicBoolean
    ) {
        sessionManager.onToolWindowVisibilityChanged(toolWindow.isVisible)
        if (!toolWindow.isVisible || sessionManager.sessions.isNotEmpty()) return
        if (!ClaudeSessionManager.isProjectTrusted(project)) return

        val restored = sessionManager.restorePinnedSessionsOnStartup()
        if (restored == 0 &&
            ClaudeSessionsSettings.getInstance(project).autoStartFirstSession &&
            autoStartAttempted.compareAndSet(false, true)
        ) {
            panel.startNewSession()
        }
    }

    companion object {
        const val TOOL_WINDOW_ID = "Claude Sessions"

        fun findPanel(toolWindow: ToolWindow): ClaudeSessionsPanel? {
            return toolWindow.contentManager.contents
                .asSequence()
                .map { it.component }
                .filterIsInstance<ClaudeSessionsPanel>()
                .firstOrNull()
        }
    }
}
