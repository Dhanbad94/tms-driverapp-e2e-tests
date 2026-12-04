package tms.driver.core.device

import org.slf4j.LoggerFactory
import java.time.Duration

/**
 * Tells a broken device apart from a failing test, and waits for Android to come back.
 *
 * On CI the emulator's Android system services have stopped for a couple of minutes in the middle of a run. While they
 * are gone every new session fails within a second, so one hiccup turned into a string of failed tests.
 */
object DeviceHealth {
    private val log = LoggerFactory.getLogger(DeviceHealth::class.java)

    /** Messages that mean the device or the automation server on it broke. None of them comes from an app assertion. */
    private val DEVICE_ERRORS = listOf(
        "Can't find service:",
        "Failure calling service",
        "Error executing adbExec",
        "instrumentation process is not running",
        "Could not proxy command to the remote server", // the automation server on the device went away mid-command
        "Appium Settings app is not running",
        "device offline",
    )

    fun isDeviceError(error: Throwable): Boolean =
        generateSequence(error) { it.cause }.take(10)
            .any { e -> val text = e.message.orEmpty(); DEVICE_ERRORS.any { text.contains(it) } }

    /** True when the system services a session depends on answer. */
    fun isReady(adb: Adb): Boolean = runCatching {
        listOf("settings", "package", "activity").all { service ->
            adb.run("shell", "service", "check", service, timeoutSeconds = 10).output.contains("$service: found")
        }
    }.getOrDefault(false)

    /**
     * Returns at once when [probe] succeeds. Otherwise polls until it has succeeded twice in a row (restarting services
     * appear before they are usable) or [timeout] passes. Returns whether the device is usable.
     */
    fun awaitReady(
        probe: () -> Boolean,
        timeout: Duration = Duration.ofMinutes(3),
        pause: Duration = Duration.ofSeconds(5),
        sleep: (Duration) -> Unit = { Thread.sleep(it.toMillis()) },
    ): Boolean {
        if (probe()) return true
        log.warn("Android system services are not answering; waiting up to {} s", timeout.seconds)
        var waited = Duration.ZERO
        var inARow = 0
        while (waited < timeout) {
            sleep(pause)
            waited = waited.plus(pause)
            inARow = if (probe()) inARow + 1 else 0
            if (inARow >= 2) {
                log.warn("Android answered again after about {} s", waited.seconds)
                return true
            }
        }
        log.warn("Android did not recover within {} s", timeout.seconds)
        return false
    }

    /** Remembers a device that did not come back, so a lost emulator costs one long wait and not one per test. */
    class Gate(private val await: (probe: () -> Boolean) -> Boolean = { awaitReady(it) }) {
        @Volatile private var gaveUp = false

        fun pass(probe: () -> Boolean): Boolean {
            if (gaveUp && !probe()) return false
            gaveUp = !await(probe)
            return !gaveUp
        }
    }

    /**
     * Runs [test]. If it fails because the device broke and [retryAllowed] is true, calls [recover] and runs it once
     * more. Any other failure, and a second failure, is passed on unchanged.
     */
    fun runWithOneDeviceRetry(retryAllowed: Boolean, test: () -> Unit, recover: (Throwable) -> Unit, again: () -> Unit) {
        try {
            test()
        } catch (first: Throwable) {
            if (!retryAllowed || !isDeviceError(first)) throw first
            recover(first)
            again()
        }
    }
}
