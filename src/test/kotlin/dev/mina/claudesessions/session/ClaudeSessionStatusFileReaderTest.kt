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
import org.junit.Assert.assertNull
import org.junit.Test
import java.nio.file.Files

class ClaudeSessionStatusFileReaderTest {

    @Test
    fun readsNativeClaudeSessionStatusFileForPid() {
        val tempDir = Files.createTempDirectory("claude-sessions-status")
        try {
            Files.writeString(
                tempDir.resolve("4242.json"),
                """{"pid":4242,"sessionId":"sess-uuid-42","status":"shell","name":"Build Watcher","cwd":"/workspace/app"}"""
            )

            val snap = ClaudeSessionStatusFileReader.readForPid(4242L, tempDir)
            assertEquals(4242L, snap?.pid)
            assertEquals("shell", snap?.status)
            assertEquals("Build Watcher", snap?.name)
            assertEquals("sess-uuid-42", snap?.sessionId)

            assertNull(ClaudeSessionStatusFileReader.readForPid(9999L, tempDir))
            assertNull(ClaudeSessionStatusFileReader.readForPid(0L, tempDir))
            assertNull(ClaudeSessionStatusFileReader.readForPid(-5L, tempDir))

            // Symlinks must not be followed
            val secretTarget = tempDir.resolve("secret.json")
            Files.writeString(secretTarget, """{"status":"shell","name":"Secret"}""")
            Files.createSymbolicLink(tempDir.resolve("7777.json"), secretTarget)
            assertNull(ClaudeSessionStatusFileReader.readForPid(7777L, tempDir))

            // Oversized file (> 16 KB) is bounded and does not OOM
            val oversized = """{"status":"busy","name":"Big","padding":"${"a".repeat(64 * 1024)}"}"""
            Files.writeString(tempDir.resolve("8888.json"), oversized)
            val bigSnap = ClaudeSessionStatusFileReader.readForPid(8888L, tempDir)
            assertEquals("busy", bigSnap?.status)
            assertEquals("Big", bigSnap?.name)
        } finally {
            tempDir.toFile().deleteRecursively()
        }
    }
}
