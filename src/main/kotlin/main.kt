package io.github.belkaalyenka

import io.github.belkaalyenka.config.AppConfig
import io.github.belkaalyenka.db.Database
import io.github.belkaalyenka.mqtt.MqttService
import io.github.belkaalyenka.alarm.*
import io.github.belkaalyenka.event.EventLog
import io.github.belkaalyenka.event.EventRepository
import io.github.belkaalyenka.event.InMemoryEventRepository
import io.github.belkaalyenka.event.PostgresEventRepository
import io.github.belkaalyenka.routes.routes
import io.ktor.serialization.kotlinx.json.*
import io.ktor.server.application.*
import io.ktor.server.engine.*
import io.ktor.server.netty.*
import io.ktor.server.plugins.contentnegotiation.*
import io.ktor.server.routing.*
import io.ktor.server.websocket.*
import org.slf4j.LoggerFactory
import kotlin.time.Duration.Companion.seconds

private val logger = LoggerFactory.getLogger("Application")

fun main() {
    Database.init()

    val alarms: AlarmRepository =
        if (AppConfig.dbEnabled) FallbackAlarmRepository(PostgresAlarmRepository(), InMemoryAlarmRepository())
        else InMemoryAlarmRepository()

    val events: EventRepository =
        if (AppConfig.dbEnabled) PostgresEventRepository()
        else InMemoryEventRepository(AppConfig.eventMemoryCapacity)

    EventLog.start(events, alarms)

    val server = embeddedServer(Netty, port = AppConfig.port, host = AppConfig.host) {
        monitor.subscribe(ApplicationStarted) { MqttService.start(alarms) }
        monitor.subscribe(ApplicationStopping) {
            MqttService.stop()
            EventLog.stop()
            Database.close()
        }
        install(ContentNegotiation) { json() }
        install(WebSockets) {
            pingPeriod = 15.seconds
            timeout = 15.seconds
            maxFrameSize = 64 * 1024L
            masking = false
        }
        routing { routes(alarms, events) }
    }

    logger.info("⚙️ Конфиг: ${AppConfig.describe()}")
    Runtime.getRuntime().addShutdownHook(Thread { server.stop(1000, 5000) })
    server.start(wait = true)
}


