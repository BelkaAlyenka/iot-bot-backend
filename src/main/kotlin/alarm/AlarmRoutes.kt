package io.github.belkaalyenka.alarm

import io.github.belkaalyenka.ErrorResponse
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

fun Route.alarmRoutes() {
    get("/api/alarms/active") {
        if (!call.isAuthorized()) {
            call.respond(HttpStatusCode.Unauthorized, ErrorResponse("Invalid or missing token"))
            return@get
        }
        call.respond(AlarmRegistry.active())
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

        when (AlarmRegistry.accept(id)) {
            AcceptOutcome.NOT_FOUND ->
                call.respond(HttpStatusCode.NotFound, ErrorResponse("Тревога не найдена"))

            AcceptOutcome.ALREADY_ACCEPTED ->
                call.respond(HttpStatusCode.OK, AcceptResponse(id, STATE_ACCEPTED, alreadyAccepted = true))

            AcceptOutcome.ACCEPTED -> {
                WebSocketHub.broadcast(AlarmAckEvent(id, STATE_ACCEPTED))
                try {
                    MqttService.publishAlarmAck(id, STATE_ACCEPTED)
                } catch (e: Exception) {
                    logger.warn("⚠️ Тревога принята, но браслет не уведомлён: ${e.message}")
                }
                call.respond(HttpStatusCode.OK, AcceptResponse(id, STATE_ACCEPTED, alreadyAccepted = false))
            }
        }
    }
}
