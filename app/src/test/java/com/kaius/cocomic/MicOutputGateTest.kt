package com.kaius.cocomic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MicOutputGateTest {
    @Test fun `initial output waits for the expected route`() {
        val gate = MicOutputGate()
        assertFalse(gate.canOutput())
        assertFalse(gate.updateRoute(ready = true, deviceChanged = true))
        assertTrue(gate.canOutput())
    }

    @Test fun `reconnecting a device keeps mic muted until explicit unmute`() {
        val gate = MicOutputGate()
        gate.updateRoute(ready = true, deviceChanged = true)
        assertTrue(gate.updateRoute(ready = false, deviceChanged = true))
        gate.setMuted(false)
        assertEquals(MuteReason.ROUTE_CHANGED, gate.muteReason)
        gate.updateRoute(ready = true, deviceChanged = true)
        assertFalse(gate.canOutput())
        assertEquals(MuteReason.ROUTE_CHANGED, gate.muteReason)
        gate.setMuted(false)
        assertTrue(gate.canOutput())
    }

    @Test fun `swapping two matching devices also requires unmute`() {
        val gate = MicOutputGate()
        gate.updateRoute(ready = true, deviceChanged = true)
        assertTrue(gate.updateRoute(ready = true, deviceChanged = true))
        assertFalse(gate.canOutput())
        assertEquals(MuteReason.ROUTE_CHANGED, gate.muteReason)
    }

    @Test fun `disconnect warning blocks a stale unmute action`() {
        val gate = MicOutputGate()
        gate.updateRoute(ready = true, deviceChanged = true)
        gate.setMuted(true)
        gate.disconnect()
        gate.setMuted(false)
        assertFalse(gate.canOutput())
        assertEquals(MuteReason.ROUTE_CHANGED, gate.muteReason)
    }

    @Test fun `manual mute stays active on the same route until unmute`() {
        val gate = MicOutputGate()
        gate.updateRoute(ready = true, deviceChanged = true)
        gate.setMuted(true)
        assertFalse(gate.updateRoute(ready = true, deviceChanged = false))
        assertFalse(gate.canOutput())
        assertEquals(MuteReason.MANUAL, gate.muteReason)
        gate.setMuted(false)
        assertTrue(gate.canOutput())
    }
}
