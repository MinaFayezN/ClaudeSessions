/*
 * Copyright (C) 2026 Mina Fayez
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */
package dev.mina.claudesessions.session

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.nio.file.Path

class ClaudeSessionTest {

    @Test
    fun buildsDirectCommandLineOnUnixAndWindowsNativeExe() {
        val hookFile = Path.of("/tmp/claude-hook.json")
        val unixCmd = ClaudeSession.buildCommandLine(
            executablePath = "/usr/local/bin/claude",
            hookSettingsFile = hookFile,
            resumeTargetId = "abc-123",
            sessionId = "sess-1",
            extraArgs = listOf("--model", "sonnet"),
            isWindows = false
        )
        assertEquals(
            listOf("/usr/local/bin/claude", "--settings", hookFile.toAbsolutePath().toString(), "--resume", "abc-123", "--model", "sonnet"),
            unixCmd
        )

        val winExeCmd = ClaudeSession.buildCommandLine(
            executablePath = """C:\Users\dev\.local\bin\claude.exe""",
            hookSettingsFile = hookFile,
            resumeTargetId = null,
            sessionId = "sess-1",
            extraArgs = emptyList(),
            isWindows = true
        )
        assertEquals(
            listOf("""C:\Users\dev\.local\bin\claude.exe""", "--settings", hookFile.toAbsolutePath().toString(), "--session-id", "sess-1"),
            winExeCmd
        )
    }

    @Test
    fun wrapsWindowsCmdAndRejectsShellMetacharacters() {
        val hookFile = Path.of("/tmp/claude-hook.json")
        val safeCmd = ClaudeSession.buildCommandLine(
            executablePath = """C:\Users\dev\AppData\Roaming\npm\claude.cmd""",
            hookSettingsFile = hookFile,
            resumeTargetId = "abc-123",
            sessionId = "sess-1",
            extraArgs = listOf("--verbose"),
            isWindows = true
        )
        assertEquals("cmd.exe", safeCmd[0])
        assertEquals("/c", safeCmd[1])

        // Reject metacharacters in resumeTargetId, extraArgs, executablePath, and NUL byte
        assertThrows(IllegalArgumentException::class.java) {
            ClaudeSession.buildCommandLine(
                executablePath = """C:\npm\claude.cmd""",
                hookSettingsFile = hookFile,
                resumeTargetId = "123&calc.exe",
                sessionId = "sess-1",
                extraArgs = emptyList(),
                isWindows = true
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            ClaudeSession.buildCommandLine(
                executablePath = """C:\npm\claude.cmd""",
                hookSettingsFile = hookFile,
                resumeTargetId = null,
                sessionId = "sess-1",
                extraArgs = listOf("--flag", "val|whoami"),
                isWindows = true
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            ClaudeSession.buildCommandLine(
                executablePath = """C:\npm\claude&evil.cmd""",
                hookSettingsFile = hookFile,
                resumeTargetId = null,
                sessionId = "sess-1",
                extraArgs = emptyList(),
                isWindows = true
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            ClaudeSession.buildCommandLine(
                executablePath = """C:\npm\claude.bat""",
                hookSettingsFile = hookFile,
                resumeTargetId = null,
                sessionId = "sess-1",
                extraArgs = listOf("bad\u0000arg"),
                isWindows = true
            )
        }
    }
}
