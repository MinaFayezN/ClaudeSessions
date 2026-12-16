/*
 * Copyright (C) 2026 Mina Fayez
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */
package dev.mina.claudesessions.hooks

import com.intellij.openapi.Disposable
import com.intellij.openapi.diagnostic.Logger
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import dev.mina.claudesessions.model.ClaudeHookEvent
import dev.mina.claudesessions.model.ClaudeHookEventType
import dev.mina.claudesessions.model.HookPayloadParser
import dev.mina.claudesessions.settings.ClaudeCliLocator
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.nio.file.FileSystems
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermissions
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Duration
import java.time.Instant
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/**
 * Embedded localhost-only HTTP server that receives Claude Code lifecycle hook callbacks
 * (`UserPromptSubmit`, `PreToolUse`, `PostToolUse`, `PermissionRequest`, `Notification`, `Stop`, `SessionEnd`).
 *
 * Security invariants:
 * - Binds strictly to IPv4 `127.0.0.1` on an OS-assigned ephemeral port (`0`).
 * - Issues a distinct 256-bit `SecureRandom` Bearer token per `(sessionId, generation)` verified in constant time.
 * - Enforces exact path `/hook`, single `Host: 127.0.0.1:<port>`, no `Origin` header, `POST`-only,
 *   bounded request body (64 KB), and a 5-second read watchdog before dispatching to an ordered event queue.
 * - Creates temporary hook settings files atomically with `0600` POSIX permissions when supported
 *   and cleans them up on session close, disposal, and symlink-safe stale-file sweep.
 */
