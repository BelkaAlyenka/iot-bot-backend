package io.github.belkaalyenka.bot

import io.github.belkaalyenka.config.AppConfig
import kotlin.test.*

class BotControllerTest {

    @Test fun `cmd ids are monotonic`() {
        val a = BotController.next(10, 10, 400)
        val b = BotController.next(20, 20, 400)
        assertTrue(b.cmdId > a.cmdId)
    }

    @Test fun `watchdog stays silent before ttl`() {
        BotController.next(50, 50, 400)
        assertNull(BotController.watchdogStop(System.currentTimeMillis() + 100))
    }

    @Test fun `watchdog stops exactly once after ttl`() {
        val drive = BotController.next(50, 50, 400)
        val future = System.currentTimeMillis() + 400 + AppConfig.botWatchdogGraceMs + 50

        val stop = BotController.watchdogStop(future)
        assertNotNull(stop)
        assertEquals(0, stop.left)
        assertEquals(0, stop.right)
        assertTrue(stop.cmdId > drive.cmdId)

        assertNull(BotController.watchdogStop(future + 5000))   // повторно не срабатывает
    }

    @Test fun `watchdog ignores zero command`() {
        BotController.next(0, 0, 400)
        assertNull(BotController.watchdogStop(System.currentTimeMillis() + 10_000))
    }

    @Test fun `fresh moving command reports moving`() {
        BotController.next(40, 40, 1000)
        assertTrue(BotController.status()!!.moving)
    }
}