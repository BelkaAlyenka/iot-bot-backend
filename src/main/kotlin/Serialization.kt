package io.github.belkaalyenka

import kotlinx.serialization.Serializable

@Serializable
data class LedRequest(val state: String)

@Serializable
data class LedResponse(val status: String, val led: String)

@Serializable
data class ErrorResponse(val error: String)

@Serializable
data class HealthResponse(
    val status: String,
    val mqttConnected: Boolean,
    val wsClients: Int,
    val audioSessionActive: Boolean,
    val authRequired: Boolean,
    val dbConnected: Boolean = false
)
