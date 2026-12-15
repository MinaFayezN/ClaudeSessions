/*
 * Copyright (C) 2026 Mina Fayez
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */
package dev.mina.claudesessions.actions

import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.wm.ToolWindowManager
import dev.mina.claudesessions.session.ClaudeSessionManager
import dev.mina.claudesessions.ui.ClaudeSessionsToolWindowFactory

/**
 * Focuses the next Claude session that is waiting for user action or has an unread result.
 */
class JumpToAttentionSessionAction : DumbAwareAction() {

    override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.BGT

    override fun update(e: AnActionEvent) {
        val project = e.project
        if (project == null) {
            e.presentation.isEnabledAndVisible = false
            return
        }
        e.presentation.isVisible = true
        val summary = ClaudeSessionManager.getInstance(project).attentionSummary()
        e.presentation.isEnabled = summary.totalAttentionCount > 0
    }

    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        val toolWindow = ToolWindowManager.getInstance(project)
            .getToolWindow(ClaudeSessionsToolWindowFactory.TOOL_WINDOW_ID)
            ?: return

        toolWindow.activate({
            val panel = ClaudeSessionsToolWindowFactory.findPanel(toolWindow)
            panel?.jumpToNextAttention()
        }, true, true)
    }
}
