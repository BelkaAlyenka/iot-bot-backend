package io.github.belkaalyenka.alarm

import kotlinx.serialization.Serializable
import org.slf4j.LoggerFactory
import java.util.concurrent.ConcurrentHashMap

@Serializable
data class Alarm(
    val alarmId: String,
    val device: String,
    val battery: Int?,
    val receivedAt: Long,
    val state: String
)

object AlarmRegistry {

    private const val MAX_ALARMS = 500

    private val logger = LoggerFactory.getLogger(AlarmRegistry::class.java)
    private val alarms = ConcurrentHashMap<String, Alarm>()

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