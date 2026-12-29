package io.github.belkaalyenka.event

import io.github.belkaalyenka.db.Database
import java.sql.ResultSet
import java.sql.Timestamp

class PostgresEventRepository : EventRepository {

    override suspend fun record(kind: String, device: String?, payloadJson: String) {
        Database.require { conn ->
            conn.prepareStatement("INSERT INTO events (kind, device_id, payload) VALUES (?, ?, ?::jsonb)").use { ps ->
                ps.setString(1, kind)
                ps.setString(2, device)
                ps.setString(3, payloadJson)
                ps.executeUpdate()
            }
        }
    }

    override suspend fun query(q: EventQuery): EventPage = Database.require { conn ->
        val limit = q.limit.coerceIn(1, EVENT_MAX_LIMIT)
        val offset = q.offset.coerceAtLeast(0)
        val (where, args) = where(q)

        val total = conn.prepareStatement("SELECT count(*) FROM events$where").use { ps ->
            args.forEachIndexed { i, a -> ps.setObject(i + 1, a) }
            ps.executeQuery().use { rs -> rs.next(); rs.getLong(1) }
        }

        val order = if (q.newestFirst) "DESC" else "ASC"
        val items = conn.prepareStatement(
            "SELECT id, kind, device_id, payload::text, created_at FROM events$where " +
                    "ORDER BY created_at $order, id $order LIMIT ? OFFSET ?"
        ).use { ps ->
            args.forEachIndexed { i, a -> ps.setObject(i + 1, a) }
            ps.setInt(args.size + 1, limit)
            ps.setInt(args.size + 2, offset)
            ps.executeQuery().use { rs -> read(rs) }
        }
        EventPage(items, total, limit, offset)
    }

    override suspend fun kinds(): List<String> = Database.require { conn ->
        conn.prepareStatement("SELECT DISTINCT kind FROM events ORDER BY kind").use { ps ->
            ps.executeQuery().use { rs -> mutableListOf<String>().also { while (rs.next()) it += rs.getString(1) } }
        }
    }

    override suspend fun devices(): List<String> = Database.require { conn ->
        conn.prepareStatement(
            "SELECT DISTINCT device_id FROM events WHERE device_id IS NOT NULL ORDER BY device_id"
        ).use { ps ->
            ps.executeQuery().use { rs -> mutableListOf<String>().also { while (rs.next()) it += rs.getString(1) } }
        }
    }

    override suspend fun purgeEvents(days: Int): Int = Database.require { conn ->
        val safeDays = days.coerceAtLeast(1)
        conn.prepareStatement("DELETE FROM events WHERE created_at < now() - (?::int * interval '1 day')").use { ps ->
            ps.setInt(1, safeDays)
            ps.executeUpdate()
        }
    }


    private fun where(q: EventQuery): Pair<String, List<Any?>> {
        val clauses = mutableListOf<String>()
        val args = mutableListOf<Any?>()
        if (q.kind != null) { clauses += "kind = ?"; args += q.kind }
        if (q.device != null) { clauses += "device_id = ?"; args += q.device }
        if (q.from != null) { clauses += "created_at >= ?"; args += Timestamp(q.from) }
        if (q.to != null) { clauses += "created_at <= ?"; args += Timestamp(q.to) }
        if (!q.search.isNullOrBlank()) {
            clauses += "(kind ILIKE ? ESCAPE '\\' OR device_id ILIKE ? ESCAPE '\\' OR payload::text ILIKE ? ESCAPE '\\')"
            val escaped = escapeLike(q.search)
            repeat(3) { args += "%$escaped%" }
        }
        return (if (clauses.isEmpty()) "" else " WHERE " + clauses.joinToString(" AND ")) to args
    }

    private fun read(rs: ResultSet): List<StoredEvent> {
        val out = mutableListOf<StoredEvent>()
        while (rs.next()) {
            out += StoredEvent(
                id = rs.getLong("id"),
                kind = rs.getString("kind"),
                device = rs.getString("device_id"),
                payload = parsePayload(rs.getString(4)),
                createdAt = rs.getTimestamp("created_at").time
            )
        }
        return out
    }
}