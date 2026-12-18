package io.github.belkaalyenka.bot

import io.github.belkaalyenka.config.AppConfig
import kotlinx.serialization.Serializable
import java.util.concurrent.atomic.AtomicLong

@Serializable
data class DriveCommand(val cmdId: Long, val left: Int, val right: Int, val ttlMs: Long)

@Serializable
data class DriveRequest(val left: Int, val right: Int, val ttlMs: Long? = null)

@Serializable
data class BotStatusResponse(
    val cmdId: Long,
    val left: Int,
    val right: Int,
    val ttlMs: Long,
    val ageMs: Long,
    val moving: Boolean
)

object BotController {

    private val seq = AtomicLong(0)

    @Volatile var last: DriveCommand? = null
        private set
    @Volatile var lastAt: Long = 0
        private set

    fun next(left: Int, right: Int, ttlMs: Long): DriveCommand {
        val cmd = DriveCommand(seq.incrementAndGet(), left, right, ttlMs)
        last = cmd
        lastAt = System.currentTimeMillis()
        return cmd
    }

    fun status(): BotStatusResponse? {
        val cmd = last ?: return null
        val age = System.currentTimeMillis() - lastAt
        return BotStatusResponse(
            cmdId = cmd.cmdId, left = cmd.left, right = cmd.right, ttlMs = cmd.ttlMs,
            ageMs = age,
            moving = (cmd.left != 0 || cmd.right != 0) && age < cmd.ttlMs
        )
    }
}