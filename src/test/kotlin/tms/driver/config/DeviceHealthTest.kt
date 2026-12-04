package tms.driver.config

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import tms.driver.core.device.DeviceHealth
import java.time.Duration

@Tag("config")
@DisplayName("Recovery from a broken emulator")
class DeviceHealthTest {
    private val deviceError = RuntimeException("Original error: Error executing adbExec ... cmd: Can't find service: settings")

    @Test
    @DisplayName("Device errors are told apart from test failures, also when wrapped")
    fun recognisesDeviceErrors() {
        assertTrue(DeviceHealth.isDeviceError(deviceError))
        assertTrue(DeviceHealth.isDeviceError(IllegalStateException("wrapped", RuntimeException("the instrumentation process is not running (probably crashed)"))))
        assertTrue(DeviceHealth.isDeviceError(RuntimeException("Could not proxy command to the remote server. Original error: socket hang up")))
        assertFalse(DeviceHealth.isDeviceError(AssertionError("Submit should be disabled")))
        assertFalse(DeviceHealth.isDeviceError(RuntimeException()))
    }

    @Test
    @DisplayName("A healthy device is not waited for; a broken one must answer twice in a row; waiting ends at the time limit")
    fun waitsForTheDevice() {
        var sleeps = 0
        assertTrue(DeviceHealth.awaitReady({ true }, sleep = { sleeps++ }))
        assertEquals(0, sleeps)
        val answers = ArrayDeque(listOf(false, false, true, false, true, true))
        assertTrue(DeviceHealth.awaitReady({ answers.removeFirst() }, sleep = { sleeps++ }))
        assertEquals(5, sleeps)
        sleeps = 0
        assertFalse(DeviceHealth.awaitReady({ false }, Duration.ofSeconds(20), Duration.ofSeconds(5), { sleeps++ }))
        assertEquals(4, sleeps)
    }

    @Test
    @DisplayName("A device that never came back is not waited for again until it answers")
    fun waitsOnceForALostDevice() {
        var waits = 0
        var up = false
        val gate = DeviceHealth.Gate { probe -> waits++; probe() }
        assertFalse(gate.pass { up })
        assertFalse(gate.pass { up })
        assertEquals(1, waits)
        up = true
        assertTrue(gate.pass { up })
        assertEquals(2, waits)
    }

    @Test
    @DisplayName("A test is run again once after a device error only, and only where that is allowed")
    fun retriesOnceForDeviceErrorsOnly() {
        var again = 0
        DeviceHealth.runWithOneDeviceRetry(true, { throw deviceError }, {}, { again++ })
        assertEquals(1, again)
        assertThrows(AssertionError::class.java) { DeviceHealth.runWithOneDeviceRetry(true, { throw AssertionError("real") }, {}, { again++ }) }
        assertThrows(RuntimeException::class.java) { DeviceHealth.runWithOneDeviceRetry(false, { throw deviceError }, {}, { again++ }) }
        assertEquals(1, again)
        assertThrows(RuntimeException::class.java) { DeviceHealth.runWithOneDeviceRetry(true, { throw deviceError }, {}, { throw deviceError }) }
    }
}
