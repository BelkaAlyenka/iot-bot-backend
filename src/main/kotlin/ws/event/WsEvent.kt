package io.github.belkaalyenka.ws.event

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Базовый класс для всех WebSocket-событий.
 * Поле "type" добавляется в JSON автоматически благодаря classDiscriminator = "type"
 * и аннотациям @SerialName на наследниках.
 */
@Serializable
sealed class WsEvent {

    /** Превращает событие в JSON-строку для отправки клиенту */
    fun toJson(): String = jsonFormat.encodeToString(this)

    companion object {
        /** Парсит входящую JSON-строку обратно в нужный подкласс WsEvent */
        fun fromJson(json: String): WsEvent = jsonFormat.decodeFromString(json)
    }
}

/**
 * Событие: на ESP32 нажата кнопка.
 * Пример JSON: {"type":"BUTTON_PRESSED","device":"esp32-hall","timestamp":1710000000}
 */
@Serializable
@SerialName("BUTTON_PRESSED")
data class ButtonPressedEvent(
    val device: String,
    val timestamp: Long = System.currentTimeMillis()
) : WsEvent()

/**
 * Событие: фактическое состояние светодиода на ESP32.
 * Пример JSON: {"type":"LED_STATE","state":"on","timestamp":1710000000}
 */
@Serializable
@SerialName("LED_STATE")
data class LedStateEvent(
    val state: String, // "on" или "off"
    val timestamp: Long = System.currentTimeMillis()
) : WsEvent()

/**
 * Событие: ошибка или информационное сообщение.
 * Пример JSON: {"type":"SERVER_MESSAGE","level":"INFO","message":"Connected"}
 */
@Serializable
@SerialName("SERVER_MESSAGE")
data class ServerMessageEvent(
    val level: String, // "INFO", "WARN", "ERROR"
    val message: String
) : WsEvent()

/**
 * Событие: сервер собрал и сохранил новую аудиозапись.
 * Пример JSON: {"type":"AUDIO_RECEIVED","fileName":"audio_1764...wav","durationSec":3.0,"sizeBytes":96000,"timestamp":...,"complete":true}
 */
@Serializable
@SerialName("AUDIO_RECEIVED")
data class AudioReceivedEvent(
    val fileName: String,
    val durationSec: Double,
    val sizeBytes: Int,
    val timestamp: Long = System.currentTimeMillis(),
    val complete: Boolean = true
) : WsEvent()

/**
 * Событие: телеметрия/статус видеокамеры (раз в 10 секунд).
 * Пример JSON: {"type":"VIDEO_STATUS","device":"cam1","online":true,"recording":false,"freeMb":1024,"timestamp":1710000000}
 */
@Serializable
@SerialName("VIDEO_STATUS")
data class VideoStatusEvent(
    val device: String,
    val online: Boolean,
    val recording: Boolean,
    val freeMb: Int? = null,
    val timestamp: Long = System.currentTimeMillis()
) : WsEvent()

/**
 * Событие: старт или завершение записи видеофайла на камере.
 * Пример JSON: {"type":"RECORDING","device":"cam1","event":"stopped","fileName":"rec_1.mp4","durationSec":5.0,"sizeBytes":240000,"timestamp":1710000000}
 */
@Serializable
@SerialName("RECORDING")
data class RecordingEvent(
    val device: String,
    val event: String, // "started" или "stopped"
    val fileName: String? = null,
    val durationSec: Double? = null,
    val sizeBytes: Long? = null,
    val timestamp: Long = System.currentTimeMillis()
) : WsEvent()

@Serializable
@SerialName("ALARM")
data class AlarmEvent(
    val alarmId: String,
    val device: String,
    val battery: Int? = null,
    val timestamp: Long = System.currentTimeMillis()
) : WsEvent()

@Serializable
@SerialName("DEVICE_STATUS")
data class DeviceStatusEvent(
    val device: String,
    val online: Boolean,
    val battery: Int? = null,
    val lastSeenAt: Long,
    val timestamp: Long = System.currentTimeMillis()
) : WsEvent()

@Serializable
@SerialName("ALARM_ACK")
data class AlarmAckEvent(
    val alarmId: String,
    val state: String,
    val timestamp: Long = System.currentTimeMillis()
) : WsEvent()

@Serializable
@SerialName("ALARM_ESCALATION")
data class AlarmEscalationEvent(
    val alarmId: String,
    val device: String,
    val waitingSec: Long,
    val timestamp: Long = System.currentTimeMillis()
) : WsEvent()

@Serializable
@SerialName("BOT_TELEMETRY")
data class BotTelemetryEvent(
    val device: String,
    val battery: Int?,
    val moving: Boolean,
    val left: Int,
    val right: Int,
    val uptimeMs: Long? = null,
    val timestamp: Long = System.currentTimeMillis()
) : WsEvent()
/**
 * Единый JSON-форматтер.
 */
private val jsonFormat = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
    classDiscriminator = "type"
}