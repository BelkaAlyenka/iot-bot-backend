package io.github.belkaalyenka.mqtt

import io.github.belkaalyenka.alarm.Alarm
import io.github.belkaalyenka.alarm.AlarmRegistry
import io.github.belkaalyenka.alarm.STATE_RECEIVED
import io.github.belkaalyenka.audio.AudioCollector
import io.github.belkaalyenka.bot.BotController
import io.github.belkaalyenka.bot.DriveCommand
import io.github.belkaalyenka.config.AppConfig
import io.github.belkaalyenka.device.DeviceRegistry
import io.github.belkaalyenka.device.DeviceStatus
import io.github.belkaalyenka.ws.WebSocketHub
import io.github.belkaalyenka.ws.event.AlarmEscalationEvent
import io.github.belkaalyenka.ws.event.AlarmEvent
import io.github.belkaalyenka.ws.event.AudioReceivedEvent
import io.github.belkaalyenka.ws.event.BotTelemetryEvent
import io.github.belkaalyenka.ws.event.ButtonPressedEvent
import io.github.belkaalyenka.ws.event.DeviceStatusEvent
import io.github.belkaalyenka.ws.event.RecordingEvent
import io.github.belkaalyenka.ws.event.ServerMessageEvent
import io.github.belkaalyenka.ws.event.VideoStatusEvent
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull
import org.eclipse.paho.client.mqttv3.*
import org.eclipse.paho.client.mqttv3.persist.MemoryPersistence
import org.slf4j.LoggerFactory
import kotlinx.serialization.json.put

object MqttService {

    private val logger = LoggerFactory.getLogger(MqttService::class.java)
    private const val CONNECTION_TIMEOUT_SEC = 10
    private const val KEEP_ALIVE_INTERVAL_SEC = 20

    // Удалили старую const val BROKER_URL, оставили только чтение из AppConfig:
    private val BROKER_URL = AppConfig.brokerUrl
    private val TOPIC_PREFIX = AppConfig.topicPrefix
    private val TOPIC_LED = "$TOPIC_PREFIX/led"
    private val TOPIC_BUTTON = "$TOPIC_PREFIX/button"
    private val TOPIC_AUDIO_META = "$TOPIC_PREFIX/audio/meta"
    private val TOPIC_AUDIO_DATA = "$TOPIC_PREFIX/audio/data"
    private val TOPIC_VIDEO_CMD = "$TOPIC_PREFIX/video/cmd"
    private val TOPIC_VIDEO_STATUS = "$TOPIC_PREFIX/video/status"
    private val TOPIC_VIDEO_RECORDING = "$TOPIC_PREFIX/video/recording"
    private val TOPIC_ALARM = "$TOPIC_PREFIX/alarm"
    private val TOPIC_ALARM_ACK = "$TOPIC_PREFIX/alarm/ack"
    private val TOPIC_STATUS = "$TOPIC_PREFIX/status"
    private val TOPIC_BOT_CMD = "$TOPIC_PREFIX/bot/cmd"
    private val TOPIC_BOT_TELEMETRY = "$TOPIC_PREFIX/bot/telemetry"

    private val clientId = AppConfig.mqttClientId
    private lateinit var client: MqttClient

