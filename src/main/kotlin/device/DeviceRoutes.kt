package io.github.belkaalyenka.device

import io.github.belkaalyenka.ErrorResponse
import io.github.belkaalyenka.security.isAuthorized
import io.ktor.http.*
import io.ktor.server.response.*
import io.ktor.server.routing.*

fun Route.deviceRoutes() {
    get("/api/devices") {
        if (!call.isAuthorized()) {
            call.respond(HttpStatusCode.Unauthorized, ErrorResponse("Invalid or missing token"))
            return@get
        }
        call.respond(DeviceRegistry.all())
    }
}