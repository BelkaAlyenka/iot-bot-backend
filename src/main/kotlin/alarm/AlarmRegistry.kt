package io.github.belkaalyenka.alarm

import kotlinx.serialization.Serializable
import org.slf4j.LoggerFactory
import java.util.concurrent.ConcurrentHashMap

const val STATE_RECEIVED = "received"
const val STATE_ACCEPTED = "accepted"

@Serializable
data class Alarm(
    val alarmId: String,
    val device: String,
    val battery: Int?,
    val receivedAt: Long,
    val state: String,
    val acceptedAt: Long? = null
)

enum class AcceptOutcome { ACCEPTED, ALREADY_ACCEPTED, NOT_FOUND }

object AlarmRegistry {

    private const val MAX_ALARMS = 500

    private val logger = LoggerFactory.getLogger(AlarmRegistry::class.java)
    private val alarms = ConcurrentHashMap<String, Alarm>()
    private val escalated = ConcurrentHashMap.newKeySet<String>()

    /** Атомарный переход received → accepted. Повторное подтверждение — no-op. */
    fun accept(alarmId: String): AcceptOutcome {
        var outcome = AcceptOutcome.NOT_FOUND
        alarms.computeIfPresent(alarmId) { _, alarm ->
            if (alarm.state == STATE_ACCEPTED) {
                outcome = AcceptOutcome.ALREADY_ACCEPTED
                alarm
            } else {
                outcome = AcceptOutcome.ACCEPTED
                escalated.remove(alarmId)
                alarm.copy(state = STATE_ACCEPTED, acceptedAt = System.currentTimeMillis())
            }
        }
        return outcome
    }

    /** Тревоги, ждущие ответа дольше таймаута. Каждая попадает сюда ровно один раз. */
    fun unattendedForEscalation(timeoutMs: Long): List<Alarm> {
        val now = System.currentTimeMillis()
        return alarms.values
            .filter { it.state == STATE_RECEIVED && now - it.receivedAt > timeoutMs }
            .filter { escalated.add(it.alarmId) }   // add вернёт true только в первый раз
    }

    /** @return true — тревога новая, false — дубль (QoS 1 мог доставить повторно). */
    fun register(alarm: Alarm): Boolean {
        val previous = alarms.putIfAbsent(alarm.alarmId, alarm)
        if (previous != null) {
            logger.warn("⚠️ Дубль тревоги ${alarm.alarmId} от ${alarm.device} — игнорируем")
            return false
        }
        if (alarms.size > MAX_ALARMS) {
            alarms.values.minByOrNull { it.receivedAt }?.let { alarms.remove(it.alarmId) }
        }
        logger.warn("🚨 ТРЕВОГА от ${alarm.device} (id=${alarm.alarmId}, батарея=${alarm.battery ?: "?"}%)")
        return true
    }

    fun active(): List<Alarm> =
        alarms.values.filter { it.state != "accepted" }.sortedByDescending { it.receivedAt }

    fun get(alarmId: String): Alarm? = alarms[alarmId]
}