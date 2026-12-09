package io.github.belkaalyenka.audio

import kotlin.test.*

class AudioHardeningTest {

    @Test
    fun `finish twice throws`() {
        val a = AudioAssembler(16000)
        a.append(ByteArray(100))
        a.finish()
        assertFailsWith<IllegalStateException> { a.finish() }
    }

    @Test
    fun `append after finish throws`() {
        val a = AudioAssembler(16000)
        a.finish()
        assertFailsWith<IllegalStateException> { a.append(ByteArray(2)) }
    }

    @Test
    fun `odd byte count rejected`() {
        val a = AudioAssembler(16000)
        a.append(ByteArray(3))
        assertFailsWith<IllegalStateException> { a.finish() }
    }

    @Test
    fun `empty chunk ignored`() {
        val a = AudioAssembler(16000)
        a.append(ByteArray(0))
        assertEquals(0, a.receivedChunks)
    }

    @Test
    fun `duration computed from bytes`() {
        val a = AudioAssembler(16000)
        a.append(ByteArray(32000)) // 1 сек
        assertEquals(1.0, a.finish().durationSec, 1e-9)
    }

    @Test
    fun `wav header is 44 bytes and little endian rate`() {
        val pcm = ByteArray(32000)
        val wav = WavWriter.build(AssembledAudio(pcm, 16000, 1.0))
        assertEquals(44 + pcm.size, wav.size)
        assertEquals("RIFF", String(wav.copyOfRange(0, 4), Charsets.US_ASCII))
        // rate по смещению 24, little-endian: 16000 = 0x3E80
        assertEquals(0x80.toByte(), wav[24])
        assertEquals(0x3E.toByte(), wav[25])
    }

    @Test
    fun `collector ignores end and chunks without start`() {
        assertNull(AudioCollector.onEnd())
        AudioCollector.onData(ByteArray(10))
        assertFalse(AudioCollector.isSessionActive())
    }

    @Test
    fun `collector drops empty session`() {
        AudioCollector.onStart(16000)
        assertNull(AudioCollector.onEnd())
    }
}