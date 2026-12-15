/*
 * Copyright (C) 2026 Mina Fayez
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */
package dev.mina.claudesessions.search

import dev.mina.claudesessions.ui.SessionSearchPopup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files
import java.time.Instant

class ClaudeSessionSearchEngineTest {

    @Test
    fun searchesKeywordsAcrossLiveAndArchivedSessionsAndExtractsTitleAndSnippet() {
        val tempRoot = Files.createTempDirectory("claude-search-test")
        try {
            val liveRoot = Files.createDirectories(tempRoot.resolve("live"))
            val archiveRoot = Files.createDirectories(tempRoot.resolve("archive"))

            val projectPath = "/work/demo-app"
            val encodedDir = ClaudeSessionSearchEngine.encodeProjectDirName(projectPath)

            val liveProj = Files.createDirectories(liveRoot.resolve(encodedDir))
            val archiveProj = Files.createDirectories(archiveRoot.resolve(encodedDir))

            val liveFile = liveProj.resolve("11111111-aaaa-bbbb-cccc-111111111111.jsonl")
            Files.writeString(
                liveFile,
                """
                {"cwd":"/work/demo-app","gitBranch":"feat/oauth","message":{"role":"user","content":"Fix the OAuth token refresh race condition"}}
                {"cwd":"/work/demo-app","message":{"role":"assistant","content":[{"type":"text","text":"I found the refreshToken mutex bug in AuthRepository.kt"}]}}
                """.trimIndent() + "\n"
            )

            val archivedFile = archiveProj.resolve("22222222-dddd-eeee-ffff-222222222222.jsonl")
            Files.writeString(
                archivedFile,
                """
                {"cwd":"/work/demo-app","gitBranch":"fix/billing","message":{"role":"user","content":"Investigate Stripe webhook retry behavior"}}
                {"cwd":"/work/demo-app","message":{"role":"assistant","content":[{"type":"text","text":"Checked the idempotency key for refreshToken and webhook retries"}]}}
                """.trimIndent() + "\n"
            )

            val hits = ClaudeSessionSearchEngine.search(
                query = ClaudeSessionSearchEngine.SearchQuery(
                    text = "refreshToken",
                    scope = ClaudeSessionSearchEngine.SearchScope.CURRENT_PROJECT,
                    projectBasePath = projectPath
                ),
                liveProjectsDir = liveRoot,
                archiveProjectsDir = archiveRoot,
                now = Instant.now()
            )

            assertEquals(2, hits.size)
            val liveHit = hits.first { it.sessionId.startsWith("11111111") }
            assertEquals("Fix the OAuth token refresh race condition", liveHit.title)
            assertEquals("feat/oauth", liveHit.gitBranch)
            assertFalse(liveHit.isArchived)
            assertNotNull(liveHit.matchedSnippet)
            assertTrue(liveHit.matchedSnippet!!.contains("refreshToken", ignoreCase = true))

            val archivedHit = hits.first { it.sessionId.startsWith("22222222") }
            assertTrue(archivedHit.isArchived)
            assertTrue(ClaudeSessionSearchEngine.restoreArchivedSessionIfNeeded(archivedHit, liveRoot, archiveRoot))
            assertTrue(Files.exists(liveProj.resolve("22222222-dddd-eeee-ffff-222222222222.jsonl")))
        } finally {
            tempRoot.toFile().deleteRecursively()
        }
    }

    @Test
    fun findsKeywordsDeepInLargeFilesAndToolUseInputsAndWorktrees() {
        val tempRoot = Files.createTempDirectory("claude-search-deep-test")
        try {
            val liveRoot = Files.createDirectories(tempRoot.resolve("live"))
            val archiveRoot = Files.createDirectories(tempRoot.resolve("archive"))

            // Dotted project path + worktree folder
            val worktreeDir = Files.createDirectories(liveRoot.resolve("-work-my-app-wt1"))
            val deepFile = worktreeDir.resolve("33333333-1111-2222-3333-444444444444.jsonl")

            val sb = StringBuilder()
            sb.append("""{"cwd":"/work/my.app/wt1","gitBranch":"main","message":{"role": "user","content":"Audit checkout flow"}}""").append('\n')
            repeat(4500) { idx ->
                sb.append("""{"type":"progress","line":$idx}""").append('\n')
            }
            // Keyword appears past line 4500 inside a tool_use input
            sb.append("""{"message":{"role":"assistant","content":[{"type":"tool_use","name":"Read","input":{"file_path":"/src/UniqueCheckoutMutex.kt"}}]}}""").append('\n')
            Files.writeString(deepFile, sb.toString())

            val hits = ClaudeSessionSearchEngine.search(
                query = ClaudeSessionSearchEngine.SearchQuery(
                    text = "UniqueCheckoutMutex",
                    scope = ClaudeSessionSearchEngine.SearchScope.CURRENT_PROJECT,
                    projectBasePath = "/work/my.app"
                ),
                liveProjectsDir = liveRoot,
                archiveProjectsDir = archiveRoot,
                now = Instant.now()
            )

            assertEquals(1, hits.size)
            assertEquals("Audit checkout flow", hits[0].title)
            assertNotNull(hits[0].matchedSnippet)
            assertTrue(hits[0].matchedSnippet!!.contains("UniqueCheckoutMutex", ignoreCase = true))

            // Empty query lists recent sessions cleanly
            val recent = ClaudeSessionSearchEngine.search(
                query = ClaudeSessionSearchEngine.SearchQuery(
                    text = "",
                    scope = ClaudeSessionSearchEngine.SearchScope.ALL_PROJECTS
                ),
                liveProjectsDir = liveRoot,
                archiveProjectsDir = archiveRoot,
                now = Instant.now()
            )
            assertEquals(1, recent.size)
            assertEquals("Audit checkout flow", recent[0].title)
        } finally {
            tempRoot.toFile().deleteRecursively()
        }
    }

    @Test
    fun handlesHuge100KbJsonLinesWithoutStackOverflowAndEncodesWindowsPaths() {
        val hugeText = "a".repeat(120_000) + " NeedleTokenHere " + "b".repeat(10_000)
        val hugeJson = """{"message":{"role":"user","content":"$hugeText"}}"""
        val extracted = ClaudeSessionSearchEngine.extractReadableText(hugeJson)
        assertNotNull(extracted)
        assertTrue(extracted!!.startsWith("aaaa"))

        assertEquals(
            "C--Users-dev-my-project",
            ClaudeSessionSearchEngine.encodeProjectDirName("""C:\Users\dev\my.project\""")
        )
        assertEquals(
            "-Users-dev-my-project",
            ClaudeSessionSearchEngine.encodeProjectDirName("/Users/dev/my project/")
        )
    }

    @Test
    fun highlightsMatchedTermSafelyInHtmlSnippet() {
        val html = SessionSearchPopup.formatHighlightedSnippetHtml("Check <Auth> refreshToken flow", "refreshtoken")
        assertTrue(html.contains("&lt;Auth&gt;"))
        assertTrue(Regex("<b style='color:#[0-9A-F]{6};'>refreshToken</b>").containsMatchIn(html))
    }
}
