/*
 * Copyright (C) 2026 Mina Fayez
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */
package dev.mina.claudesessions.terminal

import com.intellij.openapi.editor.colors.EditorColorsManager
import com.intellij.openapi.editor.colors.EditorFontType
import com.intellij.terminal.JBTerminalSystemSettingsProviderBase
import com.jediterm.terminal.CursorShape
import dev.mina.claudesessions.settings.ClaudeSessionsSettings
import java.awt.Font

/**
 * Terminal settings provider backed by [ClaudeSessionsSettings].
 *
 * Uses the IDE's unscaled console font size by default (avoiding HiDPI double-scaling on Linux
 * Wayland / macOS displays where `JBTerminalSystemSettingsProviderBase.getTerminalFontSize()`
 * can appear oversized) and applies explicit user font-size overrides live.
 */
class ClaudeTerminalSettingsProvider(
    private val settings: ClaudeSessionsSettings
) : JBTerminalSystemSettingsProviderBase() {

    override fun getTerminalFontSize(): Float {
        val override = settings.fontSizeOverride
        if (override > 0) {
            return override.toFloat()
        }
        return try {
            val schemeSize = EditorColorsManager.getInstance().globalScheme.consoleFontSize2D
            if (schemeSize > 0f) schemeSize else DEFAULT_FALLBACK_FONT_SIZE
        } catch (_: Exception) {
            DEFAULT_FALLBACK_FONT_SIZE
        }
    }

    override fun getTerminalFont(): Font {
        val base = try {
            EditorColorsManager.getInstance().globalScheme.getFont(EditorFontType.CONSOLE_PLAIN)
        } catch (_: Exception) {
            super.getTerminalFont()
        }
        return base.deriveFont(getTerminalFontSize())
    }

    override fun getCursorShape(): CursorShape = settings.cursorShape.jeditermShape

    override fun copyOnSelect(): Boolean = settings.copyOnSelection

    override fun audibleBell(): Boolean = settings.audibleBell

    override fun getBufferMaxLinesCount(): Int = settings.scrollbackLines

    override fun scrollToBottomOnTyping(): Boolean = true

    /**
     * Route terminal shortcuts (including bare `Esc`, `Ctrl+C`, `Ctrl+R`, etc.) to Claude Code
     * instead of letting IntelliJ's global keymap intercept them while the terminal has focus.
     */
    override fun overrideIdeShortcuts(): Boolean = true

    companion object {
        private const val DEFAULT_FALLBACK_FONT_SIZE = 13f
    }
}
