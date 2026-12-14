package io.github.belkaalyenka.video

import io.github.belkaalyenka.ErrorResponse
import io.github.belkaalyenka.security.isAuthorized
import io.ktor.http.*
import io.ktor.server.request.*
import io.ktor.server.response.*
import io.ktor.server.routing.*
import io.ktor.server.websocket.*
import io.ktor.websocket.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import org.slf4j.LoggerFactory

private val logger = LoggerFactory.getLogger("VideoRoutes")

private const val MAX_FRAME_BYTES = 128 * 1024      // 128 КБ на кадр
private const val MIN_INTERVAL_MS = 30L             // потолок ~33 fps

@Serializable
data class VideoStatusResponse(
    val viewers: Int,
    val framesReceived: Long,
    val lastFrameAgeMs: Long?,
    val signal: Boolean
)

fun Route.videoRoutes() {

    // Приём кадра от камеры (или симулятора)
    post("/api/video/frame") {
        if (!call.isAuthorized()) {
            call.respond(HttpStatusCode.Unauthorized, ErrorResponse("Invalid or missing token"))
            return@post
        }

        val bytes = call.receive<ByteArray>()

        if (bytes.size > MAX_FRAME_BYTES) {
            call.respond(HttpStatusCode.PayloadTooLarge, ErrorResponse("Frame too large: ${bytes.size}"))
            return@post
        }
        if (!isJpeg(bytes)) {
            call.respond(HttpStatusCode.BadRequest, ErrorResponse("Not a JPEG"))
            return@post
        }
        if (System.currentTimeMillis() - VideoHub.lastFrameAt < MIN_INTERVAL_MS) {
            call.respond(HttpStatusCode.TooManyRequests, ErrorResponse("Too fast"))
            return@post
        }

        VideoHub.publish(bytes)
        call.respond(HttpStatusCode.NoContent)   // 204: быстро, без тела — камера не ждёт
    }

    get("/api/video/status") {
        call.respond(
            VideoStatusResponse(
                viewers = VideoHub.viewers,
                framesReceived = VideoHub.framesReceived,
                lastFrameAgeMs = if (VideoHub.lastFrameAt == 0L) null
                else System.currentTimeMillis() - VideoHub.lastFrameAt,
                signal = VideoHub.hasSignal()
            )
        )
    }

    webSocket("/ws/video") {
        if (!call.isAuthorized()) {
            close(CloseReason(CloseReason.Codes.VIOLATED_POLICY, "Invalid or missing token"))
            return@webSocket
        }

        val channel = VideoHub.subscribe()          // ← хаб сам создаёт CONFLATED
        try {
            VideoHub.latestFrame?.let { send(Frame.Binary(true, it)) }

            val writer = launch {
                for (frame in channel) send(Frame.Binary(true, frame))
            }

            for (frame in incoming) { }
            writer.cancel()
        } catch (e: Exception) {
            logger.debug("📹 WS закрыт: ${e.message}")
        } finally {
            VideoHub.unsubscribe(channel)
        }
    }
}

private fun isJpeg(b: ByteArray): Boolean =
    b.size > 4 && b[0] == 0xFF.toByte() && b[1] == 0xD8.toByte()