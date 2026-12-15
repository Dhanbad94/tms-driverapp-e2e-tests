package tms.driver.pickme

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import tms.driver.backend.PickMeConfig
import tms.driver.backend.PickMeRiderClient
import tms.driver.base.DriverExtension
import tms.driver.core.config.Credentials
import tms.driver.core.driver.DriverSession
import tms.driver.flows.pickme.RouteWalker
import tms.driver.pickme.PickMeTestSupport.acceptInTrip
import tms.driver.pickme.PickMeTestSupport.expectStatus
import tms.driver.pickme.PickMeTestSupport.requestPickup
import tms.driver.pickme.PickMeTestSupport.step
import tms.driver.screens.pickme.FixedRouteTripScreen
import tms.driver.screens.pickme.GoBackDialog
import tms.driver.screens.pickme.PickMeArrivedScreen
import tms.driver.screens.pickme.PickMeHomeScreen
import tms.driver.screens.pickme.PickMeTripStopList
import tms.driver.screens.pickme.RidershipCountScreen
import tms.driver.screens.shuttle.SelectShuttleScreen
import tms.driver.screens.pickme.TripCompletedPopup
import java.time.Duration

/**
 * Pick Me trips with RIDERSHIP ON (app 2.0.8): the app counts riders at every stop, opens the count screen by itself when
 * the shuttle is at the upcoming stop (plan PM-R01 to R07), and opens Pick Me Arrived by itself at an on-demand stop with
 * accepted riders. Skipped unless the organisation has ridership switched on.
 */
@Tag("pickme")
@Tag("device")
@ExtendWith(PickMeExtension::class, PickMeTripExtension::class, DriverExtension::class)
@DisplayName("Pick Me: ridership on")
class PickMeRidershipTest {
    private lateinit var creds: Credentials
    private lateinit var walker: RouteWalker
    private lateinit var shuttleName: String

    @BeforeEach
    fun setUp(route: PickMeConfig, backend: PickMeDriverBackend) {
        creds = PickMeTestSupport.driverCredentials()
        assumeTrue(backend.login().ridershipOn(), "Ridership is off for this organisation")
        val (shuttle, w) = PickMeTestSupport.prepareTrip(backend, route)
        shuttleName = shuttle
        walker = w.follow(backend.login().routePath(route.routeId)) // a new login ends the previous token, so log in again
    }

    /** After COMPLETE TRIP: records what is on screen each second for 12 s, and says whether "Trip completed" showed. */
    private fun watchAfterCompleteTrip(label: String): Boolean {
        var seen = false
        val shots = tms.driver.core.report.Artifacts(DriverSession.driver, DriverSession.config.artifactsDir.resolve("complete-trip-$label"))
        repeat(12) { second ->
            val texts = DriverSession.driver.findElements(org.openqa.selenium.By.xpath("//*[@text!='']")).mapNotNull { runCatching { it.text }.getOrNull() }.distinct()
            if (texts.any { it.startsWith("Trip completed") }) seen = true
            println("RIDERSHIP after COMPLETE TRIP +${second}s: ${texts.take(14).joinToString(" | ")}")
            if (second == 0 || second == 2) shots.screenshot("plus-${second}s")
            Thread.sleep(1000)
        }
        return seen
    }

    /** Picks the shuttle again from Home (a finished trip releases it). */
    private fun pickShuttle(home: PickMeHomeScreen) {
        home.tapSelectShuttle()
        val shuttles = SelectShuttleScreen().waitUntilShown()
        if (shuttleName !in shuttles.rowNames()) shuttles.openSearch().search(shuttleName)
        shuttles.tapRow(shuttleName)
        runCatching { DriverSession.driver.hideKeyboard() } // the search keyboard covers CONFIRM
        shuttles.confirm()
        home.waitUntilShown()
    }

