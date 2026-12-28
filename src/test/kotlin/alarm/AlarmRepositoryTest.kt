package io.github.belkaalyenka.alarm

import kotlinx.coroutines.runBlocking
import kotlin.test.*

class AlarmRepositoryTest {

    private fun alarm(
        id: String,
        at: Long = System.currentTimeMillis(),
        state: AlarmState = AlarmState.RECEIVED
    ) = Alarm(id, "test", 80, at, state)

    // ---------- фейки: то, зачем нужен интерфейс ----------

    private class BrokenDb : AlarmRepository {
        override suspend fun register(alarm: Alarm): Boolean = throw IllegalStateException("db down")
        override suspend fun accept(alarmId: String, acceptedAt: Long): AcceptOutcome = throw IllegalStateException("db down")
        override suspend fun active(): List<Alarm> = throw IllegalStateException("db down")
        override suspend fun unattended(timeoutMs: Long, now: Long): List<Alarm> = throw IllegalStateException("db down")
        override suspend fun all(): List<Alarm> = throw IllegalStateException("db down")
    }

    private class ToggleDb : AlarmRepository {
        var up = true
        val store = InMemoryAlarmRepository()
        private fun guard() { if (!up) throw IllegalStateException("db down") }
        override suspend fun register(alarm: Alarm): Boolean { guard(); return store.register(alarm) }
        override suspend fun accept(alarmId: String, acceptedAt: Long): AcceptOutcome { guard(); return store.accept(alarmId, acceptedAt) }
        override suspend fun active(): List<Alarm> { guard(); return store.active() }
        override suspend fun unattended(timeoutMs: Long, now: Long): List<Alarm> { guard(); return store.unattended(timeoutMs, now) }
        override suspend fun all(): List<Alarm> { guard(); return store.all() }
    }

    // ---------- InMemory: базовый контракт ----------

    @Test fun `duplicate is ignored`() = runBlocking {
        val repo = InMemoryAlarmRepository()
        assertTrue(repo.register(alarm("a")))
        assertFalse(repo.register(alarm("a")))
    }

    @Test fun `accept is idempotent`() = runBlocking {
        val repo = InMemoryAlarmRepository()
        repo.register(alarm("b"))
        assertEquals(AcceptOutcome.ACCEPTED, repo.accept("b"))
        assertEquals(AcceptOutcome.ALREADY_ACCEPTED, repo.accept("b"))
    }

    @Test fun `accept unknown returns NOT_FOUND`() = runBlocking {
        assertEquals(AcceptOutcome.NOT_FOUND, InMemoryAlarmRepository().accept("nope"))
    }

    @Test fun `accepted leaves active list`() = runBlocking {
        val repo = InMemoryAlarmRepository()
        repo.register(alarm("c"))
        repo.accept("c")
        assertTrue(repo.active().isEmpty())
        assertEquals(1, repo.all().size)
    }

    @Test fun `accept stores provided time`() = runBlocking {
        val repo = InMemoryAlarmRepository()
        repo.register(alarm("t"))
        repo.accept("t", acceptedAt = 12_345L)
        assertEquals(12_345L, repo.all().first().acceptedAt)
    }

    @Test fun `escalation fires exactly once`() = runBlocking {
        val repo = InMemoryAlarmRepository()
        repo.register(alarm("d", System.currentTimeMillis() - 120_000))
        assertEquals(1, repo.unattended(60_000).size)
        assertTrue(repo.unattended(60_000).isEmpty())
    }

    @Test fun `escalation respects injected clock`() = runBlocking {
        val repo = InMemoryAlarmRepository()
        val t0 = 1_000_000L
        repo.register(alarm("x", t0))
        assertTrue(repo.unattended(60_000, now = t0 + 30_000).isEmpty())
        assertEquals(1, repo.unattended(60_000, now = t0 + 61_000).size)
        assertTrue(repo.unattended(60_000, now = t0 + 90_000).isEmpty())
    }

