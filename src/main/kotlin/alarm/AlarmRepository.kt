package io.github.belkaalyenka.alarm

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.util.concurrent.ConcurrentHashMap

@Serializable
enum class AlarmState(val wire: String) {
    @SerialName("received") RECEIVED("received"),
    @SerialName("accepted") ACCEPTED("accepted");

    companion object {
        /** Неизвестное состояние трактуем как тревогу: лучше показать лишнее, чем спрятать. */
        fun fromWire(value: String): AlarmState =
            entries.firstOrNull { it.wire == value } ?: RECEIVED
    }
}

@Serializable
data class Alarm(
    val alarmId: String,
    val device: String,
    val battery: Int?,
    val receivedAt: Long,
    val state: AlarmState,
    val acceptedAt: Long? = null
)

enum class AcceptOutcome { ACCEPTED, ALREADY_ACCEPTED, NOT_FOUND }

/**
 * Контракт для всех реализаций:
 * — register возвращает false для дубля по alarmId (идемпотентность);
 * — accept повторный вызов даёт ALREADY_ACCEPTED, без побочных эффектов;
 * — unattended выдаёт каждую тревогу ровно один раз;
 * — списки всегда отсортированы по receivedAt по убыванию (новые первыми).
 */
interface AlarmRepository {
    suspend fun register(alarm: Alarm): Boolean
    suspend fun accept(alarmId: String, acceptedAt: Long = System.currentTimeMillis()): AcceptOutcome
    suspend fun active(): List<Alarm>
    suspend fun unattended(timeoutMs: Long, now: Long = System.currentTimeMillis()): List<Alarm>
    suspend fun all(): List<Alarm>
    suspend fun purgeAccepted(days: Int): Int
}

class InMemoryAlarmRepository : AlarmRepository {

    private val alarms = ConcurrentHashMap<String, Alarm>()
    private val escalated = ConcurrentHashMap.newKeySet<String>()

    override suspend fun register(alarm: Alarm): Boolean {
        if (alarms.putIfAbsent(alarm.alarmId, alarm) != null) return false
        while (alarms.size > MAX_ALARMS) {
            val victim = alarms.values.filter { it.state == AlarmState.ACCEPTED }.minByOrNull { it.receivedAt }
                ?: alarms.values.minByOrNull { it.receivedAt }
                ?: break
            alarms.remove(victim.alarmId)
            escalated.remove(victim.alarmId)
        }
        return true
    }

    override suspend fun accept(alarmId: String, acceptedAt: Long): AcceptOutcome {
        var outcome = AcceptOutcome.NOT_FOUND
        alarms.computeIfPresent(alarmId) { _, alarm ->
            if (alarm.state == AlarmState.ACCEPTED) {
                outcome = AcceptOutcome.ALREADY_ACCEPTED
                alarm
            } else {
                outcome = AcceptOutcome.ACCEPTED
                escalated.remove(alarmId)
                alarm.copy(state = AlarmState.ACCEPTED, acceptedAt = acceptedAt)
            }
        }
        return outcome
    }

    override suspend fun purgeAccepted(days: Int): Int {
        val cutoff = System.currentTimeMillis() - days * 86_400_000L
        val victims = alarms.values.filter { it.state == AlarmState.ACCEPTED && (it.acceptedAt ?: 0) < cutoff }
        victims.forEach { alarms.remove(it.alarmId); escalated.remove(it.alarmId) }
        return victims.size
    }

    override suspend fun active(): List<Alarm> =
        alarms.values.filter { it.state != AlarmState.ACCEPTED }.sortedByDescending { it.receivedAt }

    override suspend fun unattended(timeoutMs: Long, now: Long): List<Alarm> =
        alarms.values
            .filter { it.state == AlarmState.RECEIVED && now - it.receivedAt > timeoutMs }
            .filter { escalated.add(it.alarmId) }
            .sortedByDescending { it.receivedAt }

    override suspend fun all(): List<Alarm> = alarms.values.sortedByDescending { it.receivedAt }

    companion object { private const val MAX_ALARMS = 500 }
}