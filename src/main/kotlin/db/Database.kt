package io.github.belkaalyenka.db

import com.zaxxer.hikari.HikariConfig
import com.zaxxer.hikari.HikariDataSource
import io.github.belkaalyenka.config.AppConfig
import kotlinx.coroutines.*
import org.flywaydb.core.Flyway
import org.slf4j.LoggerFactory
import java.sql.Connection
import java.util.concurrent.atomic.AtomicBoolean

object Database {

    enum class State { DISABLED, CONNECTING, CONNECTED, CLOSED }

    private val logger = LoggerFactory.getLogger(Database::class.java)

    @Volatile private var ds: HikariDataSource? = null
    @Volatile private var closed = false

    /** Жизненный цикл подключения (не liveness — для него есть isConnected()). */
    @Volatile var state: State = State.DISABLED
        private set

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val connecting = AtomicBoolean(false)

    /** Не блокирует запуск приложения: подключаемся в фоне. */
    fun init() {
        if (!AppConfig.dbEnabled) {
            state = State.DISABLED
            logger.info("🗄️ БД выключена (DB_ENABLED=false) — состояние в памяти")
            return
        }
        state = State.CONNECTING
        scope.launch {
            if (tryConnect()) return@launch
            var delayMs = 5_000L
            while (ds == null && !closed) {
                delay(delayMs)
                if (tryConnect()) return@launch
                delayMs = (delayMs * 2).coerceAtMost(60_000L)
            }
        }
    }

    /** Одна попытка: пул + миграции. При неудаче пул закрываем — иначе течёт. */
    private fun tryConnect(): Boolean {
        if (closed) return false
        if (!connecting.compareAndSet(false, true)) return false
        var source: HikariDataSource? = null
        return try {
            source = HikariDataSource(HikariConfig().apply {
                jdbcUrl = AppConfig.dbUrl
                username = AppConfig.dbUser
                password = AppConfig.dbPassword
                maximumPoolSize = AppConfig.dbPoolSize
                minimumIdle = 1
                connectionTimeout = 5_000
                initializationFailTimeout = -1
                poolName = "iot-pool"
            })
            val result = Flyway.configure()
                .dataSource(source)
                .locations("classpath:db/migration")
                .load()
                .migrate()

            if (closed) {                       // приложение уже останавливается
                runCatching { source.close() }
                return false
            }

            ds = source
            state = State.CONNECTED
            logger.info("🗄️ БД подключена: ${AppConfig.dbUrl}, миграций применено: ${result.migrationsExecuted}")
            true
        } catch (e: CancellationException) {
            runCatching { source?.close() }
            throw e
        } catch (e: Exception) {
            runCatching { source?.close() }
            logger.warn("⚠️ БД пока недоступна (${e.message}) — работаем в памяти, повторим позже")
            false
        } finally {
            connecting.set(false)
        }
    }

    fun isConnected(): Boolean {
        val source = ds ?: return false
        return try {
            source.connection.use { it.isValid(2) }
        } catch (e: Exception) {
            false
        }
    }

    /** JDBC блокирующий → все запросы на IO-диспетчере. null = БД нет или запрос упал. */
    suspend fun <T> io(block: (Connection) -> T): T? {
        val source = ds ?: return null
        return withContext(Dispatchers.IO) {
            try {
                source.connection.use(block)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                logger.error("❌ Ошибка запроса к БД: ${e.message}")
                null
            }
        }
    }

    /** Как io(), но не глотает ошибки: репозиторий сам решает, что делать. */
    suspend fun <T> require(block: (Connection) -> T): T {
        val source = ds ?: throw IllegalStateException("БД недоступна")
        return withContext(Dispatchers.IO) { source.connection.use(block) }
    }

    fun close() {
        closed = true
        scope.cancel()
        ds?.close()
        ds = null
        state = State.CLOSED
    }
}