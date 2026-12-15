package io.github.belkaalyenka.video

import kotlinx.coroutines.channels.Channel
import org.slf4j.LoggerFactory
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicLong
import io.github.belkaalyenka.config.AppConfig

object VideoHub {

    private val logger = LoggerFactory.getLogger(VideoHub::class.java)
    private val subscribers = CopyOnWriteArrayList<Channel<ByteArray>>()

    @Volatile var latestFrame: ByteArray? = null
        private set
    @Volatile var lastFrameAt: Long = 0
        private set

    private val received = AtomicLong(0)
    private val dropped = AtomicLong(0)

    val framesReceived: Long get() = received.get()
    val framesDropped: Long get() = dropped.get()
    val viewers: Int get() = subscribers.size

    /**
     * Хаб сам создаёт канал: тип CONFLATED гарантирован конструкцией.
     * onUndeliveredElement считает кадры, вытесненные более свежими.
     */
    fun subscribe(): Channel<ByteArray> {
        val ch = Channel<ByteArray>(Channel.CONFLATED) { dropped.incrementAndGet() }
        subscribers.add(ch)
        logger.info("📹 Зритель подключился (всего: ${subscribers.size})")
        return ch
    }

    /** Владение ресурсом у хаба: снял с рассылки → закрыл. */
    fun unsubscribe(ch: Channel<ByteArray>) {
        if (subscribers.remove(ch)) {
            ch.close()
            logger.info("📹 Зритель отключился (всего: ${subscribers.size})")
        }
    }

    fun publish(frame: ByteArray) {
        latestFrame = frame
        lastFrameAt = System.currentTimeMillis()
        received.incrementAndGet()
        subscribers.forEach { it.trySend(frame) }
    }

    fun hasSignal(): Boolean =
        lastFrameAt != 0L &&
                System.currentTimeMillis() - lastFrameAt < AppConfig.videoSignalTimeoutMs
}