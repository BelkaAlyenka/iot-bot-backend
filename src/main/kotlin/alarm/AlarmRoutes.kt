package io.github.belkaalyenka.alarm

import io.github.belkaalyenka.ErrorResponse
import io.github.belkaalyenka.security.isAuthorized
import io.ktor.http.*
import io.ktor.server.response.*
import io.ktor.server.routing.*

fun Route.alarmRoutes() {
    get("/api/alarms/active") {
        if (!call.isAuthorized()) {
            call.respond(HttpStatusCode.Unauthorized, ErrorResponse("Invalid or missing token"))
            return@get
        }
        call.respond(AlarmRegistry.active())
    }
}