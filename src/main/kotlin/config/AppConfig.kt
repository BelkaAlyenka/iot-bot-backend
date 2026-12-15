package io.github.belkaalyenka.config

/**
 * Единая точка чтения настроек.
 * Локально работают значения по умолчанию, на VPS приходят из env.
 * Читается один раз при старте → смена env требует перезапуска.
 */
object AppConfig {

    private fun env(name: String): String? =
        System.getenv(name)?.trim()?.takeIf { it.isNotEmpty() }

    // Сервер
    val port: Int = env("PORT")?.toIntOrNull() ?: 8080
    val host: String = env("HOST") ?: "0.0.0.0"

    // MQTT
    val brokerUrl: String = env("MQTT_BROKER_URL") ?: "tcp://broker.hivemq.com:1883"
    val topicPrefix: String = env("MQTT_TOPIC_PREFIX") ?: "iot_bot_demo_7842"
    val mqttUser: String? = env("MQTT_USER")
    val mqttPassword: String? = env("MQTT_PASSWORD")

    // Защита пульта (null = выключена, удобно локально)
    val appToken: String? = env("APP_TOKEN")

    // Хранилище аудио (на VPS: /data/audio — примонтированный диск)
    val audioDir: String = env("AUDIO_DIR") ?: "audio"

    // Видео
    val videoSignalTimeoutMs: Long = env("VIDEO_SIGNAL_TIMEOUT_MS")?.toLongOrNull() ?: 3000L

    fun describe(): String =
        "port=$port host=$host broker=$brokerUrl prefix=$topicPrefix " +
                "mqttAuth=${mqttUser != null && mqttPassword != null} " +
                "tokenGuard=${appToken != null} audioDir=$audioDir"
}
