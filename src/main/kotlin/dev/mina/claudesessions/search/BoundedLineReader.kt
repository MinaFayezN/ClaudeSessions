/*
 * Copyright (C) 2026 Mina Fayez
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */
package dev.mina.claudesessions.search

import java.io.BufferedReader

/**
 * Reads lines from a [BufferedReader] while bounding per-line memory allocation to [maxChars].
 * Any characters past [maxChars] on an oversized line (e.g. a multi-megabyte base64 payload)
 * are discarded until the next newline without allocating heap memory.
 */
object BoundedLineReader {
    const val DEFAULT_MAX_LINE_CHARS = 262_144

    fun readLine(reader: BufferedReader, maxChars: Int = DEFAULT_MAX_LINE_CHARS): String? {
        val sb = StringBuilder(256)
        var sawAny = false
        while (true) {
            val ch = reader.read()
            if (ch == -1) {
                return if (sawAny) sb.toString() else null
            }
            sawAny = true
            if (ch == '\n'.code) {
                break
            }
            if (ch == '\r'.code) {
                reader.mark(1)
                val next = reader.read()
                if (next != '\n'.code && next != -1) {
                    reader.reset()
                }
                break
            }
            if (sb.length < maxChars) {
                sb.append(ch.toChar())
            }
        }
        return sb.toString()
    }
}
