package io.github.belkaalyenka.tools

import io.github.belkaalyenka.config.AppConfig
import org.eclipse.paho.client.mqttv3.MqttClient
import org.eclipse.paho.client.mqttv3.MqttConnectOptions
import org.eclipse.paho.client.mqttv3.MqttMessage
import org.eclipse.paho.client.mqttv3.persist.MemoryPersistence
import java.util.UUID

fun main() {
    val prefix = AppConfig.topicPrefix
    val client = MqttClient(AppConfig.brokerUrl, MqttClient.generateClientId(), MemoryPersistence())
    client.connect(MqttConnectOptions().apply {
        isCleanSession = true
        AppConfig.mqttUser?.let { userName = it }
        AppConfig.mqttPassword?.let { password = it.toCharArray() }
        if (AppConfig.brokerUrl.startsWith("ssl://")) socketFactory = javax.net.ssl.SSLSocketFactory.getDefault()
    })

    var battery = 87
    var lastId: String? = null

    fun send(id: String) {
        val payload = """{"device":"bracelet-sim","alarmId":"$id","battery":$battery}"""
        client.publish("$prefix/alarm", MqttMessage(payload.toByteArray()).apply { qos = 1 })
        println("📤 Отправлено: $payload")
    }

    println("⌚ Симулятор браслета. Enter — новая тревога, r — повторить последнюю, q — выход")
    while (true) {
        val line = readLine()?.trim() ?: break
        when {
            line == "q" -> break
            line == "r" && lastId != null -> send(lastId!!)
            line == "r" -> println("Сначала отправь хотя бы одну тревогу")
            else -> {
                lastId = UUID.randomUUID().toString().take(8)
                send(lastId!!)
                battery = (battery - 1).coerceAtLeast(0)
            }
        }
    }
    client.disconnect()
    println("👋 Симулятор остановлен")
}