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

    private data class State(val cmd: DriveCommand, val at: Long)

    private val seq = AtomicLong(0)

    @Volatile private var state: State? = null

    val last: DriveCommand? get() = state?.cmd
    val lastAt: Long get() = state?.at ?: 0

    @Synchronized
    fun next(left: Int, right: Int, ttlMs: Long): DriveCommand {
        val cmd = DriveCommand(seq.incrementAndGet(), left, right, ttlMs)
        state = State(cmd, System.currentTimeMillis())   // одна публикация пары
        return cmd
    }

    /**
     * Возвращает команду-стоп, если пульт замолчал дольше TTL + запас.
     * Стоп становится последней командой → повторно для того же случая не срабатывает.
     */
    @Synchronized
    fun watchdogStop(now: Long = System.currentTimeMillis()): DriveCommand? {
        val s = state ?: return null
        if (s.cmd.left == 0 && s.cmd.right == 0) return null
        if (now - s.at < s.cmd.ttlMs + AppConfig.botWatchdogGraceMs) return null
        return next(0, 0, s.cmd.ttlMs)
    }

    fun status(): BotStatusResponse? {
        val s = state ?: return null            // одно чтение → снимок согласован
        val age = System.currentTimeMillis() - s.at
        return BotStatusResponse(
            cmdId = s.cmd.cmdId, left = s.cmd.left, right = s.cmd.right, ttlMs = s.cmd.ttlMs,
            ageMs = age,
            moving = (s.cmd.left != 0 || s.cmd.right != 0) && age < s.cmd.ttlMs
        )
    }
}