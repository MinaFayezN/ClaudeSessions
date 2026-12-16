/*
 * Copyright (C) 2026 Mina Fayez
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */
package dev.mina.claudesessions.hooks

import dev.mina.claudesessions.model.ClaudeHookEvent
import dev.mina.claudesessions.model.ClaudeHookEventType
import dev.mina.claudesessions.model.HookPayloadParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class HookCallbackServerTest {

    @Test
    fun authenticatesAndDeliversHookEventsInOrder() {
        val received = CopyOnWriteArrayList<ClaudeHookEvent>()
        val latch = CountDownLatch(2)
        val server = HookCallbackServer { event ->
            received.add(event)
            latch.countDown()
        }

        try {
            val settingsPath = server.createHookSettingsFile("sess-42", generation = 3)
            assertTrue(Files.exists(settingsPath))
            val json = Files.readString(settingsPath)
            val token = Regex(""""Authorization":\s*"Bearer ([0-9a-f]+)"""").find(json)!!.groupValues[1]

            val client = HttpClient.newHttpClient()

            // 1. Unauthorized request -> 401
            val unauth = client.send(
                HttpRequest.newBuilder(
                    URI.create("http://127.0.0.1:${server.port}${HookCallbackServer.HOOK_PATH}?session=sess-42&gen=3&event=Stop")
                )
                    .POST(HttpRequest.BodyPublishers.ofString("{}"))
                    .build(),
                HttpResponse.BodyHandlers.ofString()
            )
            assertEquals(401, unauth.statusCode())

            // 2. GET request -> 405
            val wrongMethod = client.send(
                HttpRequest.newBuilder(
                    URI.create("http://127.0.0.1:${server.port}${HookCallbackServer.HOOK_PATH}?session=sess-42&gen=3&event=Stop")
                )
                    .header("Authorization", "Bearer $token")
                    .GET()
                    .build(),
                HttpResponse.BodyHandlers.ofString()
            )
            assertEquals(405, wrongMethod.statusCode())

            // 3. Valid PermissionRequest POST
            val permResp = client.send(
                HttpRequest.newBuilder(
                    URI.create("http://127.0.0.1:${server.port}${HookCallbackServer.HOOK_PATH}?session=sess-42&gen=3&event=PermissionRequest")
                )
                    .header("Authorization", "Bearer $token")
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString("""{"tool_name":"Bash","session_id":"abc"}"""))
                    .build(),
                HttpResponse.BodyHandlers.ofString()
            )
            assertEquals(200, permResp.statusCode())

            // 4. Valid Notification POST
            val notifResp = client.send(
                HttpRequest.newBuilder(
                    URI.create("http://127.0.0.1:${server.port}${HookCallbackServer.HOOK_PATH}?session=sess-42&gen=3&event=Notification")
                )
                    .header("Authorization", "Bearer $token")
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString("""{"notification_type":"permission_prompt","message":"Approve command"}"""))
                    .build(),
                HttpResponse.BodyHandlers.ofString()
            )
            assertEquals(200, notifResp.statusCode())

            assertTrue("Expected both hook events to arrive", latch.await(5, TimeUnit.SECONDS))
            assertEquals(2, received.size)
            assertEquals("sess-42", received[0].sessionId)
            assertEquals(3, received[0].generation)
            assertEquals(ClaudeHookEventType.PERMISSION_REQUEST, received[0].type)
            assertEquals("Bash", received[0].detail)

            assertEquals(ClaudeHookEventType.NOTIFICATION, received[1].type)
            assertEquals("permission_prompt", received[1].notificationType)
            assertEquals("Approve command", received[1].detail)

            server.deleteTempFile(settingsPath)
            assertFalse(Files.exists(settingsPath))
        } finally {
            server.dispose()
        }
    }

    @Test
    fun hookPayloadParserHandlesEscapedJsonValues() {
        val json = """{"message":"Run \"git status\"\\nnow","notification_type":"elicitation_dialog"}"""
        assertEquals("elicitation_dialog", HookPayloadParser.extractStringField(json, "notification_type"))
        assertEquals("""Run "git status"\nnow""", HookPayloadParser.extractStringField(json, "message"))
        assertEquals(null, HookPayloadParser.extractStringField(json, "missing_key"))
    }

    @Test
    fun parseHookPayloadPreventsNestedToolInputShadowing() {
        val json = """{"tool_input":{"tool_name":"SPOOFED","message":"evil","run_in_background":true},"tool_name":"Bash","notification_type":"idle_prompt"}"""
        val parsed = HookPayloadParser.parseHookPayload(json)
        assertEquals("Bash", parsed.detail)
        assertEquals("idle_prompt", parsed.notificationType)
        assertTrue(parsed.isBackground)
    }

    @Test
    fun enforcesPerSessionTokenIsolationAndHttpSecurityHeaders() {
        val received = CopyOnWriteArrayList<ClaudeHookEvent>()
        val server = HookCallbackServer { received.add(it) }
        try {
            val fileA = server.createHookSettingsFile("sess-A", generation = 1)
            val fileB = server.createHookSettingsFile("sess-B", generation = 1)
            val tokenA = Regex(""""Authorization":\s*"Bearer ([0-9a-f]+)"""").find(Files.readString(fileA))!!.groupValues[1]
            val tokenB = Regex(""""Authorization":\s*"Bearer ([0-9a-f]+)"""").find(Files.readString(fileB))!!.groupValues[1]
            assertFalse("Distinct sessions must receive distinct Bearer tokens", tokenA == tokenB)

            val client = HttpClient.newHttpClient()

            // Cross-session token spoofing -> 401
            val spoof = client.send(
                HttpRequest.newBuilder(
                    URI.create("http://127.0.0.1:${server.port}${HookCallbackServer.HOOK_PATH}?session=sess-B&gen=1&event=Stop")
                )
                    .header("Authorization", "Bearer $tokenA")
                    .POST(HttpRequest.BodyPublishers.ofString("{}"))
                    .build(),
                HttpResponse.BodyHandlers.ofString()
            )
            assertEquals(401, spoof.statusCode())

            // Origin header present -> 403
            val withOrigin = client.send(
                HttpRequest.newBuilder(
                    URI.create("http://127.0.0.1:${server.port}${HookCallbackServer.HOOK_PATH}?session=sess-A&gen=1&event=Stop")
                )
                    .header("Authorization", "Bearer $tokenA")
                    .header("Origin", "https://evil.example")
                    .POST(HttpRequest.BodyPublishers.ofString("{}"))
                    .build(),
                HttpResponse.BodyHandlers.ofString()
            )
            assertEquals(403, withOrigin.statusCode())

            // Prefix path /hook/extra -> 404
            val extraPath = client.send(
                HttpRequest.newBuilder(
                    URI.create("http://127.0.0.1:${server.port}${HookCallbackServer.HOOK_PATH}/extra?session=sess-A&gen=1&event=Stop")
                )
                    .header("Authorization", "Bearer $tokenA")
                    .POST(HttpRequest.BodyPublishers.ofString("{}"))
                    .build(),
                HttpResponse.BodyHandlers.ofString()
            )
            assertEquals(404, extraPath.statusCode())

            // Oversized payload > 64 KB -> 413
            val hugeBody = "x".repeat(70 * 1024)
            val tooLarge = client.send(
                HttpRequest.newBuilder(
                    URI.create("http://127.0.0.1:${server.port}${HookCallbackServer.HOOK_PATH}?session=sess-A&gen=1&event=Stop")
                )
                    .header("Authorization", "Bearer $tokenA")
                    .POST(HttpRequest.BodyPublishers.ofString(hugeBody))
                    .build(),
                HttpResponse.BodyHandlers.ofString()
            )
            assertEquals(413, tooLarge.statusCode())

            // Malformed % encoding -> 400 (sent via raw socket since Java URI rejects %ZZ client-side)
            java.net.Socket("127.0.0.1", server.port).use { socket ->
                socket.soTimeout = 3000
                val rawReq = "POST ${HookCallbackServer.HOOK_PATH}?session=%ZZ&gen=1&event=Stop HTTP/1.1\r\n" +
                    "Host: 127.0.0.1:${server.port}\r\n" +
                    "Authorization: Bearer $tokenA\r\n" +
                    "Content-Length: 2\r\n\r\n{}"
                socket.getOutputStream().write(rawReq.toByteArray())
                socket.getOutputStream().flush()
                val statusLine = socket.getInputStream().bufferedReader().readLine()
                assertTrue("Expected 400 response, got: $statusLine", statusLine.contains("400"))
            }

            assertTrue("No rejected request should dispatch events", received.isEmpty())

            // Symlink-safe sweep must not follow or delete symlinks
            val sweepDir = Files.createTempDirectory("claude-hook-sweep")
            try {
                val target = sweepDir.resolve("victim.txt")
                Files.writeString(target, "keep")
                val link = sweepDir.resolve("claude-sessions-hook-evil.json")
                Files.createSymbolicLink(link, target)
                server.sweepStaleTempFiles(sweepDir)
                assertTrue(Files.exists(target))
                assertTrue(Files.isSymbolicLink(link))
            } finally {
                sweepDir.toFile().deleteRecursively()
            }
        } finally {
            server.dispose()
        }
    }
}
