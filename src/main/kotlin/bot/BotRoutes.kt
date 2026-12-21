package io.github.belkaalyenka.bot

import io.github.belkaalyenka.ErrorResponse
import io.github.belkaalyenka.config.AppConfig
import io.github.belkaalyenka.mqtt.MqttService
import io.github.belkaalyenka.security.isAuthorized
import io.github.belkaalyenka.ws.WebSocketHub
import io.github.belkaalyenka.ws.event.ServerMessageEvent
import io.ktor.http.*
import io.ktor.server.plugins.ContentTransformationException
import io.ktor.server.request.*
import io.ktor.server.response.*
import io.ktor.server.routing.*
import kotlinx.coroutines.CancellationException
import org.eclipse.paho.client.mqttv3.MqttException
import org.slf4j.LoggerFactory


private val logger = LoggerFactory.getLogger("BotRoutes")

fun Route.botRoutes() {

    post("/api/bot/drive") {
        if (!call.isAuthorized()) {
            call.respond(HttpStatusCode.Unauthorized, ErrorResponse("Invalid or missing token"))
            return@post
        }

        val req = try {
            call.receive<DriveRequest>()
        } catch (e: CancellationException) {
            throw e
        } catch (e: ContentTransformationException) {
            call.respond(HttpStatusCode.BadRequest, ErrorResponse("Некорректное тело запроса"))
            return@post
        }

        val max = AppConfig.botMaxSpeed
        if (req.left !in -max..max || req.right !in -max..max) {
            call.respond(HttpStatusCode.BadRequest, ErrorResponse("Скорость должна быть от -$max до $max"))
            return@post
        }
        val ttl = req.ttlMs ?: AppConfig.botCmdTtlMs
        if (ttl !in 100..2000) {
            call.respond(HttpStatusCode.BadRequest, ErrorResponse("TTL должен быть от 100 до 2000 мс"))
            return@post
        }

        val cmd = BotController.next(req.left, req.right, ttl)
        try {
            MqttService.publishBotCommand(cmd, stop = req.left == 0 && req.right == 0)
            call.respond(HttpStatusCode.OK, cmd)
        } catch (e: IllegalStateException) {
            call.respond(HttpStatusCode.ServiceUnavailable, ErrorResponse(e.message ?: "MQTT недоступен"))
        } catch (e: MqttException) {
            call.respond(HttpStatusCode.ServiceUnavailable, ErrorResponse("Брокер недоступен: ${e.message}"))
        }
    }

    post("/api/bot/estop") {
        if (!call.isAuthorized()) {
            call.respond(HttpStatusCode.Unauthorized, ErrorResponse("Invalid or missing token"))
            return@post
        }
        val cmd = BotController.next(0, 0, AppConfig.botCmdTtlMs)
        try {
            MqttService.publishBotCommand(cmd, stop = true)
            logger.warn("🛑 E-STOP от оператора, cmd#${cmd.cmdId}")
            WebSocketHub.broadcast(ServerMessageEvent(level = "WARN", message = "E-STOP: бот остановлен оператором"))
            call.respond(HttpStatusCode.OK, cmd)
        } catch (e: IllegalStateException) {
            call.respond(HttpStatusCode.ServiceUnavailable, ErrorResponse(e.message ?: "MQTT недоступен"))
        } catch (e: MqttException) {
            call.respond(HttpStatusCode.ServiceUnavailable, ErrorResponse("Брокер недоступен: ${e.message}"))
        }
    }

    get("/api/bot/status") {
        if (!call.isAuthorized()) {
            call.respond(HttpStatusCode.Unauthorized, ErrorResponse("Invalid or missing token"))
            return@get
        }
        val status = BotController.status()
        if (status == null) {
            call.respond(HttpStatusCode.NotFound, ErrorResponse("Команд ещё не было"))
            return@get
        }
        call.respond(status)
    }
}