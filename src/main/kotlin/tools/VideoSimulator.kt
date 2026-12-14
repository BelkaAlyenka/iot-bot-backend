package io.github.belkaalyenka.tools

import io.github.belkaalyenka.config.AppConfig
import java.awt.Color
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import javax.imageio.ImageIO
import kotlin.math.sin

fun main(args: Array<String>) {
    val url = args.getOrElse(0) { "http://localhost:8080/api/video/frame" }
    val token = AppConfig.appToken ?: ""
    val fps = 6
    val client = HttpClient.newHttpClient()
    var i = 0

    println("📹 Симулятор камеры → $url (${fps} fps). Ctrl+C для остановки.")
    while (true) {
        val jpeg = renderFrame(320, 240, i)
        val request = HttpRequest.newBuilder(URI.create(url))
            .header("Content-Type", "image/jpeg")
            .header("X-App-Token", token)
            .header("X-Device-Id", "sim-cam")
            .POST(HttpRequest.BodyPublishers.ofByteArray(jpeg))
            .build()
        val response = client.send(request, HttpResponse.BodyHandlers.discarding())
        if (response.statusCode() != 204) println("⚠️ Ответ: ${response.statusCode()}")
        i++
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