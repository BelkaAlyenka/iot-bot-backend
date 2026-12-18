package io.github.belkaalyenka.alarm

import java.util.UUID
import kotlin.test.*

class AlarmRegistryTest {

    private fun alarm(id: String) = Alarm(id, "test", 80, System.currentTimeMillis(), STATE_RECEIVED)

    @Test fun `duplicate alarm is ignored`() {
        val a = alarm("dup-${UUID.randomUUID()}")
        assertTrue(AlarmRegistry.register(a))
        assertFalse(AlarmRegistry.register(a))
    }

    @Test fun `accept is idempotent`() {
        val id = "acc-${UUID.randomUUID()}"
        AlarmRegistry.register(alarm(id))
        assertEquals(AcceptOutcome.ACCEPTED, AlarmRegistry.accept(id))
        assertEquals(AcceptOutcome.ALREADY_ACCEPTED, AlarmRegistry.accept(id))
    }

    @Test fun `accept unknown returns NOT_FOUND`() {
        assertEquals(AcceptOutcome.NOT_FOUND, AlarmRegistry.accept("nope-${UUID.randomUUID()}"))
    }

    @Test fun `accepted alarm leaves active list`() {
        val id = "act-${UUID.randomUUID()}"
        AlarmRegistry.register(alarm(id))
        AlarmRegistry.accept(id)
        assertFalse(AlarmRegistry.active().any { it.alarmId == id })
    }

    @Test fun `escalation fires once`() {
        val id = "esc-${UUID.randomUUID()}"
        AlarmRegistry.register(Alarm(id, "test", 80, System.currentTimeMillis() - 120_000, STATE_RECEIVED))
        assertTrue(AlarmRegistry.unattendedForEscalation(60_000).any { it.alarmId == id })
        assertFalse(AlarmRegistry.unattendedForEscalation(60_000).any { it.alarmId == id })
    }
}