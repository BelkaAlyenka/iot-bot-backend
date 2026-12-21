package io.github.belkaalyenka.tools

import io.github.belkaalyenka.config.AppConfig
import org.eclipse.paho.client.mqttv3.MqttClient
import org.eclipse.paho.client.mqttv3.MqttConnectOptions
import org.eclipse.paho.client.mqttv3.MqttMessage
import org.eclipse.paho.client.mqttv3.persist.MemoryPersistence
import java.util.UUID

fun main() {
    val prefix = AppConfig.topicPrefix
    val device = "bracelet-sim"
    val statusTopic = "$prefix/status"
    var battery = 87
    var lastId: String? = null

    fun status(online: Boolean) = """{"device":"$device","online":$online,"battery":$battery}"""

    val client = MqttClient(AppConfig.brokerUrl, "bracelet-sim-1", MemoryPersistence())
    client.connect(MqttConnectOptions().apply {
        isCleanSession = false
        AppConfig.mqttUser?.let { userName = it }
        AppConfig.mqttPassword?.let { password = it.toCharArray() }
        if (AppConfig.brokerUrl.startsWith("ssl://")) socketFactory = javax.net.ssl.SSLSocketFactory.getDefault()
        // ⬇️ завещание: брокер сам сообщит об обрыве
        setWill(statusTopic, status(false).toByteArray(), 1, true)
    })

    fun pubStatus(online: Boolean) = client.publish(
        statusTopic,
        MqttMessage(status(online).toByteArray()).apply { qos = 1; isRetained = true }
    )
    pubStatus(true)

    client.subscribe("$prefix/alarm/ack", 1) { _, msg ->
        val text = String(msg.payload)
        val state = text.substringAfter("\"state\":\"").substringBefore("\"")
        println(if (state == "accepted") "🟢 ПРИНЯТО оператором (RGB зелёный)"
        else "🟡 Доставлено на сервер (RGB жёлтый)")
    }

    val heartbeat = Thread {
        while (!Thread.currentThread().isInterrupted) {
            Thread.sleep(10_000)
            try { pubStatus(true) } catch (e: Exception) { break }
        }
    }
    heartbeat.isDaemon = true
    heartbeat.start()

    fun send(id: String) {
        val payload = """{"device":"$device","alarmId":"$id","battery":$battery}"""
        client.publish("$prefix/alarm", MqttMessage(payload.toByteArray()).apply { qos = 1 })
        println("📤 $payload")
    }

    println("⌚ Enter — тревога, r — дубль, k — обрыв (LWT), q — выход")
    while (true) {
        val line = readLine()?.trim() ?: break
        when {
            line == "q" -> { pubStatus(false); client.disconnect(); break }
            line == "k" -> { println("💥 Обрыв без disconnect — сработает LWT"); client.disconnectForcibly(0, 0); break }
            line == "r" && lastId != null -> send(lastId!!)
            line == "r" -> println("Сначала отправь тревогу")
            else -> {
                lastId = UUID.randomUUID().toString().take(8)
                send(lastId!!)
                battery = (battery - 1).coerceAtLeast(0)
            }
        }
    }
    println("👋 Остановлен")
}
