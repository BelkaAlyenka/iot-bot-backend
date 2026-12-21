package io.github.belkaalyenka.device

import io.github.belkaalyenka.config.AppConfig
import kotlinx.serialization.Serializable
import org.slf4j.LoggerFactory
import java.util.concurrent.ConcurrentHashMap

@Serializable
data class DeviceStatus(
    val device: String,
    val online: Boolean,
    val battery: Int?,
    val lastSeenAt: Long
)

object DeviceRegistry {

    private val logger = LoggerFactory.getLogger(DeviceRegistry::class.java)
    private val devices = ConcurrentHashMap<String, DeviceStatus>()

    /** @return true, если состояние изменилось — чтобы не спамить в WS каждым heartbeat. */
    fun update(status: DeviceStatus): Boolean {
        val prev = devices[status.device]
        devices[status.device] = status
        val changed = prev == null || prev.online != status.online || prev.battery != status.battery
        if (changed) {
            logger.info("📡 ${status.device}: ${if (status.online) "онлайн" else "офлайн"} (батарея ${status.battery ?: "?"}%)")
        }
        return changed
    }

    fun all(): List<DeviceStatus> = devices.values.sortedBy { it.device }

    /** Запасной путь: LWT не пришёл, но heartbeat пропал. */
    fun sweepOffline(): List<DeviceStatus> {
        val now = System.currentTimeMillis()
        val changed = mutableListOf<DeviceStatus>()
        devices.replaceAll { _, s ->
            if (s.online && now - s.lastSeenAt > AppConfig.deviceOfflineTimeoutMs) {
                val off = s.copy(online = false)
                changed.add(off)
                off
            } else s
        }
        return changed
    }
}