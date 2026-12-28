package io.github.belkaalyenka.routes

import io.github.belkaalyenka.ErrorResponse
import io.github.belkaalyenka.alarm.AcceptOutcome
import io.github.belkaalyenka.alarm.AlarmRepository
import io.github.belkaalyenka.alarm.AlarmState
import io.github.belkaalyenka.mqtt.MqttService
import io.github.belkaalyenka.security.isAuthorized
import io.github.belkaalyenka.ws.WebSocketHub
import io.github.belkaalyenka.ws.event.AlarmAckEvent
import io.ktor.http.*
import io.ktor.server.response.*
import io.ktor.server.routing.*
import kotlinx.serialization.Serializable
import org.slf4j.LoggerFactory

private val logger = LoggerFactory.getLogger("AlarmRoutes")

@Serializable
data class AcceptResponse(
    val alarmId: String,
    val state: String,
    val alreadyAccepted: Boolean
)

fun Route.alarmRoutes(alarms: AlarmRepository) {
    get("/api/alarms/active") {
        if (!call.isAuthorized()) {
            call.respond(HttpStatusCode.Unauthorized, ErrorResponse("Invalid or missing token"))
            return@get
        }
        call.respond(alarms.active())
    }

    post("/api/alarms/{id}/accept") {
        if (!call.isAuthorized()) {
            call.respond(HttpStatusCode.Unauthorized, ErrorResponse("Invalid or missing token"))
            return@post
        }

        val id = call.parameters["id"]
        if (id.isNullOrBlank()) {
            call.respond(HttpStatusCode.BadRequest, ErrorResponse("Не указан id тревоги"))
            return@post
        }

        when (alarms.accept(id)) {
            AcceptOutcome.NOT_FOUND ->
                call.respond(HttpStatusCode.NotFound, ErrorResponse("Тревога не найдена"))

            AcceptOutcome.ALREADY_ACCEPTED ->
                call.respond(HttpStatusCode.OK, AcceptResponse(id, AlarmState.ACCEPTED.wire, alreadyAccepted = true))

            AcceptOutcome.ACCEPTED -> {
                WebSocketHub.broadcast(AlarmAckEvent(id, AlarmState.ACCEPTED.wire))
                try {
                    MqttService.publishAlarmAck(id, AlarmState.ACCEPTED.wire)
                } catch (e: Exception) {
                    logger.warn("⚠️ Тревога принята, но браслет не уведомлён: ${e.message}")
                }
                call.respond(HttpStatusCode.OK, AcceptResponse(id, AlarmState.ACCEPTED.wire, alreadyAccepted = false))
            }
        }
    }
}
