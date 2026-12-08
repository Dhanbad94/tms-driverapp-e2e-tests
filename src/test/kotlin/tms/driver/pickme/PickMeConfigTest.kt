package tms.driver.pickme

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import tms.driver.backend.PickMeConfig
import tms.driver.backend.PickMeRequestState

/** Pick Me settings and request states; no device or network (tag "config"). */
@Tag("config")
class PickMeConfigTest {
    private fun config(rideUrl: String, apiUrl: String) = PickMeConfig(
        rideUrl, apiUrl, "AUTOFR", 2499, "E Block Sector 55 Market", 18607, "Sector 57/58 Chowk", "+91", "8676913831",
    )

    @Test
    fun `staging has the AUTOFR route 2499 defaults`() {
        if (System.getenv().keys.any { it.startsWith("TMS_PICKME_") && it != "TMS_PICKME_DRIVER_PHONE" && it != "TMS_PICKME_DRIVER_PASSCODE" }) return
        val c = PickMeConfig.fromEnvironment("staging")!!
        assertEquals("AUTOFR", c.org)
        assertEquals(2499L, c.routeId)
        assertEquals(18607L, c.stopId)
        assertEquals("8676913831", c.riderPhone)
    }

    @Test
    fun `an environment without Pick Me settings has no config`() {
        if (System.getenv("TMS_PICKME_RIDE_URL") != null) return
        assertNull(PickMeConfig.fromEnvironment("pre_production"))
    }

    @Test
    fun `production hosts are refused`() {
        assertThrows(IllegalArgumentException::class.java) { config("https://ride.trackmyshuttle.com", "https://api.trackmyshuttle.com") }
    }

    @Test
    fun `the driver API client refuses production hosts`() {
        if (System.getenv("TMS_ALLOW_PRODUCTION") == "yes") return
        assertThrows(IllegalArgumentException::class.java) {
            tms.driver.backend.DriverApiConfig.requireNonProductionHost("https://driverapi.trackmyshuttle.com/driver/api/v1")
        }
        tms.driver.backend.DriverApiConfig.requireNonProductionHost(tms.driver.backend.PickMeDriverConfig.STAGING_URL)
    }

    @Test
    fun `the driver API has no default outside staging`() {
        if (System.getenv("TMS_PICKME_DRIVER_API_URL") != null) return
        assertNull(tms.driver.backend.PickMeDriverConfig.fromEnvironment("pre_production"))
    }

    @Test
    fun `closed requests need no cleanup`() {
        assertEquals(true, PickMeRequestState(200, "rejected", null, "").closed)
        assertEquals(true, PickMeRequestState(200, "accepted", "picked_up", "").closed)
        assertEquals(false, PickMeRequestState(200, "accepted", "waiting", "").closed)
        assertEquals(false, PickMeRequestState(200, "pending", null, "").closed)
    }
}
