/*
 * Copyright (C) 2026 Mina Fayez
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */
package dev.mina.claudesessions.ui

import com.intellij.openapi.util.IconLoader
import com.intellij.ui.JBColor
import dev.mina.claudesessions.model.SessionStatus
import java.awt.BasicStroke
import java.awt.Color
import java.awt.Component
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.RenderingHints
import javax.swing.Icon
import kotlin.math.sin

object SessionStatusStyle {

    val BASE_TOOL_WINDOW_ICON: Icon =
        IconLoader.getIcon("/icons/claudeToolWindow.svg", SessionStatusStyle::class.java)
    val WAITING_TOOL_WINDOW_ICON: Icon =
        IconLoader.getIcon("/icons/claudeToolWindow_waiting.svg", SessionStatusStyle::class.java)
    val UNREAD_TOOL_WINDOW_ICON: Icon =
        IconLoader.getIcon("/icons/claudeToolWindow_unread.svg", SessionStatusStyle::class.java)
    val RUNNING_TOOL_WINDOW_ICON: Icon =
        IconLoader.getIcon("/icons/claudeToolWindow_running.svg", SessionStatusStyle::class.java)

    val WAITING_COLOR: Color = JBColor(Color(0xD97706), Color(0xF2A93B))
    val UNREAD_COLOR: Color = JBColor(Color(0x2E8540), Color(0x57AB5A))
    val RUNNING_COLOR: Color = JBColor(Color(0x3574F0), Color(0x548AF7))
    val IDLE_COLOR: Color = JBColor.namedColor(
        "Label.disabledForeground",
        JBColor(Color(0x8C919B), Color(0x6F737A))
    )
    val EXITED_OK_COLOR: Color = JBColor(Color(0x9AA0A8), Color(0x5C6068))
    val EXITED_ERROR_COLOR: Color = JBColor(Color(0xC93C37), Color(0xE06C75))

    val WAITING_BORDER_COLOR: Color = JBColor(Color(0xE8A848), Color(0xB87D28))
    val UNREAD_BORDER_COLOR: Color = JBColor(Color(0x4FA862), Color(0x3C7A47))
    val ACTIVE_ACCENT_BAR_COLOR: Color = JBColor.namedColor(
        "TabbedPane.underlineColor",
        JBColor(Color(0x3574F0), Color(0x548AF7))
    )

    val HEADER_SURFACE_BG: Color = JBColor.namedColor(
        "ToolWindow.Header.background",
        JBColor(Color(0xF2F3F5), Color(0x232529))
    )
    val PILL_SELECTED_BG: Color = JBColor.namedColor(
        "ToolWindow.HeaderTab.selectedBackground",
        JBColor(Color(0xFFFFFF), Color(0x323640))
    )
    val PILL_HOVER_BG: Color = JBColor.namedColor(
        "ToolWindow.HeaderTab.hoverBackground",
        JBColor(Color(0xE9ECF2), Color(0x2B2F37))
    )
    val PILL_IDLE_BG: Color = JBColor.namedColor(
        "Panel.background",
        JBColor(Color(0xF7F8FA), Color(0x27292E))
    )
    val ACTION_BUTTON_BG: Color = JBColor(Color(0xF7F8FA), Color(0x27292E))
    val ACTION_BUTTON_HOVER_BG: Color = JBColor(Color(0xE9ECF2), Color(0x2E323B))
    val OUTLINE_COLOR: Color = JBColor(Color(0xD3D5DB), Color(0x393B40))
    val PRIMARY_BUTTON_BG: Color = JBColor(Color(0x3574F0), Color(0x3574F0))
    val PRIMARY_BUTTON_HOVER_BG: Color = JBColor(Color(0x3068D8), Color(0x4682F5))
    val CLOSE_HOVER_BG: Color = JBColor(Color(0, 0, 0, 26), Color(255, 255, 255, 32))
    val TOGGLE_OFF_TRACK: Color = JBColor(Color(0xC9CED8), Color(0x4A4E58))
    val TOGGLE_THUMB: Color = JBColor(Color(0xFFFFFF), Color(0xF5F7FA))
    val PIN_ONCE_COLOR: Color = JBColor(Color(0xD97706), Color(0xF2A93B))
    val PIN_PERMANENT_COLOR: Color = JBColor(Color(0x3574F0), Color(0x548AF7))

