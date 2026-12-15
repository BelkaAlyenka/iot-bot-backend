package io.github.belkaalyenka.tools

import io.github.belkaalyenka.config.AppConfig
import org.eclipse.paho.client.mqttv3.MqttClient
import java.awt.Color
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import javax.imageio.ImageIO
import kotlin.math.sin
import org.eclipse.paho.client.mqttv3.*
import org.eclipse.paho.client.mqttv3.persist.MemoryPersistence

@Volatile private var streaming = true
@Volatile private var recording = false

fun main(args: Array<String>) {
    val url = args.getOrElse(0) { "http://localhost:8080/api/video/frame" }
    val token = AppConfig.appToken ?: ""
    val prefix = AppConfig.topicPrefix
    val fps = 6
    val http = HttpClient.newHttpClient()

    val mqtt = MqttClient(AppConfig.brokerUrl, MqttClient.generateClientId(), MemoryPersistence())
    mqtt.connect(MqttConnectOptions().apply {
        isCleanSession = true
        AppConfig.mqttUser?.let { userName = it }
        AppConfig.mqttPassword?.let { password = it.toCharArray() }
        if (AppConfig.brokerUrl.startsWith("ssl://")) socketFactory = javax.net.ssl.SSLSocketFactory.getDefault()
    })

    fun pub(topic: String, payload: String) =
        mqtt.publish(topic, MqttMessage(payload.toByteArray()).apply { qos = 1 })

    mqtt.subscribe("$prefix/video/cmd", 1) { _, msg ->
        val cmd = String(msg.payload).substringAfter("\"cmd\":\"").substringBefore("\"")
        println("📥 Команда: $cmd")
        when (cmd) {
            "stream_start" -> streaming = true
            "stream_stop" -> streaming = false
            "record_start" -> {
                recording = true
                pub("$prefix/video/recording", """{"device":"sim-cam","event":"started"}""")
            }
            "record_stop" -> {
                recording = false
                pub("$prefix/video/recording",
                    """{"device":"sim-cam","event":"stopped","fileName":"clip_001.mjpeg","durationSec":5.0,"sizeBytes":240000}""")
            }
        }
    }

    var i = 0
    var lastStatus = 0L
    println("📹 Симулятор камеры запущен. Ctrl+C для остановки.")
    while (true) {
        if (System.currentTimeMillis() - lastStatus > 10_000) {
            pub("$prefix/video/status",
                """{"device":"sim-cam","online":true,"recording":$recording,"freeMb":1024}""")
            lastStatus = System.currentTimeMillis()
        }
        if (streaming) {
            val req = HttpRequest.newBuilder(URI.create(url))
                .header("Content-Type", "image/jpeg")
                .header("X-App-Token", token)
                .header("X-Device-Id", "sim-cam")
                .POST(HttpRequest.BodyPublishers.ofByteArray(renderFrame(320, 240, i)))
                .build()
            http.send(req, HttpResponse.BodyHandlers.discarding())
            i++
        }
        Thread.sleep(1000L / fps)
    }
}

private fun renderFrame(w: Int, h: Int, i: Int): ByteArray {
    val img = BufferedImage(w, h, BufferedImage.TYPE_INT_RGB)
    val g = img.createGraphics()
    g.color = Color(30, 30, 40); g.fillRect(0, 0, w, h)
    val x = (w / 2 + sin(i / 10.0) * (w / 3)).toInt()
    g.color = Color.ORANGE; g.fillOval(x - 15, h / 2 - 15, 30, 30)
    g.color = Color.WHITE; g.drawString("SIM CAM  frame=$i", 10, 20)
    g.dispose()
    val out = ByteArrayOutputStream()
    ImageIO.write(img, "jpg", out)
    return out.toByteArray()
}