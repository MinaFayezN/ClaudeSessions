/*
 * Copyright (C) 2026 Mina Fayez
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */
package dev.mina.claudesessions.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.nio.file.Files

class ClaudeCliLocatorTest {

    @Test
    fun resolvesConfiguredPathWithTildeExpansion() {
        val tempHome = Files.createTempDirectory("claude-home")
        try {
            val binDir = Files.createDirectories(tempHome.resolve(".local/bin"))
            val fakeClaude = Files.createFile(binDir.resolve("claude"))
            fakeClaude.toFile().setExecutable(true)

            val result = ClaudeCliLocator.resolve(
                configuredPath = "~/.local/bin/claude",
                env = emptyMap(),
                userHome = tempHome.toString(),
                isWindows = false
            )
            assertEquals(fakeClaude.toAbsolutePath().toString(), result.executablePath)
        } finally {
            tempHome.toFile().deleteRecursively()
        }
    }

    @Test
    fun resolvesFromPathEnvironment() {
        val tempBin = Files.createTempDirectory("claude-path-bin")
        try {
            val fakeClaude = Files.createFile(tempBin.resolve("claude"))
            fakeClaude.toFile().setExecutable(true)

            val result = ClaudeCliLocator.resolve(
                configuredPath = "",
                env = mapOf("PATH" to tempBin.toString()),
                userHome = "/nonexistent-home-xyz",
                isWindows = false
            )
            assertEquals(fakeClaude.toAbsolutePath().toString(), result.executablePath)
        } finally {
            tempBin.toFile().deleteRecursively()
        }
    }

    @Test
    fun returnsNullWhenConfiguredPathDoesNotExist() {
        val result = ClaudeCliLocator.resolve(
            configuredPath = "/definitely/missing/claude-binary",
            env = emptyMap(),
            userHome = "/nonexistent-home-xyz",
            isWindows = false
        )
        assertNull(result.executablePath)
        assertEquals(listOf("/definitely/missing/claude-binary"), result.searchedLocations)
    }

    @Test
    fun parsesExtraCommandArgumentsSafely() {
        assertEquals(
            listOf("--model", "opus", "--append-system-prompt", "Be concise and clear", "--verbose"),
            ClaudeCliLocator.parseCommandArguments("""--model opus --append-system-prompt "Be concise and clear" --verbose""")
        )
        assertEquals(
            listOf("--add-dir", "/tmp/my dir"),
            ClaudeCliLocator.parseCommandArguments("""--add-dir '/tmp/my dir'""")
        )
        assertEquals(emptyList<String>(), ClaudeCliLocator.parseCommandArguments("   "))
    }

    @Test
    fun resolvesWindowsExecutablesCaseInsensitivelyAndPreservesBackslashes() {
        val tempDir = Files.createTempDirectory("claude-win-test")
        try {
            val npmBin = Files.createDirectories(tempDir.resolve("npm"))
            val fakeCmd = Files.createFile(npmBin.resolve("claude.cmd"))

            // Windows uses semicolon PATH separators and case-insensitive env var names ("Path", "AppData")
            val fromPath = ClaudeCliLocator.resolve(
                configuredPath = "",
                env = mapOf("Path" to """C:\NonExistent;${npmBin.toAbsolutePath()}"""),
                userHome = tempDir.resolve("no-home").toString(),
                isWindows = true
            )
            assertEquals(fakeCmd.toAbsolutePath().toString(), fromPath.executablePath)

            val fromAppData = ClaudeCliLocator.resolve(
                configuredPath = "",
                env = mapOf("AppData" to tempDir.toAbsolutePath().toString()),
                userHome = tempDir.resolve("no-home").toString(),
                isWindows = true
            )
            assertEquals(fakeCmd.toAbsolutePath().toString(), fromAppData.executablePath)

            // Backslashes inside Windows paths must not be stripped by argument parsing
            assertEquals(
                listOf("--add-dir", """C:\Users\dev\my project"""),
                ClaudeCliLocator.parseCommandArguments("""--add-dir "C:\Users\dev\my project"""")
            )
        } finally {
            tempDir.toFile().deleteRecursively()
        }
    }

    @Test
    fun normalizesResumeSessionIdFromRawIdOrPastedCommand() {
        assertEquals("abc-123-def", ClaudeCliLocator.normalizeResumeId("abc-123-def"))
        assertEquals("abc-123-def", ClaudeCliLocator.normalizeResumeId("  abc-123-def  "))
        assertEquals("abc-123-def", ClaudeCliLocator.normalizeResumeId("claude --resume abc-123-def"))
        assertEquals("abc-123-def", ClaudeCliLocator.normalizeResumeId("--resume abc-123-def"))
        assertEquals("abc-123-def", ClaudeCliLocator.normalizeResumeId("claude -r abc-123-def"))
        assertEquals("my sprint session", ClaudeCliLocator.normalizeResumeId("""claude --resume "my sprint session""""))
        assertEquals("abc-123-def", ClaudeCliLocator.normalizeResumeId("claude --resume=abc-123-def"))
        assertNull(ClaudeCliLocator.normalizeResumeId(""))
        assertNull(ClaudeCliLocator.normalizeResumeId("   "))
        assertNull(ClaudeCliLocator.normalizeResumeId("--resume"))
        assertNull(ClaudeCliLocator.normalizeResumeId("claude --resume"))
        // Reject Windows/POSIX shell metacharacters and path traversal
        assertNull(ClaudeCliLocator.normalizeResumeId("123&calc.exe"))
        assertNull(ClaudeCliLocator.normalizeResumeId("claude --resume 123|whoami"))
        assertNull(ClaudeCliLocator.normalizeResumeId("id^%TEMP%"))
        assertNull(ClaudeCliLocator.normalizeResumeId("../etc/passwd"))
        assertNull(ClaudeCliLocator.normalizeResumeId("id;rm -rf /"))
    }

    @Test
    fun rejectsRelativeConfiguredPathAndRelativePathEntries() {
        val tempDir = Files.createTempDirectory("claude-cli-rel-test")
        try {
            val relResult = ClaudeCliLocator.resolve(
                configuredPath = "./claude",
                env = emptyMap(),
                userHome = tempDir.toString(),
                isWindows = false
            )
            assertNull(relResult.executablePath)

            // Relative "." in PATH must be skipped
            val pathResult = ClaudeCliLocator.resolve(
                configuredPath = "",
                env = mapOf("PATH" to ".:bin"),
                userHome = tempDir.resolve("no-home").toString(),
                isWindows = false
            )
            assertEquals(false, pathResult.searchedLocations.any { it == "./claude" || it == "bin/claude" })
        } finally {
            tempDir.toFile().deleteRecursively()
        }
    }
}
