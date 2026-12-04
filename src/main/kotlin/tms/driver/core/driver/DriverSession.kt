package tms.driver.core.driver

import io.appium.java_client.android.AndroidDriver
import org.slf4j.LoggerFactory
import tms.driver.core.config.EnvConfig
import tms.driver.core.device.Adb
import tms.driver.core.device.DeviceHealth

/** Thread-local holder so screen objects and the JUnit extension share one session per test thread. */
object DriverSession {
    private val log = LoggerFactory.getLogger(DriverSession::class.java)
    private val deviceGate = DeviceHealth.Gate()
    private val driverHolder = ThreadLocal<AndroidDriver?>()
    private val configHolder = ThreadLocal<EnvConfig?>()

    val driver: AndroidDriver
        get() = driverHolder.get() ?: error("No active driver session on this thread")

    val config: EnvConfig
        get() = configHolder.get() ?: error("No active configuration on this thread")

    val isActive: Boolean get() = driverHolder.get() != null

    fun start(config: EnvConfig): AndroidDriver {
        check(!isActive) { "A driver session is already active on this thread" }
        val driver = createOnReadyDevice(config)
        driverHolder.set(driver)
        configHolder.set(config)
        return driver
    }

    /** Waits for Android before opening a session, and tries once more if the device broke while opening it. */
    private fun createOnReadyDevice(config: EnvConfig): AndroidDriver {
        val adb = Adb(config.udid)
        val usesLocalAdb = config.udid?.startsWith("emulator") ?: true // real or remote devices are left alone
        fun await(): Boolean = !usesLocalAdb || deviceGate.pass { DeviceHealth.isReady(adb) }
        await()
        return try {
            DriverFactory.create(config)
        } catch (e: Exception) {
            if (!DeviceHealth.isDeviceError(e)) throw e
            log.warn("The session did not start because of a device error; trying once more: {}", e.message?.take(200))
            Thread.sleep(10_000)
            if (!await()) throw e
            DriverFactory.create(config)
        }
    }

    /** Closing the session never changes a test's result: a failure here is only logged. */
    fun stop() {
        try {
            driverHolder.get()?.quit()
        } catch (e: Exception) {
            log.warn("Closing the session failed: {}", e.message?.take(300))
        } finally {
            driverHolder.remove()
            configHolder.remove()
        }
    }
}