    @Test fun `lists are sorted newest first`() = runBlocking {
        val repo = InMemoryAlarmRepository()
        val t0 = 1_000_000L
        repo.register(alarm("old", t0))
        repo.register(alarm("mid", t0 + 1000))
        repo.register(alarm("new", t0 + 2000))
        assertEquals(listOf("new", "mid", "old"), repo.all().map { it.alarmId })
        assertEquals(listOf("new", "mid", "old"), repo.active().map { it.alarmId })
    }

    @Test fun `eviction removes accepted first`() = runBlocking {
        val repo = InMemoryAlarmRepository()
        val t0 = 1_000_000L
        repo.register(alarm("old-accepted", t0))
        repo.accept("old-accepted")
        repeat(500) { i -> repo.register(alarm("a$i", t0 + 1000 + i)) }

        assertEquals(500, repo.all().size)
        assertTrue(repo.all().none { it.alarmId == "old-accepted" })
    }

    @Test fun `eviction clears escalated tail`() = runBlocking {
        val repo = InMemoryAlarmRepository()
        val t0 = 1_000_000L
        repo.register(alarm("victim", t0))
        assertEquals(1, repo.unattended(60_000, now = t0 + 120_000).size)

        repeat(500) { i -> repo.register(alarm("f$i", t0 + 200_000 + i)) }
        assertTrue(repo.all().none { it.alarmId == "victim" })

        repo.all().forEach { repo.accept(it.alarmId) }
        repo.register(alarm("victim", t0 + 300_000))

        val fired = repo.unattended(60_000, now = t0 + 400_000)
        assertEquals(listOf("victim"), fired.map { it.alarmId })
    }

    // ---------- Fallback: деградация и долив ----------

    @Test fun `fallback keeps working when db is down`() = runBlocking {
        val repo = FallbackAlarmRepository(BrokenDb(), InMemoryAlarmRepository(), replayIntervalMs = 0)
        assertTrue(repo.register(alarm("e")))
        assertEquals(1, repo.active().size)               // не пустой список при ошибке
        assertEquals(AcceptOutcome.ACCEPTED, repo.accept("e"))
        assertTrue(repo.active().isEmpty())
    }

    @Test fun `db is source of truth for duplicates after restart`() = runBlocking {
        val db = InMemoryAlarmRepository()
        db.register(alarm("dup"))
        val repo = FallbackAlarmRepository(db, InMemoryAlarmRepository(), replayIntervalMs = 0)
        assertFalse(repo.register(alarm("dup")))
    }

    @Test fun `replays after every outage, not just the first`() = runBlocking {
        val db = ToggleDb()
        val repo = FallbackAlarmRepository(db, InMemoryAlarmRepository(), replayIntervalMs = 0)

        repo.register(alarm("a"))
        db.up = false
        repo.register(alarm("b"))
        db.up = true
        repo.unattended(60_000)
        assertEquals(2, db.store.all().size)

        db.up = false
        repo.register(alarm("c"))
        db.up = true
        repo.active()
        assertEquals(3, db.store.all().size)
    }

    @Test fun `replay preserves operator accept time`() = runBlocking {
        val db = ToggleDb()
        val memory = InMemoryAlarmRepository()
        val repo = FallbackAlarmRepository(db, memory, replayIntervalMs = 0)

        repo.register(alarm("a"))
        db.up = false
        repo.accept("a")
        db.up = true
        repo.all()

        val clickAt = memory.all().first { it.alarmId == "a" }.acceptedAt
        val inDb = db.store.all().first { it.alarmId == "a" }
        assertEquals(AlarmState.ACCEPTED, inDb.state)
        assertEquals(clickAt, inDb.acceptedAt)
    }

    @Test fun `read from db includes replayed rows`() = runBlocking {
        val db = ToggleDb()
        val repo = FallbackAlarmRepository(db, InMemoryAlarmRepository(), replayIntervalMs = 0)

        db.up = false
        repo.register(alarm("only-memory"))
        db.up = true

        val visible = repo.all()
        assertEquals(listOf("only-memory"), visible.map { it.alarmId })
        assertEquals(1, db.store.all().size)
    }
}