    private val eventChannel = Channel<Pair<String, ByteArray>>(Channel.UNLIMITED)
    private val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())

    fun start() {
        startEventProcessor()
        startStaleSessionSweeper()
        startBotWatchdog()

        client = MqttClient(BROKER_URL, clientId, MemoryPersistence())

        client = MqttClient(BROKER_URL, clientId, MemoryPersistence())

        client.setCallback(object : MqttCallbackExtended {
            override fun connectComplete(reconnect: Boolean, serverURI: String?) {
                val status = if (reconnect) "Переподключено" else "Подключено"
                logger.info("✅ $status к MQTT брокеру ($serverURI)")
                subscribeToTopics()
            }

            override fun connectionLost(cause: Throwable?) {
                logger.warn("⚠️ Связь с MQTT потеряна: ${cause?.message}")
            }

            override fun messageArrived(topic: String?, message: MqttMessage?) {
                val payload = message?.payload ?: return
                if (topic == null) return

                logger.debug("📩 MQTT [$topic]: ${payload.size} байт")
                eventChannel.trySend(topic to payload)
            }

            override fun deliveryComplete(token: IMqttDeliveryToken?) {}
        })

        val options = MqttConnectOptions().apply {
            isCleanSession = AppConfig.mqttCleanSession
            isAutomaticReconnect = true
            connectionTimeout = CONNECTION_TIMEOUT_SEC
            keepAliveInterval = KEEP_ALIVE_INTERVAL_SEC

            AppConfig.mqttUser?.let { userName = it }
            AppConfig.mqttPassword?.let { password = it.toCharArray() }

            // Включаем TLS/SSL для защищённых соединений
            if (BROKER_URL.startsWith("ssl://", ignoreCase = true)) {
                socketFactory = javax.net.ssl.SSLSocketFactory.getDefault()
            }
        }

        logger.info("🔌 Подключаемся к MQTT брокеру: $BROKER_URL")
        try {
            client.connect(options)
        } catch (e: MqttException) {
            logger.error("❌ Не удалось подключиться к MQTT при старте (будут попытки автопереподключения): ${e.message}")
        }
    }

    private fun startBotWatchdog() {
        scope.launch {
            while (isActive) {
                delay(100)
                BotController.watchdogStop()?.let { stopCmd ->
                    logger.warn("🛑 Watchdog: пульт замолчал → стоп cmd#${stopCmd.cmdId}")
                    try {
                        publishBotCommand(stopCmd, stop = true)
                        WebSocketHub.broadcast(
                            ServerMessageEvent(
                                level = "WARN",
                                message = "Watchdog остановил бота: нет команд от пульта"
                            )
                        )
                    } catch (e: Exception) {
                        logger.error("❌ Watchdog не смог отправить стоп: ${e.message}")
                    }
                }
            }
        }
    }

    private fun startEventProcessor() {
        scope.launch {
            try {
                for ((topic, payload) in eventChannel) {
                    handleMqttMessage(topic, payload)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                logger.error("❌ Обработчик MQTT событий упал: ${e.message}", e)
            }
        }
    }

    // 2. Периодическая очистка зависших сессий каждые 5 секунд
    private fun startStaleSessionSweeper() {
        scope.launch {
            while (isActive) {
                delay(5_000)
                AudioCollector.sweepStale()
                DeviceRegistry.sweepOffline().forEach {
                    WebSocketHub.broadcast(DeviceStatusEvent(it.device, false, it.battery, it.lastSeenAt))
                }
                AlarmRegistry.unattendedForEscalation(AppConfig.alarmEscalationTimeoutMs).forEach { alarm ->
                    val waiting = (System.currentTimeMillis() - alarm.receivedAt) / 1000
                    logger.warn("🚨 ЭСКАЛАЦИЯ: тревога ${alarm.alarmId} без ответа ${waiting}с")
                    WebSocketHub.broadcast(AlarmEscalationEvent(alarm.alarmId, alarm.device, waiting))
                }
            }
        }
    }


    private suspend fun handleMqttMessage(topic: String, payload: ByteArray) {
        try {
            when (topic) {
                TOPIC_BUTTON -> {
                    val text = String(payload, Charsets.UTF_8)
                    val device = Json.parseToJsonElement(text).jsonObject["device"]
                        ?.jsonPrimitive?.contentOrNull ?: "unknown"

                    logger.info("🎯 Кнопка нажата на устройстве: $device")
                    WebSocketHub.broadcast(ButtonPressedEvent(device = device))
                }

                TOPIC_AUDIO_META -> {
                    val text = String(payload, Charsets.UTF_8)
                    val json = Json.parseToJsonElement(text).jsonObject
                    when (json["type"]?.jsonPrimitive?.contentOrNull) {
                        // 3. Передаём метаданные сессии (chunks, id, device)
                        "start" -> AudioCollector.onStart(
                            sampleRate = json["rate"]?.jsonPrimitive?.intOrNull ?: 16000,
                            expected = json["chunks"]?.jsonPrimitive?.intOrNull,
                            id = json["id"]?.jsonPrimitive?.contentOrNull,
                            device = json["device"]?.jsonPrimitive?.contentOrNull
                        )
                        // 4. Передаём флаг целостности complete в WebSocket-событие
                        "end" -> {
                            val saved = AudioCollector.onEnd()
                            if (saved != null) {
                                WebSocketHub.broadcast(
                                    AudioReceivedEvent(
                                        fileName = saved.fileName,
                                        durationSec = saved.durationSec,
                                        sizeBytes = saved.sizeBytes,
                                        complete = saved.complete
                                    )
                                )
                            }
                        }
                        else -> logger.warn("⚠️ Неизвестный тип meta-сообщения: $text")
                    }
                }

                TOPIC_AUDIO_DATA -> AudioCollector.onData(payload)

                TOPIC_VIDEO_STATUS -> {
                    val json = Json.parseToJsonElement(String(payload, Charsets.UTF_8)).jsonObject
                    WebSocketHub.broadcast(
                        VideoStatusEvent(
                            device = json["device"]?.jsonPrimitive?.contentOrNull ?: "cam?",
                            online = json["online"]?.jsonPrimitive?.booleanOrNull ?: true,
                            recording = json["recording"]?.jsonPrimitive?.booleanOrNull ?: false,
                            freeMb = json["freeMb"]?.jsonPrimitive?.intOrNull
                        )
                    )
                }

                TOPIC_VIDEO_RECORDING -> {
                    val json = Json.parseToJsonElement(String(payload, Charsets.UTF_8)).jsonObject
                    val event = RecordingEvent(
                        device = json["device"]?.jsonPrimitive?.contentOrNull ?: "cam?",
                        event = json["event"]?.jsonPrimitive?.contentOrNull ?: "unknown",
                        fileName = json["fileName"]?.jsonPrimitive?.contentOrNull,
                        durationSec = json["durationSec"]?.jsonPrimitive?.doubleOrNull,
                        sizeBytes = json["sizeBytes"]?.jsonPrimitive?.longOrNull
                    )
                    logger.info("🎬 Запись ${event.event}: ${event.fileName ?: "-"}")
                    WebSocketHub.broadcast(event)
                }

                TOPIC_ALARM -> {
                    val json = Json.parseToJsonElement(String(payload, Charsets.UTF_8)).jsonObject
                    val id = json["alarmId"]?.jsonPrimitive?.contentOrNull
                    if (id == null) logger.warn("⚠️ Тревога без alarmId — дедупликация невозможна")

                    val alarm = Alarm(
                        alarmId = id ?: "noid-${System.currentTimeMillis()}",
                        device = json["device"]?.jsonPrimitive?.contentOrNull ?: "bracelet?",
                        battery = json["battery"]?.jsonPrimitive?.intOrNull,
                        receivedAt = System.currentTimeMillis(),
                        state = STATE_RECEIVED
                    )
                    if (AlarmRegistry.register(alarm)) {
                        WebSocketHub.broadcast(AlarmEvent(alarm.alarmId, alarm.device, alarm.battery, alarm.receivedAt))
                        try {
                            publishAlarmAck(alarm.alarmId, STATE_RECEIVED)
                        } catch (e: Exception) {
                            logger.warn("⚠️ Не удалось отправить received-ack: ${e.message}")
                        }
                    }
                }


                TOPIC_STATUS -> {
                    val json = Json.parseToJsonElement(String(payload, Charsets.UTF_8)).jsonObject
                    val status = DeviceStatus(
                        device = json["device"]?.jsonPrimitive?.contentOrNull ?: "unknown",
                        online = json["online"]?.jsonPrimitive?.booleanOrNull ?: true,
                        battery = json["battery"]?.jsonPrimitive?.intOrNull,
                        lastSeenAt = System.currentTimeMillis()
                    )
                    if (DeviceRegistry.update(status)) {
                        WebSocketHub.broadcast(
                            DeviceStatusEvent(
                                status.device,
                                status.online,
                                status.battery,
                                status.lastSeenAt
                            )
                        )
                    }
                }

                TOPIC_BOT_TELEMETRY -> {
                    val json = Json.parseToJsonElement(String(payload, Charsets.UTF_8)).jsonObject
                    val device = json["device"]?.jsonPrimitive?.contentOrNull ?: "bot?"
                    val battery = json["battery"]?.jsonPrimitive?.intOrNull
                    val moving = json["moving"]?.jsonPrimitive?.booleanOrNull ?: false
                    val left = json["left"]?.jsonPrimitive?.intOrNull ?: 0
                    val right = json["right"]?.jsonPrimitive?.intOrNull ?: 0

                    val status = DeviceStatus(device, online = true, battery = battery, lastSeenAt = System.currentTimeMillis())
                    if (DeviceRegistry.update(status)) {
                        WebSocketHub.broadcast(DeviceStatusEvent(device, true, battery, status.lastSeenAt))
                    }

                    WebSocketHub.broadcast(
                        BotTelemetryEvent(
                            device,
                            battery,
                            moving,
                            left,
                            right,
                            json["uptimeMs"]?.jsonPrimitive?.longOrNull
                        )
                    )
                }

                else -> logger.debug("Неизвестный топик: $topic")
            }
        } catch (e: Exception) {
            logger.warn("⚠️ Не удалось обработать MQTT-сообщение [$topic]: ${e.message}")
        }
    }

    private fun subscribeToTopics() {
        try {
            client.subscribe(TOPIC_BUTTON, 1)
            client.subscribe(TOPIC_AUDIO_META, 1)
            client.subscribe(TOPIC_AUDIO_DATA, 1)
            client.subscribe(TOPIC_VIDEO_STATUS, 1)
            client.subscribe(TOPIC_VIDEO_RECORDING, 1)
            client.subscribe(TOPIC_ALARM, 1)
            client.subscribe(TOPIC_STATUS, 1)
            client.subscribe(TOPIC_BOT_TELEMETRY, 0)
            logger.info("📡 Подписались на: $TOPIC_BUTTON, $TOPIC_AUDIO_META, $TOPIC_AUDIO_DATA")
        } catch (e: MqttException) {
            logger.error("❌ Ошибка подписки: ${e.message}")
        }
    }

    // 5. Метод проверки статуса подключения (например, для /health эндпоинта)
    fun isConnected(): Boolean = ::client.isInitialized && client.isConnected

    suspend fun publishLedState(state: String) = withContext(Dispatchers.IO) {
        if (!isConnected()) {
            throw IllegalStateException("MQTT клиент не подключен к брокеру")
        }

        val jsonPayload = """{"state": "$state"}"""
        val message = MqttMessage(jsonPayload.toByteArray(Charsets.UTF_8)).apply { qos = 1 }

        client.publish(TOPIC_LED, message)
        logger.info("📤 Отправлено в топик $TOPIC_LED (QoS=1): $jsonPayload")
    }

    suspend fun publishVideoCommand(cmd: String, fps: Int? = null) {
        withContext(Dispatchers.IO) {
            if (!::client.isInitialized || !client.isConnected) {
                throw IllegalStateException("MQTT не подключен")
            }
            val payload = buildJsonObject {
                put("cmd", cmd)
                fps?.let { put("fps", it) }
            }.toString()
            client.publish(TOPIC_VIDEO_CMD, MqttMessage(payload.toByteArray()).apply { qos = 1 })
            logger.info("📤 Команда камере: $payload")
        }
    }

    suspend fun publishAlarmAck(alarmId: String, state: String) {
        withContext(Dispatchers.IO) {
            if (!isConnected()) {
                throw IllegalStateException("MQTT не подключен")
            }
            val payload = buildJsonObject {
                put("alarmId", alarmId)
                put("state", state)
            }.toString()
            client.publish(TOPIC_ALARM_ACK, MqttMessage(payload.toByteArray()).apply { qos = 1 })
            logger.info("📤 Ack браслету: $payload")
        }
    }

    suspend fun publishBotCommand(cmd: DriveCommand, stop: Boolean) {
        withContext(Dispatchers.IO) {
            if (!::client.isInitialized || !client.isConnected) {
                throw IllegalStateException("MQTT не подключен")
            }
            val payload = buildJsonObject {
                put("cmdId", cmd.cmdId)
                put("left", cmd.left)
                put("right", cmd.right)
                put("ttlMs", cmd.ttlMs)
            }.toString()
            client.publish(TOPIC_BOT_CMD, MqttMessage(payload.toByteArray()).apply {
                qos = if (stop) 1 else 0
            })
            logger.info("🤖 Команда боту: $payload (qos=${if (stop) 1 else 0})")
        }
    }

    fun stop() {
        scope.cancel()
        eventChannel.close()

        if (!::client.isInitialized) return
        try {
            if (client.isConnected) client.disconnect()
        } catch (e: Exception) {
            logger.warn("⚠️ Ошибка при отключении MQTT: ${e.message}")
        } finally {
            try {
                client.close()
                logger.info("✅ MQTT клиент корректно остановлен")
            } catch (e: Exception) {
                logger.warn("⚠️ Ошибка при закрытии MQTT: ${e.message}")
            }
        }
    }
}