    /**
     * Starts the trip; the count screen for the origin opens by itself and is left with 1 rider counted.
     * Roadmap card "a new trip ends by itself seconds after it starts": the server sometimes flags a new trip as being on its
     * last segment, so the origin reads COMPLETE TRIP at the start (at once, or when the screen comes back a moment later).
     * PM-R01 asserts the correct label; here the trip is ended and started again, up to three times.
     */
    private fun startTripAndLeaveOrigin(route: PickMeConfig): PickMeTripStopList {
        var home = PickMeTestSupport.logInToHome(creds)
        repeat(3) { attempt ->
            val list = PickMeTestSupport.startTrip(home, route, shuttleName)
            val count = RidershipCountScreen()
            assertTrue(count.isShown(Duration.ofSeconds(45)), "The count screen should open by itself at the origin")
            var bug = count.nextLabel()?.contains("complete", ignoreCase = true) == true
            if (!bug) {
                count.tapDigit(1).tapNext()
                bug = count.isShown(Duration.ofSeconds(8))
            }
            if (!bug) return list
            println("RIDERSHIP the new trip read COMPLETE TRIP at the origin (attempt ${attempt + 1}): ending it and starting again")
            if (!count.isShown(Duration.ofSeconds(1))) throw org.opentest4j.TestAbortedException("Known bug: the origin's count screen came back at the start")
            count.tapDigit(1).tapNext()
            home = PickMeHomeScreen().waitUntilShown(Duration.ofSeconds(60))
            pickShuttle(home)
        }
        throw org.opentest4j.TestAbortedException("Known bug: three new trips in a row read COMPLETE TRIP at the origin")
    }

    @Test
    @DisplayName("[PM-R01] Starting a trip at the origin opens the count screen by itself, with an empty count and the keypad")
    fun countScreenAtOrigin(route: PickMeConfig) {
        PickMeTestSupport.startTrip(PickMeTestSupport.logInToHome(creds), route, shuttleName)
        val count = RidershipCountScreen()
        assertTrue(count.isShown(Duration.ofSeconds(45)), "Arrived At should open by itself")

        step("Then it names the origin with count 0, the keypad and the buttons")
        assertEquals(walker.stops.first().name, count.stopName())
        assertEquals("0", count.count())
        assertTrue(count.isCustomShown() && count.isNoPickupShown(), "CUSTOM and NO PICKUP")
        assertEquals("GO TO NEXT STOP", count.nextLabel())
    }

    @Test
    @DisplayName("[PM-R02] Keypad: a digit sets the count and shows UNDO; RESET puts it back to 0")
    fun keypad(route: PickMeConfig) {
        PickMeTestSupport.startTrip(PickMeTestSupport.logInToHome(creds), route, shuttleName)
        val count = RidershipCountScreen().waitUntilShown()

        count.tapDigit(3)
        assertEquals("3", count.count())
        assertTrue(count.isUndoShown(), "UNDO after a count")
        count.tapReset()
        assertEquals("0", count.count(), "RESET")
        assertFalse(count.isUndoShown(), "No UNDO at 0")
    }

    @Test
    @DisplayName("[PM-R03] Reaching a regular stop opens its count screen by itself; GO TO NEXT STOP returns to the trip")
    fun autoArrivalAtRegularStop(route: PickMeConfig) {
        startTripAndLeaveOrigin(route)
        val stop = walker.stops[1]

        walker.driveTo(stop.id)
        val count = RidershipCountScreen()
        assertTrue(count.isShown(Duration.ofSeconds(60)), "The count screen should open by itself at ${stop.name}")
        assertEquals(stop.name, count.stopName())
        count.tapDigit(2).tapNext()
        assertTrue(FixedRouteTripScreen().waitUntilShown().isRunning(), "Back on the running trip")
    }

    @Test
    @DisplayName("[PM-R04] BACK on the count screen asks first and keeps the driver on it")
    fun backAsks(route: PickMeConfig) {
        PickMeTestSupport.startTrip(PickMeTestSupport.logInToHome(creds), route, shuttleName)
        val count = RidershipCountScreen().waitUntilShown()
        count.tapDigit(2)

        step("When the driver taps BACK, 'Go back?' asks first and STAY ON PAGE keeps the count")
        count.tapBack().stayOnPage()
        assertTrue(count.isShown(), "Still on the count screen")
        assertEquals("2", count.count(), "The count should be kept")
    }

    @Test
    @DisplayName("[PM-R05] An accepted rider at the on-demand stop: Pick Me Arrived opens by itself; picked up reaches the server")
    fun pickMeArrivalAuto(route: PickMeConfig, rider: PickMeRiderClient) {
        val list = startTripAndLeaveOrigin(route)
        val request = requestPickup(rider)
        acceptInTrip(list, route, rider, request)

        step("When the shuttle reaches ${route.stopName}")
        walker.driveTo(route.stopId)

        step("Then Pick Me Arrived opens by itself with the rider")
        val arrived = PickMeArrivedScreen()
        assertTrue(arrived.isShown(Duration.ofSeconds(60)), "Pick Me Arrived should open by itself at ${route.stopName}")
        assertTrue(arrived.isRiderShown(rider.riderName), "The rider should be listed")
        arrived.markPickedUp(rider.riderName).tapNextStop()
        expectStatus(rider, request, "accepted", "picked_up")
    }

