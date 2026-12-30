/*
 * Copyright (c) 2026 DrEsmaily (SyncMe Project).
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.voiceplayer.impl.transcription

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class TinyAsrTranscriptAssemblerTest {
    @Test
    fun `joins English words and handles paragraph breaks without stray spaces`() {
        val assembler = TinyAsrTranscriptAssembler()
        assembler.appendJsonChunk("""[{"text":"Hello","start":0.0,"end":0.3},{"text":",","start":0.3,"end":0.4,"join":true}]""")
        assembler.appendJsonChunk("""[{"text":"world.","start":0.5,"end":0.9},{"text":"\n\n","start":0.9,"end":1.0,"join":true},{"text":"Next","start":1.1,"end":1.3},{"text":"line.","start":1.4,"end":1.6}]""")
        assertThat(assembler.currentText()).isEqualTo("Hello, world.\n\nNext line.")
    }

    @Test
    fun `assembles Persian chunks cleanly and detects RTL`() {
        val assembler = TinyAsrTranscriptAssembler()
        assembler.appendJsonChunk("""[{"text":"سلام،","start":0.0,"end":0.4},{"text":"حالت","start":0.4,"end":0.7},{"text":"چطوره؟","start":0.7,"end":1.1}]""")
        val text = assembler.currentText()
        assertThat(text).isEqualTo("سلام، حالت چطوره؟")
        assertThat(TinyAsrTranscriptAssembler.isRtlLanguage("fa", text)).isTrue()
        assertThat(TinyAsrTranscriptAssembler.isRtlLanguage(null, text)).isTrue()
        assertThat(TinyAsrTranscriptAssembler.isRtlLanguage("en", "Hello world")).isFalse()
    }

    @Test
    fun `ignores blank or malformed chunks safely`() {
        val assembler = TinyAsrTranscriptAssembler()
        assertThat(assembler.appendJsonChunk("")).isFalse()
        assertThat(assembler.appendJsonChunk("{bad json")).isFalse()
        assertThat(assembler.currentText()).isEmpty()
    }
}
