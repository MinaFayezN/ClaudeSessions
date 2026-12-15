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
import dev.mina.claudesessions.settings.PinMode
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

    // Semantic status colors (WCAG-AA calibrated for both Light and Dark IDE themes)
    val WAITING_COLOR: Color = JBColor(Color(0xB45309), Color(0xF2A93B))
    val UNREAD_COLOR: Color = JBColor(Color(0x1E7E34), Color(0x57AB5A))
    val RUNNING_COLOR: Color = JBColor(Color(0x2563EB), Color(0x548AF7))
    val IDLE_COLOR: Color = JBColor(Color(0x7C8594), Color(0x6F737A))
    val EXITED_OK_COLOR: Color = JBColor(Color(0x8A93A2), Color(0x5C6068))
    val EXITED_ERROR_COLOR: Color = JBColor(Color(0xC93C37), Color(0xE06C75))

    val WAITING_BORDER_COLOR: Color = JBColor(Color(0xD97706), Color(0xB87D28))
    val UNREAD_BORDER_COLOR: Color = JBColor(Color(0x2E8540), Color(0x3C7A47))
    val ACTIVE_ACCENT_BAR_COLOR: Color = JBColor.namedColor(
        "TabbedPane.underlineColor",
        JBColor(Color(0x2563EB), Color(0x548AF7))
    )

    // Dynamic text tokens (never freeze UIUtil snapshots at construction time)
    val TEXT_PRIMARY: Color = JBColor.namedColor(
        "Label.foreground",
        JBColor(Color(0x1D2129), Color(0xDFE1E5))
    )
    val TEXT_SECONDARY: Color = JBColor.namedColor(
        "Label.infoForeground",
        JBColor(Color(0x5A6270), Color(0x8C919B))
    )

    // Surface & card tokens calibrated for both Light and Dark IDE themes
    val SURFACE_PANEL_BG: Color = JBColor.namedColor(
        "Panel.background",
        JBColor(Color(0xF7F8FA), Color(0x1E1F22))
    )
    val HEADER_SURFACE_BG: Color = JBColor(Color(0xF0F2F6), Color(0x23252A))
    val PILL_SELECTED_BG: Color = JBColor(Color(0xFFFFFF), Color(0x353944))
    val PILL_HOVER_BG: Color = JBColor(Color(0xE8EEF8), Color(0x30343E))
    val PILL_IDLE_BG: Color = JBColor(Color(0xFFFFFF), Color(0x2A2C32))
    val CARD_BORDER: Color = JBColor(Color(0xD4D8E1), Color(0x3B3E47))
    val CARD_ACTIVE_BORDER: Color = JBColor(Color(0xA4B5D6), Color(0x4E5566))
    val DIVIDER_COLOR: Color = JBColor(Color(0xD5D9E2), Color(0x393B40))

    val ACTION_BUTTON_BG: Color = JBColor(Color(0xFFFFFF), Color(0x2A2C32))
    val ACTION_BUTTON_HOVER_BG: Color = JBColor(Color(0xE8EEF8), Color(0x353944))
    val OUTLINE_COLOR: Color = JBColor(Color(0xCFD5E0), Color(0x434650))
    val PRIMARY_BUTTON_BG: Color = JBColor(Color(0x2563EB), Color(0x3574F0))
    val PRIMARY_BUTTON_HOVER_BG: Color = JBColor(Color(0x1D4ED8), Color(0x4682F5))
    val CLOSE_HOVER_BG: Color = JBColor(Color(0, 0, 0, 24), Color(255, 255, 255, 34))
    val TOGGLE_OFF_TRACK: Color = JBColor(Color(0xC2C8D4), Color(0x4A4E58))
    val TOGGLE_THUMB: Color = JBColor(Color(0xFFFFFF), Color(0xF5F7FA))

    // Pin badge tokens (Once = warm amber, Forever = crisp blue)
    val PIN_ONCE_COLOR: Color = JBColor(Color(0xB45309), Color(0xF2A93B))
    val PIN_ONCE_BG: Color = JBColor(Color(0xB4, 0x53, 0x09, 26), Color(0xF2, 0xA9, 0x3B, 38))
    val PIN_ONCE_BORDER: Color = JBColor(Color(0xD9, 0x77, 0x06, 130), Color(0xF2, 0xA9, 0x3B, 140))

    val PIN_PERMANENT_COLOR: Color = JBColor(Color(0x2563EB), Color(0x548AF7))
    val PIN_PERMANENT_BG: Color = JBColor(Color(0x25, 0x63, 0xEB, 24), Color(0x54, 0x8A, 0xF7, 38))
    val PIN_PERMANENT_BORDER: Color = JBColor(Color(0x25, 0x63, 0xEB, 120), Color(0x54, 0x8A, 0xF7, 140))

    // Dropdown row selection / active badge tokens
    val ACTIVE_TAG_BG: Color = JBColor(Color(0x25, 0x63, 0xEB, 24), Color(0x54, 0x8A, 0xF7, 42))
    val ACTIVE_TAG_FG: Color = JBColor(Color(0x1D4ED8), Color(0x7AA6FF))

    fun pinColorFor(mode: PinMode): Color = when (mode) {
        PinMode.ONCE -> PIN_ONCE_COLOR
        PinMode.PERMANENT -> PIN_PERMANENT_COLOR
    }

    fun pinBackgroundFor(mode: PinMode): Color = when (mode) {
        PinMode.ONCE -> PIN_ONCE_BG
        PinMode.PERMANENT -> PIN_PERMANENT_BG
    }

    fun pinBorderFor(mode: PinMode): Color = when (mode) {
        PinMode.ONCE -> PIN_ONCE_BORDER
        PinMode.PERMANENT -> PIN_PERMANENT_BORDER
    }

    fun pinShortLabel(mode: PinMode): String = when (mode) {
        PinMode.ONCE -> "1×"
        PinMode.PERMANENT -> "∞"
    }

    fun pinDescription(mode: PinMode): String = when (mode) {
        PinMode.ONCE -> "Pinned for next launch (one-time)"
        PinMode.PERMANENT -> "Pinned permanently (opens on every launch)"
    }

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
        val alpha = if (JBColor.isBright()) 22 else 26
        return Color(base.red, base.green, base.blue, alpha)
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
                    g2.color = Color(baseColor.red, baseColor.green, baseColor.blue, 74)
                    g2.fillOval(x, y, sizePx, sizePx)
                    g2.color = baseColor
                    g2.fillOval(x + inset, y + inset, innerSize, innerSize)
                }

                SessionStatus.UNREAD_RESULT -> {
                    g2.color = Color(baseColor.red, baseColor.green, baseColor.blue, 60)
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
