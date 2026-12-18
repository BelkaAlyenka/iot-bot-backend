package io.github.belkaalyenka.tools

import io.github.belkaalyenka.config.AppConfig
import kotlinx.serialization.json.*
import org.eclipse.paho.client.mqttv3.MqttClient
import org.eclipse.paho.client.mqttv3.MqttConnectOptions
import org.eclipse.paho.client.mqttv3.MqttMessage
import org.eclipse.paho.client.mqttv3.persist.MemoryPersistence

@Volatile private var left = 0
@Volatile private var right = 0
@Volatile private var ttlMs = 400L
@Volatile private var lastCmdAt = 0L
@Volatile private var lastCmdId = 0L

fun main() {
    val prefix = AppConfig.topicPrefix
    val device = "bot-sim"
    val startedAt = System.currentTimeMillis()
    var battery = 87

    val client = MqttClient(AppConfig.brokerUrl, MqttClient.generateClientId(), MemoryPersistence())
    client.connect(MqttConnectOptions().apply {
        isCleanSession = true
        AppConfig.mqttUser?.let { userName = it }
        AppConfig.mqttPassword?.let { password = it.toCharArray() }
        if (AppConfig.brokerUrl.startsWith("ssl://")) socketFactory = javax.net.ssl.SSLSocketFactory.getDefault()
        setWill("$prefix/status", """{"device":"$device","online":false}""".toByteArray(), 1, true)
    })
    client.publish("$prefix/status",
        MqttMessage("""{"device":"$device","online":true,"battery":$battery}""".toByteArray())
            .apply { qos = 1; isRetained = true })

    client.subscribe("$prefix/bot/cmd", 0) { _, msg ->
        val json = Json.parseToJsonElement(String(msg.payload)).jsonObject
        val id = json["cmdId"]?.jsonPrimitive?.longOrNull ?: return@subscribe
        if (id <= lastCmdId) { println("⏭️ Устаревшая cmd#$id — игнор"); return@subscribe }
        lastCmdId = id
        left = json["left"]?.jsonPrimitive?.intOrNull ?: 0
        right = json["right"]?.jsonPrimitive?.intOrNull ?: 0
        ttlMs = json["ttlMs"]?.jsonPrimitive?.longOrNull ?: 400L
        lastCmdAt = System.currentTimeMillis()
    }

    println("🤖 Симулятор бота запущен. Ctrl+C для остановки.")
    var wasMoving = false
    var lastTelemetry = 0L
    while (true) {
        val now = System.currentTimeMillis()
        val moving = (left != 0 || right != 0) && now - lastCmdAt < ttlMs
        if (wasMoving && !moving) println("🛑 Стоп по TTL — dead-man switch")
        wasMoving = moving

        if (now - lastTelemetry > 1000) {
            if (moving) battery = (battery - 1).coerceAtLeast(0)
            val payload = """{"device":"$device","battery":$battery,"moving":$moving,"left":$left,"right":$right,"uptimeMs":${now - startedAt}}"""
            client.publish("$prefix/bot/telemetry", MqttMessage(payload.toByteArray()).apply { qos = 0 })
            lastTelemetry = now
        }
        Thread.sleep(50)
    }
}