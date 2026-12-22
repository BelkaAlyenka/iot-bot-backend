package io.github.belkaalyenka.tools

import io.github.belkaalyenka.config.AppConfig
import java.awt.Color
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.nio.file.Path
import javax.imageio.ImageIO
import kotlin.math.sin

fun main(args: Array<String>) {
    val endpoint = args.getOrElse(0) { "http://localhost:8080/api/video/clip" }
    val token = AppConfig.appToken ?: ""
    val http = HttpClient.newHttpClient()
    var n = 0

    println("🎞 ClipSimulator. Enter — загрузить клип, q — выход.")
    println("   Можно передать путь к реальному файлу вторым аргументом.")
    while (true) {
        val line = readLine()?.trim() ?: break
        if (line == "q") break
        n++

        val real = args.getOrNull(1)?.let { Path.of(it) }?.takeIf { Files.exists(it) }
        val bytes: ByteArray
        val name: String
        val duration: Double
        if (real != null) {
            bytes = Files.readAllBytes(real); name = real.fileName.toString(); duration = 0.0
        } else {
            val out = ByteArrayOutputStream()
            repeat(24) { i -> out.write(frame(320, 240, i)) }
            bytes = out.toByteArray(); name = "clip_%03d.mjpeg".format(n); duration = 4.0
        }

        val uri = URI.create("$endpoint?device=sim-cam&name=$name&durationSec=$duration")
        val req = HttpRequest.newBuilder(uri)
            .header("X-App-Token", token)
            .header("X-Device-Id", "sim-cam")
            .header("Content-Type", "application/octet-stream")
            .POST(HttpRequest.BodyPublishers.ofByteArray(bytes))
            .build()
        val resp = http.send(req, HttpResponse.BodyHandlers.ofString())
        println("📤 $name (${bytes.size / 1024} КБ) → ${resp.statusCode()}")
    }
    println("👋 Остановлен")
}

private fun frame(w: Int, h: Int, i: Int): ByteArray {
    val img = BufferedImage(w, h, BufferedImage.TYPE_INT_RGB)
    val g = img.createGraphics()
    g.color = Color(20, 24, 38); g.fillRect(0, 0, w, h)
    val x = (w / 2 + sin(i / 6.0) * (w / 3)).toInt()
    g.color = Color(232, 121, 249); g.fillOval(x - 18, h / 2 - 18, 36, 36)
    g.color = Color.WHITE; g.drawString("CLIP frame $i", 12, 22)
    g.dispose()
    val out = ByteArrayOutputStream()
    ImageIO.write(img, "jpg", out)
    return out.toByteArray()
}