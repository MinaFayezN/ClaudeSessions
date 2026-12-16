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

    @Test
    fun ordersRecentSessionsLastClosedFirstAndShowsClaudeTitleWithPromptPreview() {
        val tempRoot = Files.createTempDirectory("claude-recent-order-test")
        try {
            val liveDir = Files.createDirectories(tempRoot.resolve("live/-workspace-demo"))
            val archiveDir = Files.createDirectories(tempRoot.resolve("archive"))

            val olderFile = liveDir.resolve("sess-older.jsonl")
            val newerFile = liveDir.resolve("sess-newer.jsonl")

            // Build a long transcript (> 100 lines) with ai-title appended at the tail
            val longFiller = (1..95).joinToString("\n") { idx ->
                """{"type":"assistant","message":{"role":"assistant","content":[{"type":"text","text":"Step $idx completed"}]}}"""
            }
            Files.writeString(
                olderFile,
                """
                {"type":"user","cwd":"/workspace/demo","gitBranch":"feat/auth","message":{"role":"user","content":"Please fix the oauth token refresh race condition"}}
                $longFiller
                {"type":"ai-title","sessionId":"sess-older","aiTitle":"Fix OAuth Refresh Race"}
                """.trimIndent() + "\n"
            )
            Files.writeString(
                newerFile,
                """
                {"type":"user","cwd":"/workspace/demo","gitBranch":"main","message":{"role":"user","content":"Update README badges and examples"}}
                {"type":"custom-title","sessionId":"sess-newer","customTitle":"Polish README Docs"}
                """.trimIndent() + "\n"
            )

            // Make newerFile have a newer mtime than olderFile
            Files.setLastModifiedTime(olderFile, java.nio.file.attribute.FileTime.fromMillis(1_700_000_000_000L))
            Files.setLastModifiedTime(newerFile, java.nio.file.attribute.FileTime.fromMillis(1_700_000_500_000L))

            // Close olderFile MORE recently than newerFile -> Recent must list olderFile FIRST
            val recentHits = ClaudeSessionSearchEngine.search(
                query = ClaudeSessionSearchEngine.SearchQuery(
                    text = "",
                    scope = ClaudeSessionSearchEngine.SearchScope.ALL_PROJECTS,
                    recentlyClosedOrder = mapOf(
                        "sess-older" to 1_700_001_000_000L,
                        "sess-newer" to 1_700_000_800_000L
                    )
                ),
                liveProjectsDir = tempRoot.resolve("live"),
                archiveProjectsDir = archiveDir
            )

            assertEquals(listOf("sess-older", "sess-newer"), recentHits.map { it.sessionId })
            assertEquals("Fix OAuth Refresh Race", recentHits[0].title)
            assertEquals("Please fix the oauth token refresh race condition", recentHits[0].promptPreview)
            assertTrue(recentHits[0].formattedDate().startsWith("Closed "))
            assertEquals("Polish README Docs", recentHits[1].title)
            assertEquals("Update README badges and examples", recentHits[1].promptPreview)

            // Keyword search returns Claude's official title, prompt preview, AND matched snippet
            val searchHits = ClaudeSessionSearchEngine.search(
                query = ClaudeSessionSearchEngine.SearchQuery(
                    text = "race condition",
                    scope = ClaudeSessionSearchEngine.SearchScope.ALL_PROJECTS
                ),
                liveProjectsDir = tempRoot.resolve("live"),
                archiveProjectsDir = archiveDir
            )
            assertEquals(1, searchHits.size)
            assertEquals("Fix OAuth Refresh Race", searchHits[0].title)
            assertEquals("Please fix the oauth token refresh race condition", searchHits[0].promptPreview)
            assertTrue(searchHits[0].matchedSnippet!!.contains("race condition", ignoreCase = true))
        } finally {
            tempRoot.toFile().deleteRecursively()
        }
    }

    @Test
    fun rejectsSymlinkedArchivedTranscriptsAndHandlesHugeLinesAndCancellation() {
        val tempRoot = Files.createTempDirectory("claude-search-sec")
        try {
            val liveDir = tempRoot.resolve("live")
            val archiveDir = tempRoot.resolve("archive")
            val projDir = archiveDir.resolve("-workspace-app")
            Files.createDirectories(projDir)

            // 1. Symlinked archive file must be rejected by restoreArchivedSessionIfNeeded
            val secret = tempRoot.resolve("secret.jsonl")
            Files.writeString(secret, """{"type":"user","message":{"role":"user","content":"secret"}}""")
            val symlinkFile = projDir.resolve("symlink-sess.jsonl")
            Files.createSymbolicLink(symlinkFile, secret)
            val fakeHit = ClaudeSessionSearchEngine.SearchHit(
                sessionId = "symlink-sess",
                title = "Symlink",
                promptPreview = null,
                matchedSnippet = null,
                matchedTerm = null,
                matchCount = 0,
                cwd = null,
                gitBranch = null,
                lastModifiedEpochMs = 1L,
                isArchived = true,
                sourcePath = symlinkFile
            )
            assertEquals(false, ClaudeSessionSearchEngine.restoreArchivedSessionIfNeeded(fakeHit, liveDir, archiveDir))

            // 2. Unsafe filename stem with shell metacharacter is ignored by search
            Files.writeString(
                projDir.resolve("evil&calc.jsonl"),
                """{"type":"user","message":{"role":"user","content":"needle"}}"""
            )
            // 3. Oversized >512 KB single line is bounded cleanly without OOM
            val bigLine = """{"type":"user","message":{"role":"user","content":"needle ${"x".repeat(600_000)}"}}"""
            Files.writeString(projDir.resolve("safe-huge-1.jsonl"), bigLine)

            val hits = ClaudeSessionSearchEngine.search(
                query = ClaudeSessionSearchEngine.SearchQuery("needle", ClaudeSessionSearchEngine.SearchScope.ALL_PROJECTS),
                liveProjectsDir = liveDir,
                archiveProjectsDir = archiveDir
            )
            assertEquals(listOf("safe-huge-1"), hits.map { it.sessionId })

            // 4. Cooperative cancellation stops immediately
            val cancelledHits = ClaudeSessionSearchEngine.search(
                query = ClaudeSessionSearchEngine.SearchQuery("needle", ClaudeSessionSearchEngine.SearchScope.ALL_PROJECTS),
                liveProjectsDir = liveDir,
                archiveProjectsDir = archiveDir,
                isCancelled = { true }
            )
            assertTrue(cancelledHits.isEmpty())

            // 5. HTML entity collision: searching "amp" or "lt" in "A & B < C" does not corrupt &amp; / &lt;
            val html = dev.mina.claudesessions.ui.SessionSearchPopup.formatHighlightedSnippetHtml("A & B < C amp lt", "amp")
            assertTrue(html.contains("&amp;"))
            assertTrue(html.contains("&lt;"))
            assertTrue(html.contains("<b style="))
        } finally {
            tempRoot.toFile().deleteRecursively()
        }
    }
}
