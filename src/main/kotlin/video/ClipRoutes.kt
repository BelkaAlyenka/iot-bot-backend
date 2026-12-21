package io.github.belkaalyenka.video

import io.github.belkaalyenka.ErrorResponse
import io.github.belkaalyenka.config.AppConfig
import io.github.belkaalyenka.security.isAuthorized
import io.github.belkaalyenka.ws.WebSocketHub
import io.github.belkaalyenka.ws.event.ClipSavedEvent
import io.ktor.http.*
import io.ktor.server.request.*
import io.ktor.server.response.*
import io.ktor.server.routing.*
import kotlinx.coroutines.CancellationException
import org.slf4j.LoggerFactory
import java.util.concurrent.Semaphore

private val logger = LoggerFactory.getLogger("ClipRoutes")
private val uploadSlots = Semaphore(2)

fun Route.clipRoutes() {

    post("/api/video/clip") {
        if (!call.isAuthorized()) {
            call.respond(HttpStatusCode.Unauthorized, ErrorResponse("Invalid or missing token"))
            return@post
        }

        val declared = call.request.contentLength()
        if (declared != null && declared > AppConfig.clipMaxBytes) {
            call.respond(
                HttpStatusCode.PayloadTooLarge,
                ErrorResponse("Заявленный размер $declared превышает лимит ${AppConfig.clipMaxBytes}")
            )
            return@post
        }

        val rawName = call.request.queryParameters["name"]
        if (rawName != null &&
            rawName.substringAfterLast('.', "").lowercase() !in ClipStorage.allowedExtensions
        ) {
            call.respond(HttpStatusCode.BadRequest, ErrorResponse("Недопустимое расширение файла"))
            return@post
        }

        val device = call.request.headers["X-Device-Id"]
            ?: call.request.queryParameters["device"] ?: "cam?"
        val duration = call.request.queryParameters["durationSec"]?.toDoubleOrNull()

        if (!uploadSlots.tryAcquire()) {
            call.respond(HttpStatusCode.TooManyRequests, ErrorResponse("Слишком много одновременных загрузок"))
            return@post
        }

        try {
            val clip = try {
                ClipStorage.saveStreaming(
                    device, rawName, duration, call.receiveChannel(), AppConfig.clipMaxBytes
                )
            } catch (e: ClipTooLargeException) {
                call.respond(HttpStatusCode.PayloadTooLarge, ErrorResponse(e.message ?: "Слишком большой клип"))
                return@post
            } catch (e: EmptyClipException) {
                call.respond(HttpStatusCode.BadRequest, ErrorResponse(e.message ?: "Пустой клип"))
                return@post
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                logger.error("❌ Не удалось сохранить клип: ${e.message}")
                call.respond(HttpStatusCode.InternalServerError, ErrorResponse("Не удалось сохранить клип"))
                return@post
            }

            WebSocketHub.broadcast(ClipSavedEvent(clip.device, clip.name, clip.sizeBytes, clip.durationSec))
            call.respond(HttpStatusCode.Created, clip)
        } finally {
            uploadSlots.release()
        }
    }

    get("/api/video/clips") {
        if (!call.isAuthorized()) {
            call.respond(HttpStatusCode.Unauthorized, ErrorResponse("Invalid or missing token"))
            return@get
        }
        call.respond(ClipsResponse(ClipStorage.all(), ClipStorage.usage(), AppConfig.clipBudgetBytes))
    }

    get("/api/video/clips/{name}") {
        if (!call.isAuthorized()) {
            call.respond(HttpStatusCode.Unauthorized, ErrorResponse("Invalid or missing token"))
            return@get
        }
        val name = call.parameters["name"] ?: ""
        val path = ClipStorage.file(name)
        if (path == null) {
            call.respond(HttpStatusCode.NotFound, ErrorResponse("Клип не найден"))
            return@get
        }
        call.response.header("X-Content-Type-Options", "nosniff")
        call.response.header(HttpHeaders.ContentDisposition, "inline; filename=\"$name\"")
        call.respondFile(path.toFile())
    }

    delete("/api/video/clips/{name}") {
        if (!call.isAuthorized()) {
            call.respond(HttpStatusCode.Unauthorized, ErrorResponse("Invalid or missing token"))
            return@delete
        }
        val name = call.parameters["name"] ?: ""
        if (ClipStorage.delete(name))
            call.respond(HttpStatusCode.OK, mapOf("status" to "deleted", "name" to name))
        else
            call.respond(HttpStatusCode.NotFound, ErrorResponse("Клип не найден"))
    }
}