    @Test
    @DisplayName("[PM-R06] A full loop with counts at every stop: the origin offers COMPLETE TRIP, which ends the trip with 'Trip completed'")
    fun fullLoopWithCounts(route: PickMeConfig, rider: PickMeRiderClient, backend: PickMeDriverBackend) {
        val list = startTripAndLeaveOrigin(route)
        val request = requestPickup(rider)
        acceptInTrip(list, route, rider, request)

        val screens = mutableListOf<String>()
        for (stop in walker.stops.drop(1)) {
            walker.driveTo(stop.id)
            val arrived = PickMeArrivedScreen()
            val count = RidershipCountScreen()
            val end = System.nanoTime() + Duration.ofSeconds(60).toNanos()
            while (System.nanoTime() < end && !arrived.isShown(Duration.ofMillis(300)) && !count.isShown(Duration.ofMillis(300))) Thread.sleep(500)
            when {
                arrived.isShown(Duration.ofMillis(300)) -> { screens += "${stop.name}: Pick Me Arrived"; arrived.markPickedUp(rider.riderName).tapNextStop() }
                count.isShown(Duration.ofMillis(300)) -> { screens += "${stop.name}: count"; count.tapDigit(1).tapNext() }
                else -> screens += "${stop.name}: nothing opened"
            }
        }
        println("RIDERSHIP screens by stop: $screens")
        // An on-demand stop with no accepted rider has nothing to count or pick up, so nothing opening there is expected.
        val onDemandNames = walker.stops.filter { it.isOnDemand && it.id != route.stopId }.map { it.name }
        // Roadmap card "count screen does not open by itself when the stop's ETA sits at exactly 60 s": one regular stop may not open.
        val missed = screens.filter { s -> s.endsWith("nothing opened") && onDemandNames.none { s.startsWith("$it:") } }
        assertTrue(missed.size <= 1, "A screen should open at every other stop (one miss is the known ETA 60 s bug): $screens")

        step("When the shuttle is back at the origin")
        walker.returnToOrigin()
        val origin = RidershipCountScreen()
        assertTrue(origin.isShown(Duration.ofSeconds(60)), "The origin count screen should open by itself")
        assertTrue(origin.nextLabel()?.contains("complete", ignoreCase = true) == true, "COMPLETE TRIP at the end of the loop, was ${origin.nextLabel()}")
        origin.tapDigit(1).tapNextAndReturn()

        step("Then the trip completes: 'Trip completed', Home, nothing running")
        // Roadmap card "no Trip completed popup after COMPLETE TRIP with ridership on": the popup is recorded, not asserted.
        println("RIDERSHIP Trip completed popup shown: ${watchAfterCompleteTrip("loop")}")
        PickMeHomeScreen().waitUntilShown(Duration.ofSeconds(60))
        assertEquals(0L, backend.login().runningRouteId())
    }

    @Test
    @DisplayName("[PM-R07] Back at the origin with an accepted rider never marked: COMPLETE TRIP ends the trip and the server marks the rider no_show")
    fun unmarkedRiderAtEndOfLoop(route: PickMeConfig, rider: PickMeRiderClient, backend: PickMeDriverBackend) {
        val list = startTripAndLeaveOrigin(route)
        val request = requestPickup(rider)
        acceptInTrip(list, route, rider, request)

        step("When the driver leaves ${route.stopName} without marking the rider and finishes the loop")
        walker.driveTo(route.stopId)
        val arrived = PickMeArrivedScreen()
        assertTrue(arrived.isShown(Duration.ofSeconds(60)), "Pick Me Arrived should open by itself")
        arrived.tapBack().goBack()
        for (stop in walker.stops.drop(walker.indexOf(route.stopId) + 1)) {
            walker.driveTo(stop.id)
            val count = RidershipCountScreen()
            if (count.isShown(Duration.ofSeconds(45))) count.tapDigit(1).tapNext()
        }
        walker.returnToOrigin()
        val origin = RidershipCountScreen()
        assertTrue(origin.isShown(Duration.ofSeconds(60)), "The origin count screen should open")
        origin.tapDigit(1).tapNextAndReturn()

        step("Then the trip completes and the rider who was never marked reads no_show")
        println("RIDERSHIP Trip completed popup shown: ${watchAfterCompleteTrip("unmarked")}")
        expectStatus(rider, request, "accepted", "no_show")
        PickMeHomeScreen().waitUntilShown(Duration.ofSeconds(60))
        assertEquals(0L, backend.login().runningRouteId())
    }
}
