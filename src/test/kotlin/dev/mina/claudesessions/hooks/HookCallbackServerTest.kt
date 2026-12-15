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
}
