package io.github.belkaalyenka.tools

import io.github.belkaalyenka.config.AppConfig
import kotlinx.serialization.json.*
import org.eclipse.paho.client.mqttv3.MqttClient
import org.eclipse.paho.client.mqttv3.MqttConnectOptions
import org.eclipse.paho.client.mqttv3.persist.MemoryPersistence

@Volatile private var left = 0
@Volatile private var right = 0
@Volatile private var ttlMs = 400L
@Volatile private var lastCmdAt = 0L
@Volatile private var lastCmdId = 0L

fun main() {
    val prefix = AppConfig.topicPrefix
    val client = MqttClient(AppConfig.brokerUrl, MqttClient.generateClientId(), MemoryPersistence())
    client.connect(MqttConnectOptions().apply {
        isCleanSession = true
        AppConfig.mqttUser?.let { userName = it }
        AppConfig.mqttPassword?.let { password = it.toCharArray() }
        if (AppConfig.brokerUrl.startsWith("ssl://")) socketFactory = javax.net.ssl.SSLSocketFactory.getDefault()
    })

    client.subscribe("$prefix/bot/cmd", 0) { _, msg ->
        val json = Json.parseToJsonElement(String(msg.payload)).jsonObject
        val id = json["cmdId"]?.jsonPrimitive?.longOrNull ?: return@subscribe
        if (id <= lastCmdId) {
            println("⏭️ Устаревшая/дубль cmd#$id (последняя $lastCmdId) — игнор")
            return@subscribe
        }
        lastCmdId = id
        left = json["left"]?.jsonPrimitive?.intOrNull ?: 0
        right = json["right"]?.jsonPrimitive?.intOrNull ?: 0
        ttlMs = json["ttlMs"]?.jsonPrimitive?.longOrNull ?: 400L
        lastCmdAt = System.currentTimeMillis()
        println("🤖 cmd#$id  L=$left R=$right  ttl=$ttlMs")
    }

    println("🤖 Симулятор бота запущен. Ctrl+C для остановки.")
    var wasMoving = false
    while (true) {
        val moving = (left != 0 || right != 0) && System.currentTimeMillis() - lastCmdAt < ttlMs
        if (wasMoving && !moving) println("🛑 Стоп по TTL — dead-man switch сработал")
        wasMoving = moving
        Thread.sleep(50)
    }
}