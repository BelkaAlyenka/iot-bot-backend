package io.github.belkaalyenka.event

import io.github.belkaalyenka.ErrorResponse
import io.github.belkaalyenka.alarm.AlarmRepository
import io.github.belkaalyenka.db.Database
import io.github.belkaalyenka.security.isAuthorized
import io.github.belkaalyenka.ws.WebSocketHub
import io.github.belkaalyenka.ws.event.ServerMessageEvent
import io.ktor.http.*
import io.ktor.server.application.*
import io.ktor.server.request.*
import io.ktor.server.response.*
import io.ktor.server.routing.*
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.slf4j.LoggerFactory

private val logger = LoggerFactory.getLogger("EventRoutes")

fun Route.eventRoutes(events: EventRepository, alarms: AlarmRepository) {

    get("/api/events") {
        if (!call.isAuthorized()) {
            call.respond(HttpStatusCode.Unauthorized, ErrorResponse("Invalid or missing token")); return@get
        }
        call.respond(events.query(call.parseQuery(defaultLimit = 50, maxLimit = 200)))
    }

    get("/api/events/meta") {
        if (!call.isAuthorized()) {
            call.respond(HttpStatusCode.Unauthorized, ErrorResponse("Invalid or missing token")); return@get
        }
        call.respond(EventMeta(events.kinds(), events.devices(), Database.state.name))
    }

    get("/api/events/export") {
        if (!call.isAuthorized()) {
            call.respond(HttpStatusCode.Unauthorized, ErrorResponse("Invalid or missing token")); return@get
        }
        val q = call.parseQuery(defaultLimit = 5000, maxLimit = EVENT_MAX_LIMIT)
        val page = events.query(q.copy(offset = 0))
        val stamp = System.currentTimeMillis()

        if ((call.request.queryParameters["format"] ?: "json").lowercase() == "csv") {
            val csv = buildString {
                append('\uFEFF')                // BOM: Excel опознает UTF-8
                appendLine("id,createdAt,kind,device,payload")
                page.items.forEach { e ->
                    appendLine(
                        listOf(
                            e.id.toString(),
                            e.createdAt.toString(),
                            e.kind,
                            e.device ?: "",
                            Json.encodeToString(JsonObject.serializer(), e.payload)
                        ).joinToString(",") { csvCell(it) }
                    )
                }
            }
            call.response.header(HttpHeaders.ContentDisposition, "attachment; filename=\"events-$stamp.csv\"")
            call.respondText(csv, ContentType.Text.CSV)
        } else {
            call.response.header(HttpHeaders.ContentDisposition, "attachment; filename=\"events-$stamp.json\"")
            call.respond(page.items)
        }
    }

    post("/api/events/purge") {
        if (!call.isAuthorized()) {
            call.respond(HttpStatusCode.Unauthorized, ErrorResponse("Invalid or missing token")); return@post
        }

        val raw = call.receiveText()
        if (raw.isBlank()) {
            call.respond(HttpStatusCode.BadRequest, ErrorResponse("Укажи days в теле: {\"days\":30}"))
            return@post
        }
        val days = try {
            Json.decodeFromString(PurgeRequest.serializer(), raw).days
        } catch (e: Exception) {
            call.respond(HttpStatusCode.BadRequest, ErrorResponse("Некорректный JSON: ${e.message}"))
            return@post
        }
        if (days !in 1..365) {
            call.respond(HttpStatusCode.BadRequest, ErrorResponse("days должен быть от 1 до 365")); return@post
        }

        val eventsDeleted = events.purgeEvents(days)
        val alarmsDeleted = alarms.purgeAccepted(days)

        logger.warn("🧹 Очистка оператором: событий $eventsDeleted, тревог $alarmsDeleted, старше $days дн")
        WebSocketHub.broadcast(
            ServerMessageEvent(
                level = "WARN",
                message = "Очистка журнала: событий $eventsDeleted, тревог $alarmsDeleted, старше $days дн"
            )
        )

        call.respond(PurgeResult(eventsDeleted, alarmsDeleted, days))
    }
}

/** Кавычки удваиваем, а опасный для Excel первый символ нейтрализуем апострофом. */
private fun csvCell(value: String): String {
    val safe = if (value.isNotEmpty() && value.first() in charArrayOf('=', '+', '-', '@')) "'$value" else value
    return "\"" + safe.replace("\"", "\"\"") + "\""
}

private fun ApplicationCall.parseQuery(defaultLimit: Int, maxLimit: Int): EventQuery {
    val p = request.queryParameters
    return EventQuery(
        kind = p["kind"]?.takeIf { it.isNotBlank() },
        device = p["device"]?.takeIf { it.isNotBlank() },
        search = p["q"]?.takeIf { it.isNotBlank() },
        from = p["from"]?.toLongOrNull(),
        to = p["to"]?.toLongOrNull(),
        newestFirst = (p["order"] ?: "desc") != "asc",
        limit = (p["limit"]?.toIntOrNull() ?: defaultLimit).coerceIn(1, maxLimit),
        offset = (p["offset"]?.toIntOrNull() ?: 0).coerceAtLeast(0)
    )
}