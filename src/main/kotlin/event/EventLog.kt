package io.github.belkaalyenka.event

import io.github.belkaalyenka.alarm.AlarmRepository
import io.github.belkaalyenka.config.AppConfig
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.slf4j.LoggerFactory
import java.util.concurrent.atomic.AtomicLong

/** Пишем журнал в фоне: broadcast не должен ждать БД. Переполнение — теряем событие, не блокируем. */
object EventLog {

    private val logger = LoggerFactory.getLogger(EventLog::class.java)

    @Volatile private var scope: CoroutineScope? = null
    @Volatile private var channel: Channel<String>? = null

    private val dropped = AtomicLong(0)
    private val skipKinds = setOf("BOT_TELEMETRY")
    private const val TELEMETRY_MARKER = "\"type\":\"BOT_TELEMETRY\""

    fun start(repository: EventRepository, alarms: AlarmRepository) {
        stop()

        val ch = Channel<String>(AppConfig.eventBufferSize)
        val sc = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        channel = ch
        scope = sc

        sc.launch {
            for (payload in ch) {
                try {
                    val json = Json.parseToJsonElement(payload).jsonObject
                    val kind = json["type"]?.jsonPrimitive?.contentOrNull ?: continue
                    if (kind in skipKinds) continue
                    val device = json["device"]?.jsonPrimitive?.contentOrNull
                    repository.record(kind, device, payload)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    logger.warn("⚠️ Событие не записано в журнал: ${e.message}")
                }
            }
        }

        sc.launch {
            while (isActive) {
                delay(6 * 60 * 60 * 1000L)      // раз в 6 часов
                try {
                    val deletedEvents = repository.purgeEvents(AppConfig.eventRetentionDays)
                    val deletedAlarms = alarms.purgeAccepted(AppConfig.alarmRetentionDays)
                    if (deletedEvents > 0 || deletedAlarms > 0) {
                        logger.info("🧹 Retention: удалено событий $deletedEvents, принятых тревог $deletedAlarms")
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    logger.warn("⚠️ Retention не выполнен: ${e.message}")
                }
            }
        }

        logger.info("📜 Журнал событий запущен (буфер ${AppConfig.eventBufferSize}, retention ${AppConfig.eventRetentionDays} дн)")
    }

    fun offer(payloadJson: String) {
        if (payloadJson.contains(TELEMETRY_MARKER)) return
        val ch = channel ?: return
        if (!ch.trySend(payloadJson).isSuccess) {
            val n = dropped.incrementAndGet()
            if (n % 100 == 1L) logger.warn("⚠️ Буфер журнала полон, потеряно событий: $n")
        }
    }

    fun stop() {
        channel?.close()
        channel = null
        scope?.cancel()
        scope = null
    }
}