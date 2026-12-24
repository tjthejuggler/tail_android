package com.example.tail

import com.example.tail.data.debug.DevConnection
import com.example.tail.data.debug.DevHost
import com.example.tail.data.debug.DevJobClient
import com.example.tail.ui.dev.LAPTOP_SILENT
import com.example.tail.ui.dev.SERVER_SILENT
import com.example.tail.ui.dev.devPillLabel
import com.example.tail.ui.dev.devSaidNo
import com.example.tail.ui.dev.devSilent
import com.example.tail.ui.dev.devWaiting
import com.example.tail.ui.dev.named
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * How the popup speaks of the two machines that run jobs: the laptop is
 * named alone only when it is alone, and a job on the server is never said
 * to be on the laptop.
 */
class DevHostTextTest {

    private fun at(time: Long) = DevConnection.Reachable(time)

    @Test
    fun `what is waited for is named - one machine, or the laptop and then the server`() {
        assertEquals("Waiting for the laptop — it goes out as soon as it answers", devWaiting(listOf(DevHost.LAPTOP)))
        assertEquals("Waiting for the server — it goes out as soon as it answers", devWaiting(listOf(DevHost.SERVER)))
        assertEquals("Waiting for the laptop or the server — it goes out as soon as one answers", devWaiting(listOf(DevHost.LAPTOP, DevHost.SERVER)))
        assertEquals("Waiting for the server or the laptop — it goes out as soon as one answers", devWaiting(listOf(DevHost.SERVER, DevHost.LAPTOP)))
        assertEquals("Waiting for the laptop — it goes out as soon as it answers", devWaiting(emptyList()))   // nothing decided: the laptop
        assertEquals("the laptop", DevHost.LAPTOP.named())
        assertEquals("the server", DevHost.SERVER.named())
        assertEquals("The server said no: not yet", devSaidNo(DevHost.SERVER, "not yet"))
        assertEquals("Laptop + server", listOf(DevHost.LAPTOP, DevHost.SERVER).named())
        assertEquals("The laptop said no: not yet", devSaidNo(DevHost.LAPTOP, "not yet"))
    }

    @Test
    fun `silence is the machine's that was silent - and its own words when it said why`() {
        assertEquals("The laptop did not answer — is it on?", devSilent(DevHost.LAPTOP, null))
        assertEquals(LAPTOP_SILENT, devSilent(DevHost.LAPTOP, DevJobClient.NO_ANSWER))
        assertEquals("The server did not answer", devSilent(DevHost.SERVER, DevJobClient.NO_ANSWER_SERVER))
        assertEquals(SERVER_SILENT, devSilent(DevHost.SERVER, ""))
        // a reason worth reading is passed on: nothing will go through until Settings is fixed
        assertEquals("The server bridge is not configured (Remote server URL and app token in Settings)",
                     devSilent(DevHost.SERVER, DevJobClient.NOT_CONFIGURED_SERVER))
        assertEquals("The server cannot run jobs right now", devSilent(DevHost.SERVER, DevJobClient.CANNOT_RUN_SERVER))
        assertEquals("The laptop bridge is not configured (Garmin proxy URL and app token in Settings)",
                     devSilent(DevHost.LAPTOP, DevJobClient.NOT_CONFIGURED))
    }

    @Test
    fun `the pill names the machines that are there - or the ones that are silent`() {
        assertEquals("Checking…", devPillLabel(DevConnection.Unknown, emptyMap()))
        assertEquals("No access", devPillLabel(DevConnection.NoAccess("x", 1), emptyMap()))
        assertEquals("Laptop ready", devPillLabel(at(1), mapOf(DevHost.LAPTOP to at(1))))                 // as it always was
        assertEquals("Laptop + server ready", devPillLabel(at(2), mapOf(DevHost.SERVER to at(2), DevHost.LAPTOP to at(1))))
        assertEquals("Server ready", devPillLabel(at(2), mapOf(DevHost.SERVER to at(2), DevHost.LAPTOP to DevConnection.Unreachable("off", 1))))
        val laptopOff = mapOf(DevHost.LAPTOP to DevConnection.Unreachable("off", 1))
        assertEquals("Laptop offline", devPillLabel(DevConnection.Unreachable("off", 1), laptopOff))
        val bothOff = laptopOff + (DevHost.SERVER to DevConnection.Unreachable("x", 2))
        assertEquals("Laptop + server offline", devPillLabel(DevConnection.Unreachable("off; x", 2), bothOff))
        assertEquals("Server offline", devPillLabel(DevConnection.Unreachable("x", 2),
            mapOf(DevHost.SERVER to DevConnection.Unreachable("x", 2), DevHost.LAPTOP to DevConnection.NoAccess("token", 1))))
        assertEquals("Ready", devPillLabel(at(1), emptyMap()))                                        // nothing known yet: no name is invented
    }
}
