package io.github.belkaalyenka.security

import io.github.belkaalyenka.config.AppConfig
import io.ktor.server.application.ApplicationCall

/**
 * Проверка общего секрета.
 * AppConfig.appToken == null → защита выключена (удобно локально).
 * Токен можно передать заголовком (fetch) или query-параметром (WS, <audio>).
 */
fun ApplicationCall.isAuthorized(): Boolean {
    val expected = AppConfig.appToken ?: return true
    val provided = request.headers["X-App-Token"] ?: request.queryParameters["token"]
    return provided == expected
}