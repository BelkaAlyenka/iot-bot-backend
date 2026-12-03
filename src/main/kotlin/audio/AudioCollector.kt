package io.github.belkaalyenka.audio

import org.slf4j.LoggerFactory

object AudioCollector {

    private val logger = LoggerFactory.getLogger(AudioCollector::class.java)

    // 10 сек при 16 кГц/16 бит/моно = 320 000 байт. Потолок защиты от OOM.
    private const val MAX_SESSION_BYTES = 320_000
    // Нет данных 30 сек → сессия считается мёртвой (плата ребутнулась/умерла).
    private const val STALE_SESSION_MS = 30_000L

    private var current: AudioAssembler? = null
    private var expectedChunks: Int? = null
    private var sessionId: String? = null
    private var lastActivityAt: Long = 0

    @Synchronized
    fun onStart(sampleRate: Int, expected: Int? = null, id: String? = null, device: String? = null) {
        sweepStaleLocked()
        if (current != null) {
            logger.warn("⚠️ Новый start пришёл до end предыдущей сессии — старая отброшена")
        }
        current = AudioAssembler(sampleRate)
        expectedChunks = expected
        sessionId = id
        lastActivityAt = System.currentTimeMillis()
        logger.info("🎙️ Начата аудиосессия id=$sessionId device=$device rate=$sampleRate expected=$expected")
    }

    @Synchronized
    fun onData(chunk: ByteArray) {
        sweepStaleLocked()
        val assembler = current
        if (assembler == null) {
            logger.warn("⚠️ Кусочек аудио без активной сессии — игнорируем (${chunk.size} байт)")
            return
        }
        if (assembler.sizeBytes + chunk.size > MAX_SESSION_BYTES) {
            logger.warn("⚠️ Сессия $sessionId превысила лимит $MAX_SESSION_BYTES байт — сбрасываем (защита от OOM)")
            current = null
            expectedChunks = null
            return
        }
        assembler.append(chunk)
        lastActivityAt = System.currentTimeMillis()
    }

    @Synchronized
    fun onEnd(): SavedAudio? {
        val assembler = current
        if (assembler == null) {
            logger.warn("⚠️ end без активной сессии — игнорируем")
            return null
        }
        current = null
        val expected = expectedChunks
        expectedChunks = null

        if (assembler.sizeBytes == 0) {
            logger.warn("⚠️ Сессия завершена без аудиоданных (0 байт) — не сохраняем")
            return null
        }

        val complete = expected == null || assembler.receivedChunks == expected
        if (!complete) {
            logger.warn("⚠️ Сессия $sessionId НЕПОЛНАЯ: ожидали $expected кусочков, получили ${assembler.receivedChunks}")
        }

        val audio = assembler.finish()
        logger.info("✅ Сессия $sessionId завершена: кусочков=${assembler.receivedChunks}, байт=${audio.pcm.size}, complete=$complete")
        return AudioStorage.save(audio, complete)
    }

    /** Вызывается периодическим уборщиком из MqttService. */
    @Synchronized
    fun sweepStale() = sweepStaleLocked()

    @Synchronized
    fun isSessionActive(): Boolean = current != null

    private fun sweepStaleLocked() {
        if (current != null && System.currentTimeMillis() - lastActivityAt > STALE_SESSION_MS) {
            logger.warn("⚠️ Сессия $sessionId протухла (нет данных ${STALE_SESSION_MS / 1000}с) — сбрасываем")
            current = null
            expectedChunks = null
        }
    }
}
