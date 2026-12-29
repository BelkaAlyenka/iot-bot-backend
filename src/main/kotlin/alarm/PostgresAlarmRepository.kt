package io.github.belkaalyenka.alarm

import io.github.belkaalyenka.db.Database
import java.sql.ResultSet
import java.sql.Timestamp

class PostgresAlarmRepository : AlarmRepository {

    override suspend fun register(alarm: Alarm): Boolean = Database.require { conn ->
        conn.prepareStatement(
            """
            INSERT INTO alarms (alarm_id, device_id, battery, state, received_at, accepted_at)
            VALUES (?, ?, ?, ?, ?, ?)
            ON CONFLICT (alarm_id) DO NOTHING
            """.trimIndent()
        ).use { ps ->
            ps.setString(1, alarm.alarmId)
            ps.setString(2, alarm.device)
            ps.setObject(3, alarm.battery)
            ps.setString(4, alarm.state.wire)
            ps.setTimestamp(5, Timestamp(alarm.receivedAt))
            ps.setTimestamp(6, alarm.acceptedAt?.let { Timestamp(it) })
            ps.executeUpdate() > 0
        }
    }

    override suspend fun accept(alarmId: String, acceptedAt: Long): AcceptOutcome = Database.require { conn ->
        val updated = conn.prepareStatement(
            "UPDATE alarms SET state = ?, accepted_at = ? WHERE alarm_id = ? AND state <> ?"
        ).use { ps ->
            ps.setString(1, AlarmState.ACCEPTED.wire)
            ps.setTimestamp(2, Timestamp(acceptedAt))   // ← время клика, не время долива
            ps.setString(3, alarmId)
            ps.setString(4, AlarmState.ACCEPTED.wire)
            ps.executeUpdate()
        }
        if (updated > 0) return@require AcceptOutcome.ACCEPTED

        val state = conn.prepareStatement("SELECT state FROM alarms WHERE alarm_id = ?").use { ps ->
            ps.setString(1, alarmId)
            ps.executeQuery().use { rs -> if (rs.next()) rs.getString(1) else null }
        }
        if (state == null) AcceptOutcome.NOT_FOUND else AcceptOutcome.ALREADY_ACCEPTED
    }

    override suspend fun purgeAccepted(days: Int): Int = Database.require { conn ->
        conn.prepareStatement(
            "DELETE FROM alarms WHERE state = ? AND accepted_at < now() - (?::int * interval '1 day')"
        ).use { ps ->
            ps.setString(1, AlarmState.ACCEPTED.wire); ps.setInt(2, days); ps.executeUpdate()
        }
    }

    override suspend fun active(): List<Alarm> = Database.require { conn ->
        conn.prepareStatement("$SELECT WHERE state <> ? ORDER BY received_at DESC").use { ps ->
            ps.setString(1, AlarmState.ACCEPTED.wire)
            ps.executeQuery().use { rs -> readAll(rs) }
        }
    }

    override suspend fun all(): List<Alarm> = Database.require { conn ->
        conn.prepareStatement("$SELECT ORDER BY received_at DESC").use { ps ->
            ps.executeQuery().use { rs -> readAll(rs) }
        }
    }

    /** Атомарно: пометить и выдать. RETURNING гарантирует «ровно один раз». */
    override suspend fun unattended(timeoutMs: Long, now: Long): List<Alarm> = Database.require { conn ->
        conn.prepareStatement(
            """
            UPDATE alarms SET escalated_at = now()
            WHERE state = ? AND escalated_at IS NULL
              AND received_at < ?::timestamptz - (?::bigint * interval '1 millisecond')
            RETURNING alarm_id, device_id, battery, state, received_at, accepted_at
            """.trimIndent()
        ).use { ps ->
            ps.setString(1, AlarmState.RECEIVED.wire)
            ps.setTimestamp(2, Timestamp(now))     // ← часы приложения, как и received_at
            ps.setLong(3, timeoutMs)
            ps.executeQuery().use { rs -> readAll(rs) }.sortedByDescending { it.receivedAt }
        }
    }

    private fun readAll(rs: ResultSet): List<Alarm> {
        val out = mutableListOf<Alarm>()
        while (rs.next()) {
            val battery = rs.getInt("battery").let { if (rs.wasNull()) null else it }
            out.add(
                Alarm(
                    alarmId = rs.getString("alarm_id"),
                    device = rs.getString("device_id"),
                    battery = battery,
                    receivedAt = rs.getTimestamp("received_at").time,
                    state = AlarmState.fromWire(rs.getString("state")),
                    acceptedAt = rs.getTimestamp("accepted_at")?.time
                )
            )
        }
        return out
    }

    private companion object {
        const val SELECT =
            "SELECT alarm_id, device_id, battery, state, received_at, accepted_at FROM alarms"
    }
}