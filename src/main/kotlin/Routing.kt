package io.github.belkaalyenka.routes

import io.github.belkaalyenka.ErrorResponse
import io.github.belkaalyenka.HealthResponse
import io.github.belkaalyenka.LedRequest
import io.github.belkaalyenka.LedResponse
import io.github.belkaalyenka.alarm.AlarmRepository
import io.github.belkaalyenka.audio.AudioCollector
import io.github.belkaalyenka.audio.AudioStorage
import io.github.belkaalyenka.bot.botRoutes
import io.github.belkaalyenka.config.AppConfig
import io.github.belkaalyenka.db.Database
import io.github.belkaalyenka.device.deviceRoutes
import io.github.belkaalyenka.mqtt.MqttService
import io.github.belkaalyenka.security.isAuthorized
import io.github.belkaalyenka.video.clipRoutes
import io.github.belkaalyenka.video.videoRoutes
import io.github.belkaalyenka.ws.WebSocketHub
import io.github.belkaalyenka.ws.event.LedStateEvent
import io.ktor.http.*
import io.ktor.server.http.content.*
import io.ktor.server.request.*
import io.ktor.server.response.*
import io.ktor.server.routing.*
import io.ktor.server.websocket.*
import io.ktor.websocket.*
import kotlinx.coroutines.CancellationException
import org.slf4j.LoggerFactory
import io.github.belkaalyenka.event.EventRepository
import io.github.belkaalyenka.event.eventRoutes

private val logger = LoggerFactory.getLogger("Routes")

fun Route.routes(alarms: AlarmRepository, events: EventRepository) {

    staticResources("/", "static")

    get("/health") {
        val mqtt = MqttService.isConnected()
        val db = Database.isConnected()
        val healthy = mqtt && (!AppConfig.dbEnabled || db)

        call.respond(
            HealthResponse(
                status = if (mqtt) "OK" else "DEGRADED",
                mqttConnected = mqtt,
                wsClients = WebSocketHub.clientCount,
                audioSessionActive = AudioCollector.isSessionActive(),
                authRequired = AppConfig.appToken != null
            )
        )
    }

    post("/api/led") {
        if (!call.isAuthorized()) {
            call.respond(HttpStatusCode.Unauthorized, ErrorResponse("Invalid or missing token"))
            return@post
        }

        try {
            val request = call.receive<LedRequest>()
            val normalizedState = request.state.lowercase()

            if (normalizedState !in listOf("on", "off")) {
                call.respond(HttpStatusCode.BadRequest, ErrorResponse("State must be 'on' or 'off'"))
                return@post
            }

            MqttService.publishLedState(normalizedState)

            WebSocketHub.broadcast(LedStateEvent(state = normalizedState))

            call.respond(LedResponse("success", normalizedState))

        } catch (e: ContentTransformationException) {
            call.respond(HttpStatusCode.BadRequest, ErrorResponse("Invalid JSON format: ${e.message}"))
        } catch (e: Exception) {
            logger.error("❌ Ошибка в POST /api/led: ${e.message}", e)
            call.respond(HttpStatusCode.InternalServerError, ErrorResponse("Server error: ${e.message}"))
        }
    }

    get("/api/audio/latest") {
        if (!call.isAuthorized()) {
            call.respond(HttpStatusCode.Unauthorized, ErrorResponse("Invalid or missing token"))
            return@get
        }

        val saved = AudioStorage.latest
        if (saved == null) {
            call.respond(HttpStatusCode.NotFound, ErrorResponse("Пока нет ни одной записи"))
            return@get
        }

        call.response.header(HttpHeaders.CacheControl, "no-store")
        call.response.header(HttpHeaders.ContentDisposition, "inline; filename=\"${saved.fileName}\"")
        call.respondFile(saved.path.toFile())
    }

    webSocket("/ws/status") {
        if (!call.isAuthorized()) {
            close(CloseReason(CloseReason.Codes.VIOLATED_POLICY, "Invalid or missing token"))
            return@webSocket
        }

        WebSocketHub.add(this)

        try {
            for (frame in incoming) {
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logger.warn("⚠️ WS соединение прервано: ${e.message}")
        } finally {
            WebSocketHub.remove(this)
        }
    }

    videoRoutes()
    clipRoutes()
    alarmRoutes(alarms)
    deviceRoutes()
    botRoutes()
    eventRoutes(events, alarms)
}




