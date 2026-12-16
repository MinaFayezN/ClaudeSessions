/*
 * Copyright (C) 2026 Mina Fayez
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */
package dev.mina.claudesessions.settings

import dev.mina.claudesessions.ui.SessionStatusStyle
import org.junit.Assert.assertEquals
import org.junit.Test

class ClaudeSessionsSettingsTest {

    @Test
    fun parsesEnvironmentVariablesFromNewlinesAndSemicolons() {
        val raw = """
            # Comment line
            ANTHROPIC_LOG=debug
            FOO=bar=baz; NODE_OPTIONS=--max-old-space-size=4096

            INVALID_LINE
            EMPTY_VAL=
        """.trimIndent()

        val parsed = ClaudeSessionsSettings.parseEnvironmentVariables(raw)
        assertEquals(
            mapOf(
                "ANTHROPIC_LOG" to "debug",
                "FOO" to "bar=baz",
                "NODE_OPTIONS" to "--max-old-space-size=4096",
                "EMPTY_VAL" to ""
            ),
            parsed
        )
    }

    @Test
    fun clampsFontSizeAndScrollbackBounds() {
        assertEquals(0, ClaudeSessionsSettings.clampFontSize(0))
        assertEquals(0, ClaudeSessionsSettings.clampFontSize(-5))
        assertEquals(ClaudeSessionsSettings.MIN_FONT_SIZE, ClaudeSessionsSettings.clampFontSize(4))
        assertEquals(16, ClaudeSessionsSettings.clampFontSize(16))
        assertEquals(ClaudeSessionsSettings.MAX_FONT_SIZE, ClaudeSessionsSettings.clampFontSize(99))

        assertEquals(ClaudeSessionsSettings.MIN_SCROLLBACK_LINES, ClaudeSessionsSettings.clampScrollback(10))
        assertEquals(8000, ClaudeSessionsSettings.clampScrollback(8000))
        assertEquals(ClaudeSessionsSettings.MAX_SCROLLBACK_LINES, ClaudeSessionsSettings.clampScrollback(999999))
    }

    @Test
    fun formatsElapsedDurationsHumanReadably() {
        val base = 1_000_000L
        assertEquals("now", SessionStatusStyle.formatElapsed(base, base + 2_000L))
        assertEquals("14s", SessionStatusStyle.formatElapsed(base, base + 14_000L))
        assertEquals("3m", SessionStatusStyle.formatElapsed(base, base + 185_000L))
        assertEquals("2h 5m", SessionStatusStyle.formatElapsed(base, base + 7_500_000L))
    }

    @Test
    fun oneTimePinIsConsumedOnStartupWhilePermanentPinPersists() {
        val settings = ClaudeSessionsSettings()
        settings.setPin("uuid-once", "Fix bug", PinMode.ONCE)
        settings.setPin("uuid-perm", "Main feature", PinMode.PERMANENT)

        assertEquals(PinMode.ONCE, settings.pinModeFor("uuid-once"))
        assertEquals(PinMode.PERMANENT, settings.pinModeFor("uuid-perm"))

        val startup = settings.consumePinnedSessionsForStartup()
        assertEquals(2, startup.size)
        assertEquals("uuid-once", startup[0].sessionId)
        assertEquals("uuid-perm", startup[1].sessionId)

        // One-time pin is removed after startup consumption; permanent pin remains
        assertEquals(null, settings.pinModeFor("uuid-once"))
        assertEquals(PinMode.PERMANENT, settings.pinModeFor("uuid-perm"))

        val secondStartup = settings.consumePinnedSessionsForStartup()
        assertEquals(1, secondStartup.size)
        assertEquals("uuid-perm", secondStartup[0].sessionId)

        settings.unpin("uuid-perm")
        assertEquals(null, settings.pinModeFor("uuid-perm"))
    }

    @Test
    fun recordsRecentlyClosedSessionsNewestFirstAndDeduplicates() {
        val settings = ClaudeSessionsSettings()
        settings.recordClosedSession("sess-a", "First", closedAtEpochMs = 1000L)
        settings.recordClosedSession("sess-b", "Second", closedAtEpochMs = 2000L)
        settings.recordClosedSession("sess-a", "First Updated", closedAtEpochMs = 3000L)

        val timestamps = settings.recentlyClosedTimestamps()
        assertEquals(listOf("sess-a", "sess-b"), timestamps.keys.toList())
        assertEquals(3000L, timestamps["sess-a"])
        assertEquals("First Updated", settings.recentlyClosedTitles()["sess-a"])
    }

    @Test
    fun persistsSettingsInUserLocalWorkspaceFile() {
        val stateAnnotation = ClaudeSessionsSettings::class.java.getAnnotation(com.intellij.openapi.components.State::class.java)
        assertEquals(1, stateAnnotation.storages.size)
        assertEquals(com.intellij.openapi.components.StoragePathMacros.WORKSPACE_FILE, stateAnnotation.storages[0].value)
    }

    @Test
    fun preservesSemicolonsInsideWindowsPathEnvValue() {
        val parsed = ClaudeSessionsSettings.parseEnvironmentVariables("""PATH=C:\Tools\bin;C:\Node\bin""")
        assertEquals(mapOf("PATH" to """C:\Tools\bin;C:\Node\bin"""), parsed)
    }

    @Test
    fun getStateReturnsSnapshotIsolatedFromConcurrentMutations() {
        val settings = ClaudeSessionsSettings()
        settings.setPin("uuid-1", "One", PinMode.PERMANENT)
        settings.recordClosedSession("uuid-2", "Two", closedAtEpochMs = 5000L)

        val snapshot = settings.state
        settings.setPin("uuid-3", "Three", PinMode.ONCE)
        settings.recordClosedSession("uuid-4", "Four", closedAtEpochMs = 6000L)

        assertEquals(1, snapshot.pinnedSessions.size)
        assertEquals(1, snapshot.recentlyClosedSessions.size)
    }
}
