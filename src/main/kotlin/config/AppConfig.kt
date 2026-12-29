package io.github.belkaalyenka.config

import org.slf4j.LoggerFactory

/**
 * Единая точка чтения настроек.
 * Локально работают значения по умолчанию, на VPS приходят из env.
 * Читается один раз при старте → смена env требует перезапуска.
 */
object AppConfig {

    private val logger = LoggerFactory.getLogger(AppConfig::class.java)

    private fun env(name: String): String? =
        System.getenv(name)?.trim()?.takeIf { it.isNotEmpty() }

    private fun intEnv(name: String, default: Int, min: Int, max: Int): Int {
        val raw = env(name) ?: return default
        val parsed = raw.toIntOrNull()
        if (parsed == null) {
            logger.warn("⚠️ $name='$raw' не число → использую $default")
            return default
        }
        val clamped = parsed.coerceIn(min, max)
        if (clamped != parsed) {
            logger.warn("⚠️ $name=$parsed вне диапазона $min..$max → использую $clamped")
        }
        return clamped
    }

    // Сервер
    val port: Int = intEnv("PORT", 8080, 1, 65535)
    val host: String = env("HOST") ?: "0.0.0.0"

    // MQTT
    val brokerUrl: String = env("MQTT_BROKER_URL") ?: "tcp://broker.hivemq.com:1883"
    val topicPrefix: String = env("MQTT_TOPIC_PREFIX") ?: "iot_bot_demo_7842"
    val mqttUser: String? = env("MQTT_USER")
    val mqttPassword: String? = env("MQTT_PASSWORD")
    val mqttClientId: String = env("MQTT_CLIENT_ID") ?: "iot-backend-1"
    val mqttCleanSession: Boolean = env("MQTT_CLEAN_SESSION")?.toBooleanStrictOrNull() ?: false

    // База данных (выключена по умолчанию — приложение работает и без неё)
    val dbEnabled: Boolean = env("DB_ENABLED")?.toBooleanStrictOrNull() ?: false
    val dbUrl: String = env("DB_URL") ?: "jdbc:postgresql://localhost:5432/iot"
    val dbUser: String = env("DB_USER") ?: "iot"
    val dbPassword: String = env("DB_PASSWORD") ?: "iot"
    val dbPoolSize: Int = intEnv("DB_POOL_SIZE", 5, 1, 50)

    // Журнал событий и очистка истории
    val eventBufferSize: Int = intEnv("EVENT_BUFFER_SIZE", 512, 64, 100_000)
    val eventMemoryCapacity: Int = intEnv("EVENT_MEMORY_CAPACITY", 2000, 100, 1_000_000)
    val eventRetentionDays: Int = intEnv("EVENT_RETENTION_DAYS", 30, 1, 3650)
    val alarmRetentionDays: Int = intEnv("ALARM_RETENTION_DAYS", 30, 1, 3650)

    // Alarms & Timeouts
    val alarmEscalationTimeoutMs: Long = env("ALARM_ESCALATION_TIMEOUT_MS")?.toLongOrNull() ?: 60_000L

    // Защита пульта (null = выключена, удобно локально)
    val appToken: String? = env("APP_TOKEN")

    // Хранилище аудио (на VPS: /data/audio — примонтированный диск)
    val audioDir: String = env("AUDIO_DIR") ?: "audio"

    // Видео
    val videoSignalTimeoutMs: Long = env("VIDEO_SIGNAL_TIMEOUT_MS")?.toLongOrNull() ?: 3000L

    // Клипы с камеры
    val clipDir: String = env("CLIP_DIR") ?: "clips"
    val clipMaxBytes: Long = env("CLIP_MAX_BYTES")?.toLongOrNull() ?: 32L * 1024 * 1024
    val clipBudgetBytes: Long = env("CLIP_BUDGET_BYTES")?.toLongOrNull() ?: 512L * 1024 * 1024

    // Liveness (таймаут перехода браслета в офлайн)
    val deviceOfflineTimeoutMs: Long = env("DEVICE_OFFLINE_TIMEOUT_MS")?.toLongOrNull() ?: 45_000L

    // Бот (управление движением)
    val botCmdTtlMs: Long = env("BOT_CMD_TTL_MS")?.toLongOrNull() ?: 400L
    val botWatchdogGraceMs: Long = env("BOT_WATCHDOG_GRACE_MS")?.toLongOrNull() ?: 200L
    val botMaxSpeed: Int = intEnv("BOT_MAX_SPEED", 100, 1, 100)

    fun describe(): String =
        "port=$port host=$host broker=$brokerUrl prefix=$topicPrefix " +
                "clientId=$mqttClientId cleanSession=$mqttCleanSession " +
                "mqttAuth=${mqttUser != null && mqttPassword != null} " +
                "db=${if (dbEnabled) dbUrl else "off"} poolSize=$dbPoolSize " +
                "eventBuf=$eventBufferSize eventMem=$eventMemoryCapacity " +
                "retention=${eventRetentionDays}d/${alarmRetentionDays}d " +
                "tokenGuard=${appToken != null} audioDir=$audioDir " +
                "offlineTimeout=${deviceOfflineTimeoutMs}ms " +
                "botCmdTtl=${botCmdTtlMs}ms botMaxSpeed=$botMaxSpeed " +
                "clipDir=$clipDir clipMax=${clipMaxBytes / (1024 * 1024)}MB " +
                "clipBudget=${clipBudgetBytes / (1024 * 1024)}MB"
}
