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
import dev.mina.claudesessions.ui.ClaudeSessionsToolWindowFactory

/**
 * Toolbar and Tools-menu action that opens the "Claude Sessions" tool window and immediately
 * starts a fresh Claude Code terminal session in the current project.
 */
class NewClaudeSessionAction : DumbAwareAction() {

    override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.BGT

    override fun update(e: AnActionEvent) {
        e.presentation.isEnabledAndVisible = e.project != null
    }

    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        val toolWindow = ToolWindowManager.getInstance(project)
            .getToolWindow(ClaudeSessionsToolWindowFactory.TOOL_WINDOW_ID)
            ?: return

        toolWindow.activate({
            val panel = ClaudeSessionsToolWindowFactory.findPanel(toolWindow)
            panel?.startNewSession()
        }, true, true)
    }
}
