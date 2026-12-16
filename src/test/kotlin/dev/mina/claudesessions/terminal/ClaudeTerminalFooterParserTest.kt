/*
 * Copyright (C) 2026 Mina Fayez
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */
package dev.mina.claudesessions.terminal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ClaudeTerminalFooterParserTest {

    @Test
    fun parsesMonitorsShellsAgentsCronsAndBackgroundTasksFromFooter() {
        val mon = ClaudeTerminalFooterParser.parse(listOf("──────────", "1 monitor · ↓ to manage"))
        assertEquals(1, mon.monitors)
        assertEquals(1, mon.total)

        val shells = ClaudeTerminalFooterParser.parse(listOf("2 background shells · ↓ to manage"))
        assertEquals(2, shells.shells)
        assertEquals(2, shells.total)

        val bash = ClaudeTerminalFooterParser.parse(listOf("1 bash · ↓ to view"))
        assertEquals(1, bash.shells)

        val agents = ClaudeTerminalFooterParser.parse(listOf("2 local agents · ↓ to manage"))
        assertEquals(2, agents.agents)

        val crons = ClaudeTerminalFooterParser.parse(listOf("1 scheduled task · ↓ to manage"))
        assertEquals(1, crons.crons)

        val generic = ClaudeTerminalFooterParser.parse(listOf("3 background tasks · ↓ to manage"))
        assertEquals(3, generic.genericTasks)

        val combined = ClaudeTerminalFooterParser.parse(listOf("1 monitor · 2 shells · ↓ to manage"))
        assertEquals(1, combined.monitors)
        assertEquals(2, combined.shells)
        assertEquals(3, combined.total)
    }

    @Test
    fun ignoresNormalConversationProseAndClearsWhenFooterIsEmpty() {
        val prose = ClaudeTerminalFooterParser.parse(
            listOf(
                "I started 1 monitor and 2 shells earlier. Please check the output and let me know if you want to stop them.",
                "How many background tasks should we keep running? Probably 2 background tasks."
            )
        )
        assertTrue("Conversation prose must not trigger false background badges", prose.isEmpty)

        val empty = ClaudeTerminalFooterParser.parse(listOf("❯ ", "? for shortcuts"))
        assertTrue(empty.isEmpty)
    }

    @Test
    fun clampsAdversarialOverflowCounts() {
        val parsed = ClaudeTerminalFooterParser.parse(listOf("2147483647 monitors · 999999 shells · ↓ to manage"))
        assertEquals(999, parsed.monitors)
        assertEquals(999, parsed.shells)
        assertEquals(1998, parsed.total)
    }
}
