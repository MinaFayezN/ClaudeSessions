/*
 * Copyright (C) 2026 Mina Fayez
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */
package dev.mina.claudesessions.terminal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OscTitleExtractorTest {

    @Test
    fun extractsOsc0AndOsc2AcrossChunkBoundaries() {
        val titles = mutableListOf<String>()
        val extractor = OscTitleExtractor { titles.add(it) }

        val chunk1 = "normal output \u001B]0;⠋ Fix auth".toCharArray()
        val chunk2 = " bug\u0007 trailing \u001B]2;✳ Refactor login\u001B\\".toCharArray()

        extractor.feed(chunk1, 0, chunk1.size)
        assertEquals(emptyList<String>(), titles)

        extractor.feed(chunk2, 0, chunk2.size)
        assertEquals(listOf("Fix auth bug", "Refactor login"), titles)
    }

    @Test
    fun ignoresGenericTitlesAndTruncatesLongOnes() {
        val titles = mutableListOf<String>()
        val extractor = OscTitleExtractor { titles.add(it) }

        val input = "\u001B]0;Claude Code\u0007\u001B]0;This is a very long Claude session title that exceeds thirty two characters\u0007"
        val chars = input.toCharArray()
        extractor.feed(chars, 0, chars.size)

        assertEquals(1, titles.size)
        assertEquals(32, titles[0].length)
        assertTrue(titles[0].endsWith("…"))
    }

    @Test
    fun stripsControlAndUnicodeBidiOverrideCharactersAndHandlesDoubleEsc() {
        val titles = mutableListOf<String>()
        val extractor = OscTitleExtractor { titles.add(it) }

        val input = "\u001B]0;Safe\u202ETitle\u0001\u007F\u001B\u001B]2;Recovered\u0007"
        val chars = input.toCharArray()
        extractor.feed(chars, 0, chars.size)

        // First OSC was aborted by ESC ESC ], second OSC succeeded
        assertEquals(listOf("Recovered"), titles)

        // Direct sanitizeTitle check for BiDi & ISO control stripping
        assertEquals("SafeTitle", OscTitleExtractor.sanitizeTitle("Safe\u202E\u2066\u0000\u001FTitle"))
    }
}