    fun colorFor(status: SessionStatus, exitCode: Int? = null): Color = when (status) {
        SessionStatus.WAITING_FOR_ACTION -> WAITING_COLOR
        SessionStatus.UNREAD_RESULT -> UNREAD_COLOR
        SessionStatus.RUNNING -> RUNNING_COLOR
        SessionStatus.IDLE -> IDLE_COLOR
        SessionStatus.EXITED -> if (exitCode != null && exitCode != 0) EXITED_ERROR_COLOR else EXITED_OK_COLOR
    }

    fun tintedBackgroundFor(status: SessionStatus): Color? {
        val base = when (status) {
            SessionStatus.WAITING_FOR_ACTION -> WAITING_COLOR
            SessionStatus.UNREAD_RESULT -> UNREAD_COLOR
            else -> return null
        }
        return Color(base.red, base.green, base.blue, 24)
    }

    fun badgeIconFor(highestStatus: SessionStatus?, enabled: Boolean = true): Icon {
        if (!enabled || highestStatus == null) {
            return BASE_TOOL_WINDOW_ICON
        }
        return when (highestStatus) {
            SessionStatus.WAITING_FOR_ACTION -> WAITING_TOOL_WINDOW_ICON
            SessionStatus.UNREAD_RESULT -> UNREAD_TOOL_WINDOW_ICON
            SessionStatus.RUNNING -> RUNNING_TOOL_WINDOW_ICON
            SessionStatus.IDLE, SessionStatus.EXITED -> BASE_TOOL_WINDOW_ICON
        }
    }

    fun formatElapsed(sinceEpochMs: Long, nowEpochMs: Long = System.currentTimeMillis()): String {
        val seconds = ((nowEpochMs - sinceEpochMs) / 1000L).coerceAtLeast(0L)
        return when {
            seconds < 5L -> "now"
            seconds < 60L -> "${seconds}s"
            seconds < 3600L -> "${seconds / 60L}m"
            else -> "${seconds / 3600L}h ${(seconds % 3600L) / 60L}m"
        }
    }
}

/**
 * Crisp 16x16 anti-aliased status circle rendered inside session cards and popup switchers.
 * Larger and higher-clarity than a tiny 10px dot so status reads at a glance.
 */
class StatusDotIcon(
    private val status: SessionStatus,
    private val exitCode: Int? = null,
    private val pulsePhase: Double = 0.0,
    private val sizePx: Int = 16
) : Icon {

    override fun getIconWidth(): Int = sizePx
    override fun getIconHeight(): Int = sizePx

    override fun paintIcon(c: Component?, g: Graphics, x: Int, y: Int) {
        val g2 = g.create() as Graphics2D
        try {
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            val baseColor = SessionStatusStyle.colorFor(status, exitCode)
            val innerSize = (sizePx * 0.625).toInt().coerceAtLeast(8)
            val inset = (sizePx - innerSize) / 2

            when (status) {
                SessionStatus.RUNNING -> {
                    val alpha = (0.22 + 0.42 * (0.5 + 0.5 * sin(pulsePhase))).toFloat()
                    g2.color = Color(baseColor.red, baseColor.green, baseColor.blue, (alpha * 255).toInt())
                    g2.fillOval(x, y, sizePx, sizePx)
                    g2.color = baseColor
                    g2.fillOval(x + inset, y + inset, innerSize, innerSize)
                }

                SessionStatus.WAITING_FOR_ACTION -> {
                    g2.color = Color(baseColor.red, baseColor.green, baseColor.blue, 78)
                    g2.fillOval(x, y, sizePx, sizePx)
                    g2.color = baseColor
                    g2.fillOval(x + inset, y + inset, innerSize, innerSize)
                }

                SessionStatus.UNREAD_RESULT -> {
                    g2.color = Color(baseColor.red, baseColor.green, baseColor.blue, 64)
                    g2.fillOval(x, y, sizePx, sizePx)
                    g2.color = baseColor
                    g2.fillOval(x + inset, y + inset, innerSize, innerSize)
                }

                SessionStatus.IDLE -> {
                    g2.color = baseColor
                    g2.fillOval(x + inset, y + inset, innerSize, innerSize)
                }

                SessionStatus.EXITED -> {
                    g2.color = baseColor
                    g2.stroke = BasicStroke(1.8f)
                    g2.drawOval(x + inset, y + inset, innerSize, innerSize)
                }
            }
        } finally {
            g2.dispose()
        }
    }
}
