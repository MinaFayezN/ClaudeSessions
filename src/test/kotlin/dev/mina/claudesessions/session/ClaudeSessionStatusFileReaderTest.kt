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
        } finally {
            tempDir.toFile().deleteRecursively()
        }
    }
}
