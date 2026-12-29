package io.github.belkaalyenka.event

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject

/** Потолок репозитория — защита инварианта. Политику (200 / 5000) задаёт маршрут. */
const val EVENT_MAX_LIMIT = 10_000

@Serializable
data class StoredEvent(
    val id: Long,
    val kind: String,
    val device: String?,
    val payload: JsonObject,
    val createdAt: Long
)

@Serializable
data class EventPage(val items: List<StoredEvent>, val total: Long, val limit: Int, val offset: Int)

@Serializable
data class EventMeta(val kinds: List<String>, val devices: List<String>, val dbState: String)

@Serializable
data class PurgeRequest(val days: Int = 30)

@Serializable
data class PurgeResult(val eventsDeleted: Int, val alarmsDeleted: Int, val days: Int)

data class EventQuery(
    val kind: String? = null,
    val device: String? = null,
    val search: String? = null,
    val from: Long? = null,
    val to: Long? = null,
    val newestFirst: Boolean = true,
    val limit: Int = 50,
    val offset: Int = 0
)

interface EventRepository {
    suspend fun record(kind: String, device: String?, payloadJson: String)
    suspend fun query(q: EventQuery): EventPage
    suspend fun kinds(): List<String>
    suspend fun devices(): List<String>
    suspend fun purgeEvents(days: Int): Int
}

internal fun escapeLike(value: String): String =
    value.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")

internal fun matches(e: StoredEvent, q: EventQuery): Boolean {
    if (q.kind != null && e.kind != q.kind) return false
    if (q.device != null && e.device != q.device) return false
    if (q.from != null && e.createdAt < q.from) return false
    if (q.to != null && e.createdAt > q.to) return false
    if (!q.search.isNullOrBlank()) {
        val hay = "${e.kind} ${e.device ?: ""} ${e.payload}".lowercase()
        if (!hay.contains(q.search.lowercase())) return false
    }
    return true
}

internal fun parsePayload(text: String): JsonObject =
    runCatching { Json.parseToJsonElement(text).jsonObject }.getOrElse { JsonObject(emptyMap()) }

class InMemoryEventRepository(private val capacity: Int = 2000) : EventRepository {

    init {
        require(capacity > 0) { "capacity must be positive, got $capacity" }
    }

    private val lock = Any()
    private var seq = 0L
    private val items = ArrayDeque<StoredEvent>()

    override suspend fun record(kind: String, device: String?, payloadJson: String) {
        val parsed = parsePayload(payloadJson)
        synchronized(lock) {
            val event = StoredEvent(++seq, kind, device, parsed, System.currentTimeMillis())
            items.addLast(event)
            while (items.size > capacity) items.removeFirst()
        }
    }

    override suspend fun query(q: EventQuery): EventPage = synchronized(lock) {
        val limit = q.limit.coerceIn(1, EVENT_MAX_LIMIT)
        val offset = q.offset.coerceAtLeast(0)
        val filtered = items.filter { matches(it, q) }
        val ordered = if (q.newestFirst) filtered.asReversed() else filtered
        EventPage(ordered.drop(offset).take(limit), filtered.size.toLong(), limit, offset)
    }

    override suspend fun kinds(): List<String> = synchronized(lock) { items.map { it.kind }.distinct().sorted() }

    override suspend fun devices(): List<String> =
        synchronized(lock) { items.mapNotNull { it.device }.distinct().sorted() }

    override suspend fun purgeEvents(days: Int): Int = synchronized(lock) {
        val safeDays = days.coerceAtLeast(1)
        val cutoff = System.currentTimeMillis() - safeDays * 86_400_000L
        val before = items.size
        items.removeAll { it.createdAt < cutoff }
        before - items.size
    }
}