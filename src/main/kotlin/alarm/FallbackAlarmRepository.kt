package io.github.belkaalyenka.alarm

import kotlinx.coroutines.CancellationException
import org.slf4j.LoggerFactory
import java.util.concurrent.atomic.AtomicBoolean

/** БД — источник правды; при её недоступности работаем в памяти и потом доливаем. */
class FallbackAlarmRepository(
    private val primary: AlarmRepository,
    private val memory: InMemoryAlarmRepository,
    private val replayIntervalMs: Long = 10_000L
) : AlarmRepository {

    private val logger = LoggerFactory.getLogger(FallbackAlarmRepository::class.java)

    /** В памяти есть данные, которых может не быть в БД. Взводится при любом отказе primary. */
    private val dirty = AtomicBoolean(false)
    private val replaying = AtomicBoolean(false)
    @Volatile private var lastAttemptAt = 0L

    override suspend fun register(alarm: Alarm): Boolean {
        val memoryNew = memory.register(alarm)
        return try {
            val dbNew = primary.register(alarm)
            maybeReplay()
            dbNew
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            dirty.set(true)
            logger.warn("⚠️ БД не приняла тревогу (${e.message}) — работаем в памяти")
            memoryNew
        }
    }

    override suspend fun accept(alarmId: String, acceptedAt: Long): AcceptOutcome =
        try {
            val outcome = primary.accept(alarmId, acceptedAt)
            memory.accept(alarmId, acceptedAt)
            maybeReplay()
            outcome
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            dirty.set(true)
            logger.warn("⚠️ Подтверждение только в памяти: ${e.message}")
            memory.accept(alarmId, acceptedAt)
        }

    override suspend fun purgeAccepted(days: Int): Int =
        try { primary.purgeAccepted(days) }
        catch (e: CancellationException) { throw e }
        catch (e: Exception) { dirty.set(true); memory.purgeAccepted(days) }

    override suspend fun active(): List<Alarm> =
        try {
            maybeReplay()
            primary.active()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            dirty.set(true)
            logger.warn("⚠️ Читаю тревоги из памяти: ${e.message}")
            memory.active()
        }

    /** Вызывается уборщиком регулярно → работает и как периодический триггер долива. */
    override suspend fun unattended(timeoutMs: Long, now: Long): List<Alarm> =
        try {
            maybeReplay()
            primary.unattended(timeoutMs, now)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            dirty.set(true)
            memory.unattended(timeoutMs, now)
        }

    override suspend fun all(): List<Alarm> =
        try {
            maybeReplay()               // единообразно со всеми чтениями
            primary.all()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            dirty.set(true)
            memory.all()
        }

    /** Долив старых к новым, не чаще replayIntervalMs, без параллельных запусков. */
    private suspend fun maybeReplay() {
        if (!dirty.get()) return
        val now = System.currentTimeMillis()
        if (now - lastAttemptAt < replayIntervalMs) return
        if (!replaying.compareAndSet(false, true)) return
        lastAttemptAt = now
        try {
            val pending = memory.all().asReversed()
            var inserted = 0
            for (a in pending) {
                if (primary.register(a)) inserted++
                if (a.state == AlarmState.ACCEPTED) {
                    primary.accept(a.alarmId, a.acceptedAt ?: now)   // сохраняем время клика
                }
            }
            dirty.set(false)
            if (inserted > 0) {
                logger.info("♻️ Долито тревог из памяти в БД: $inserted из ${pending.size}")
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logger.warn("⚠️ Долив не удался, повторим позже: ${e.message}")
        } finally {
            replaying.set(false)
        }
    }
}