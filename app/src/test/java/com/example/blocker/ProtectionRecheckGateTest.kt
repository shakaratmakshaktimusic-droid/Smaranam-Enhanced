package com.example.blocker

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProtectionRecheckGateTest {

    @Test
    fun repeatedRetriesDoNotResetOrDuplicateTheScheduledRecheck() {
        val gate = ProtectionRecheckGate()

        assertTrue(gate.request())
        repeat(100) {
            assertFalse(gate.request())
        }
        assertTrue(gate.isPending())

        gate.beginRun()

        assertFalse(gate.isPending())
        assertTrue(gate.request())
    }

    @Test
    fun cancellationAllowsANewRecheck() {
        val gate = ProtectionRecheckGate()

        assertTrue(gate.request())
        gate.cancel()

        assertFalse(gate.isPending())
        assertTrue(gate.request())
    }
}