class HookCallbackServer(
    private val onEvent: (ClaudeHookEvent) -> Unit
) : Disposable {

    private val logger = Logger.getInstance(HookCallbackServer::class.java)
    private val lifecycleLock = Any()
    private val sessionTokens = ConcurrentHashMap<String, ByteArray>()
    private val tempFileToTokenKey = ConcurrentHashMap<Path, String>()
    private val tempFiles = ConcurrentHashMap.newKeySet<Path>()

    @Volatile
    private var isDisposed = false

    private val httpExecutor: ThreadPoolExecutor = ThreadPoolExecutor(
        2,
        4,
        30L,
        TimeUnit.SECONDS,
        ArrayBlockingQueue(32),
        { runnable -> Thread(runnable, "ClaudeSessions-HookHttp").apply { isDaemon = true } },
        ThreadPoolExecutor.AbortPolicy()
    )

    private val eventDispatcher: ExecutorService = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "ClaudeSessions-HookDispatch").apply { isDaemon = true }
    }

    private val readWatchdog: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor { runnable ->
        Thread(runnable, "ClaudeSessions-HookWatchdog").apply { isDaemon = true }
    }

    private val server: HttpServer = HttpServer.create(
        InetSocketAddress(InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1)), 0),
        32
    ).apply {
        createContext(HOOK_PATH) { exchange -> handleHookExchange(exchange) }
        executor = this@HookCallbackServer.httpExecutor
        start()
    }

    val port: Int
        get() = server.address.port

    init {
        sweepStaleTempFiles()
    }

    /**
     * Creates a session-scoped Claude Code `--settings` JSON file that forwards lifecycle
     * events to this loopback server without modifying `~/.claude/settings.json` or the project.
     */
    fun createHookSettingsFile(sessionId: String, generation: Int): Path {
        require(sessionId.isNotBlank() && !sessionId.contains(':') && ClaudeCliLocator.SAFE_RESUME_ID_REGEX.matches(sessionId)) {
            "Invalid sessionId for hook settings"
        }
        require(generation > 0) { "Generation must be positive" }

        synchronized(lifecycleLock) {
            if (isDisposed) throw IllegalStateException("HookCallbackServer is disposed")
            val tokenKey = tokenKey(sessionId, generation)
            val token = generateToken()
            val expectedHeaderBytes = "Bearer $token".toByteArray(StandardCharsets.UTF_8)
            sessionTokens.put(tokenKey, expectedHeaderBytes)?.fill(0)

            val json = buildHookSettingsJson(sessionId, generation, token)
            val file = createOwnerOnlyTempFile()
            Files.writeString(file, json, StandardCharsets.UTF_8)
            tempFiles.add(file)
            tempFileToTokenKey[file] = tokenKey
            return file
        }
    }

    fun deleteTempFile(path: Path?) {
        if (path == null) return
        tempFiles.remove(path)
        tempFileToTokenKey.remove(path)?.let { key ->
            sessionTokens.remove(key)?.fill(0)
        }
        try {
            Files.deleteIfExists(path)
        } catch (e: IOException) {
            logger.debug("Failed to delete hook settings temp file: $path", e)
        }
    }

    internal fun buildHookSettingsJson(sessionId: String, generation: Int, token: String): String {
        val events = listOf(
            ClaudeHookEventType.USER_PROMPT_SUBMIT,
            ClaudeHookEventType.PRE_TOOL_USE,
            ClaudeHookEventType.POST_TOOL_USE,
            ClaudeHookEventType.POST_TOOL_USE_FAILURE,
            ClaudeHookEventType.SUBAGENT_START,
            ClaudeHookEventType.SUBAGENT_STOP,
            ClaudeHookEventType.TASK_COMPLETED,
            ClaudeHookEventType.PERMISSION_REQUEST,
            ClaudeHookEventType.NOTIFICATION,
            ClaudeHookEventType.STOP,
            ClaudeHookEventType.SESSION_END
        )

        val entriesJson = events.joinToString(",\n") { eventType ->
            val encodedSession = URLEncoder.encode(sessionId, StandardCharsets.UTF_8)
            val url = "http://127.0.0.1:$port$HOOK_PATH?session=$encodedSession&gen=$generation&event=${eventType.wireName}"
            """
            |    "${eventType.wireName}": [
            |      {
            |        "hooks": [
            |          {
            |            "type": "http",
            |            "url": "$url",
            |            "timeout": 5,
            |            "headers": {
            |              "Authorization": "Bearer $token"
            |            }
            |          }
            |        ]
            |      }
            |    ]
            """.trimMargin()
        }

        return "{\n  \"hooks\": {\n$entriesJson\n  }\n}\n"
    }

    private fun handleHookExchange(exchange: HttpExchange) {
        var responseSent = false
        try {
            if (isDisposed) {
                sendResponse(exchange, 503, "{}")
                responseSent = true
                return
            }

            if (!"POST".equals(exchange.requestMethod, ignoreCase = true)) {
                sendResponse(exchange, 405, "{}")
                responseSent = true
                return
            }

            if (exchange.requestURI.path != HOOK_PATH) {
                sendResponse(exchange, 404, "{}")
                responseSent = true
                return
            }

            if (!exchange.requestHeaders["Origin"].isNullOrEmpty()) {
                sendResponse(exchange, 403, "{}")
                responseSent = true
                return
            }

            val hostHeader = exchange.requestHeaders["Host"]?.singleOrNull()
            if (hostHeader != "127.0.0.1:$port") {
                sendResponse(exchange, 403, "{}")
                responseSent = true
                return
            }

            val params = try {
                parseQueryParams(exchange.requestURI.rawQuery)
            } catch (_: IllegalArgumentException) {
                sendResponse(exchange, 400, "{}")
                responseSent = true
                return
            }

            val sessionId = params["session"]
            val generation = params["gen"]?.toIntOrNull()
            if (sessionId.isNullOrBlank() || sessionId.contains(':') || generation == null || generation <= 0) {
                sendResponse(exchange, 400, "{}")
                responseSent = true
                return
            }

            val expectedAuthHeader = sessionTokens[tokenKey(sessionId, generation)]
            val authHeader = exchange.requestHeaders.getFirst("Authorization")
            val providedBytes = authHeader?.toByteArray(StandardCharsets.UTF_8) ?: ByteArray(0)
            if (expectedAuthHeader == null || !MessageDigest.isEqual(expectedAuthHeader, providedBytes)) {
                sendResponse(exchange, 401, "{}")
                responseSent = true
                return
            }

            val contentLengthHeaders = exchange.requestHeaders["Content-Length"]
            if (!contentLengthHeaders.isNullOrEmpty()) {
                if (contentLengthHeaders.size != 1) {
                    sendResponse(exchange, 400, "{}")
                    responseSent = true
                    return
                }
                val contentLength = contentLengthHeaders[0].trim().toLongOrNull()
                if (contentLength == null || contentLength < 0L) {
                    sendResponse(exchange, 400, "{}")
                    responseSent = true
                    return
                }
                if (contentLength > MAX_BODY_BYTES) {
                    sendResponse(exchange, 413, "{}")
                    responseSent = true
                    return
                }
            }

            val body = readBoundedBodyWithWatchdog(exchange)
            if (body == null) {
                sendResponse(exchange, 413, "{}")
                responseSent = true
                return
            }

            // Respond immediately so Claude Code never stalls waiting on UI/process scans.
            sendResponse(exchange, 200, "{}")
            responseSent = true

            val eventType = ClaudeHookEventType.fromWireName(params["event"])
            if (eventType != ClaudeHookEventType.UNKNOWN && !isDisposed) {
                val parsed = HookPayloadParser.parseHookPayload(body)
                val event = ClaudeHookEvent(
                    sessionId = sessionId,
                    generation = generation,
                    type = eventType,
                    notificationType = parsed.notificationType,
                    detail = parsed.detail,
                    isBackground = parsed.isBackground
                )
                try {
                    eventDispatcher.execute {
                        if (!isDisposed) {
                            try {
                                onEvent(event)
                            } catch (e: Exception) {
                                logger.debug("Error dispatching Claude hook event", e)
                            }
                        }
                    }
                } catch (_: RejectedExecutionException) {
                    // Server is shutting down
                }
            }
        } catch (e: Exception) {
            logger.debug("Error handling Claude hook callback", e)
            if (!responseSent) {
                try {
                    sendResponse(exchange, 500, "{}")
                } catch (_: Exception) {
                    // Ignore secondary send errors
                }
            }
        } finally {
            exchange.close()
        }
    }

    /**
     * Reads the request body in small chunks up to [MAX_BODY_BYTES], returning `null` if the
     * client sends more than [MAX_BODY_BYTES]. A scheduled watchdog closes stalled exchanges.
     */
    private fun readBoundedBodyWithWatchdog(exchange: HttpExchange): String? {
        val stream = exchange.requestBody ?: return ""
        val watchdogTask = readWatchdog.schedule(
            {
                try {
                    exchange.close()
                } catch (_: Exception) {
                }
            },
            READ_TIMEOUT_MS,
            TimeUnit.MILLISECONDS
        )
        try {
            val out = ByteArrayOutputStream(1024)
            val chunk = ByteArray(4096)
            var total = 0
            while (true) {
                val read = stream.read(chunk)
                if (read <= 0) break
                total += read
                if (total > MAX_BODY_BYTES) {
                    return null
                }
                out.write(chunk, 0, read)
            }
            return out.toString(StandardCharsets.UTF_8)
        } finally {
            watchdogTask.cancel(false)
        }
    }

    private fun sendResponse(exchange: HttpExchange, statusCode: Int, body: String) {
        val bytes = body.toByteArray(StandardCharsets.UTF_8)
        exchange.responseHeaders.set("Content-Type", "application/json")
        exchange.responseHeaders.set("Connection", "close")
        exchange.sendResponseHeaders(statusCode, bytes.size.toLong())
        exchange.responseBody.use { it.write(bytes) }
    }

    private fun createOwnerOnlyTempFile(): Path {
        val supportsPosix = FileSystems.getDefault().supportedFileAttributeViews().contains("posix")
        return if (supportsPosix) {
            val attrs = PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------"))
            Files.createTempFile(TEMP_FILE_PREFIX, TEMP_FILE_SUFFIX, attrs)
        } else {
            Files.createTempFile(TEMP_FILE_PREFIX, TEMP_FILE_SUFFIX)
        }
    }

    internal fun sweepStaleTempFiles(tmpDir: Path = Path.of(System.getProperty("java.io.tmpdir"))) {
        try {
            val cutoff = Instant.now().minus(Duration.ofHours(24))
            Files.list(tmpDir).use { stream ->
                stream
                    .filter { path ->
                        val name = path.fileName?.toString() ?: return@filter false
                        name.startsWith(TEMP_FILE_PREFIX) &&
                            name.endsWith(TEMP_FILE_SUFFIX) &&
                            Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)
                    }
                    .forEach { path ->
                        try {
                            val modified = Files.getLastModifiedTime(path, LinkOption.NOFOLLOW_LINKS).toInstant()
                            if (modified.isBefore(cutoff)) {
                                Files.deleteIfExists(path)
                            }
                        } catch (_: Exception) {
                            // Ignore locked or already-removed files
                        }
                    }
            }
        } catch (_: Exception) {
            // Best-effort cleanup
        }
    }

    override fun dispose() {
        val filesToDelete: List<Path>
        synchronized(lifecycleLock) {
            if (isDisposed) return
            isDisposed = true
            filesToDelete = tempFiles.toList()
            tempFiles.clear()
            tempFileToTokenKey.clear()
            sessionTokens.values.forEach { it.fill(0) }
            sessionTokens.clear()
        }
        try {
            server.stop(0)
        } catch (e: Exception) {
            logger.debug("Error stopping hook callback server", e)
        }
        httpExecutor.shutdownNow()
        eventDispatcher.shutdownNow()
        readWatchdog.shutdownNow()
        filesToDelete.forEach { path ->
            try {
                Files.deleteIfExists(path)
            } catch (_: Exception) {
                // Best-effort cleanup
            }
        }
    }

    companion object {
        const val HOOK_PATH = "/hook"
        private const val MAX_BODY_BYTES = 64 * 1024
        private const val READ_TIMEOUT_MS = 5_000L
        private const val TEMP_FILE_PREFIX = "claude-sessions-hook-"
        private const val TEMP_FILE_SUFFIX = ".json"

        private fun tokenKey(sessionId: String, generation: Int): String = "$sessionId:$generation"

        private fun generateToken(): String {
            val bytes = ByteArray(32)
            SecureRandom().nextBytes(bytes)
            return bytes.joinToString("") { "%02x".format(it) }
        }

        internal fun parseQueryParams(rawQuery: String?): Map<String, String> {
            if (rawQuery.isNullOrBlank()) return emptyMap()
            val result = LinkedHashMap<String, String>()
            for (pair in rawQuery.split('&')) {
                if (pair.isEmpty()) continue
                val idx = pair.indexOf('=')
                if (idx <= 0) continue
                val key = URLDecoder.decode(pair.substring(0, idx), StandardCharsets.UTF_8)
                val value = URLDecoder.decode(pair.substring(idx + 1), StandardCharsets.UTF_8)
                result[key] = value
            }
            return result
        }
    }
}
