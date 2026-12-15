package tms.driver.explore

import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.openqa.selenium.By
import tms.driver.backend.PickMeConfig
import tms.driver.backend.PickMeRiderClient
import tms.driver.base.DriverExtension
import tms.driver.core.config.Credentials
import tms.driver.core.device.Adb
import tms.driver.core.driver.DriverSession
import tms.driver.core.report.Artifacts
import tms.driver.flows.LoginFlow
import tms.driver.pickme.PickMeDriverBackend
import tms.driver.pickme.PickMeExtension
import tms.driver.pickme.PickMeTripExtension
import tms.driver.screens.Ids
import tms.driver.screens.pickme.PickMeHomeScreen

/**
 * Developer tool (tag "explore"): a Pick Me request during a running trip. Starts a trip on the Pick Me route, creates a
 * request at the on-demand stop, accepts it from the stop list, then moves the emulator stop by stop and records the stop
 * list at each one, up to the Pick Me Arrived screen. The extensions end the trip, mark the rider no-show and cancel the
 * request afterwards. Nothing is asserted.
 */
@Tag("explore")
@Tag("device")
@ExtendWith(PickMeTripExtension::class, DriverExtension::class, PickMeExtension::class)
@DisplayName("Explore: Pick Me during a trip")
class ExplorePickMeInTripTest {
    private val d get() = DriverSession.driver
    private val shots by lazy { Artifacts(d, DriverSession.config.artifactsDir.resolve("ExplorePickMeInTrip")) }
    private val adb by lazy { Adb(DriverSession.config.udid) }

    private fun byText(t: String): By = By.xpath("//*[@text='$t']")
    private fun tap(by: By): Boolean = runCatching { d.findElement(by).click(); true }.getOrDefault(false)
    private fun shown(by: By): Boolean = d.findElements(by).any { runCatching { it.isDisplayed }.getOrDefault(false) }

    private fun snap(label: String, waitMs: Long = 2_500) {
        Thread.sleep(waitMs)
        shots.screenshot(label); shots.pageSource(label)
        val texts = d.findElements(By.xpath("//*[@text!='']")).mapNotNull { runCatching { it.text }.getOrNull() }.filter { it.isNotBlank() }
        println("EXPLORE [$label] ${texts.joinToString(" | ").take(1500)}")
    }

    @Test
    @DisplayName("[EXPLORE-PM-INTRIP] Accept a request in a trip and drive to its stop")
    fun capture(route: PickMeConfig, rider: PickMeRiderClient, backend: PickMeDriverBackend) {
        val creds = Credentials.fromEnvironment("TMS_PICKME_DRIVER"); assumeTrue(creds != null)
        require(!creds!!.phoneDigits().endsWith("9205313838"))

        val api = backend.login()
        val stops = api.routeStops(route.routeId)
        println("EXPLORE stops ${stops.map { "${it.id}:${it.name}${if (it.isOnDemand) "(OD)" else ""}" }}")
        val shuttle = api.shuttles().first { !it.assigned }
        check(api.pickShuttle(shuttle.vin).ok)
        val origin = stops.first()
        adb.setEmulatorLocation(origin.latitude, origin.longitude)

        LoginFlow(creds).loginToHome()
        val home = PickMeHomeScreen().waitUntilShown()
        home.tapStartTrip(route.routeName)
        Thread.sleep(2_000)
        if (!tap(byText("START ANYWAY"))) tap(byText("START TRIP"))
        Thread.sleep(2_000)
        tap(Ids.by("btn_positive_vert")) // Confirm Shuttle
        repeat(20) { if (!shown(Ids.by("end_btn"))) Thread.sleep(3_000) }
        snap("01-trip-started")

        rider.create()
        snap("02-request-created", 12_000)

        if (tap(byText("ACCEPT"))) {
            snap("03-after-accept-in-list")
            if (shown(byText("ACCEPT"))) { tap(byText("ACCEPT")); snap("04-after-accept-in-sheet") }
            if (shown(byText("CONFIRM"))) { tap(byText("CONFIRM")); snap("05-after-confirm", 4_000) }
        }

        val od = stops.indexOfFirst { it.id == route.stopId }
        var prev = origin
        for (i in 1..od) {
            val stop = stops[i]
            for (k in 1..6) {
                val f = k / 6.0
                adb.setEmulatorLocation(prev.latitude + (stop.latitude - prev.latitude) * f, prev.longitude + (stop.longitude - prev.longitude) * f)
                Thread.sleep(4_000)
            }
            snap("10-at-stop-$i-${stop.name.take(12)}", 15_000)
            prev = stop
        }
        snap("20-at-od-stop", 15_000)
        if (tap(byText("Confirm Arrival")) || tap(byText("I've Arrived"))) snap("21-pick-me-arrived", 5_000)
    }
}
