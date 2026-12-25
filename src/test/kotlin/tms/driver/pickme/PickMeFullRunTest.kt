package tms.driver.pickme

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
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
import tms.driver.core.report.Artifacts
import tms.driver.flows.pickme.RouteWalker
import tms.driver.screens.pickme.FixedRouteTripScreen
import tms.driver.pickme.PickMeTestSupport.acceptInTrip
import tms.driver.pickme.PickMeTestSupport.expectStatus
import tms.driver.pickme.PickMeTestSupport.requestPickup
import tms.driver.pickme.PickMeTestSupport.step
import tms.driver.screens.pickme.PickMeArrivedScreen
import tms.driver.screens.shuttle.SelectShuttleScreen
import tms.driver.screens.pickme.PickMeHomeScreen
import tms.driver.screens.pickme.PickMeTripStopList
import tms.driver.screens.pickme.TripCompletedPopup
import java.time.Duration

/**
 * Whole Pick Me trips on app 2.0.8, driven round the route (plan PM-G01 to G03): requests from two riders, arrival at the
 * on-demand stop, pick-up and no-show, the rest of the stops, and the return to the origin, where the trip ends on its
 * own with "Trip completed. Great Job!" (ridership off).
 */
@Tag("pickme")
@Tag("device")
@ExtendWith(PickMeExtension::class, PickMeTripExtension::class, DriverExtension::class)
@DisplayName("Pick Me: whole trips to the end")
class PickMeFullRunTest {
    private lateinit var creds: Credentials
    private lateinit var walker: RouteWalker
    private lateinit var shuttleName: String

    @BeforeEach
    fun setUp(route: PickMeConfig, backend: PickMeDriverBackend) {
        creds = PickMeTestSupport.driverCredentials()
        PickMeTestSupport.assumeRidershipOff(backend)
        val (shuttle, w) = PickMeTestSupport.prepareTrip(backend, route)
        shuttleName = shuttle
        walker = w.follow(backend.login().routePath(route.routeId))
    }

    private fun startTrip(route: PickMeConfig): PickMeTripStopList =
        PickMeTestSupport.startTrip(PickMeTestSupport.logInToHome(creds), route, shuttleName)

    /**
     * Drives the rest of the loop along the route line, looking for "Trip completed" after every fix (it closes itself
     * after 8 s), and returns how far from the origin the shuttle was when it first showed; null if it never did.
     * Also fails if it showed while the shuttle was still more than [NEAR_ORIGIN_METRES] away.
     */
    private fun finishLoopAndExpectCompletion() {
        val popup = TripCompletedPopup()
        val origin = walker.stops.first().let { it.latitude to it.longitude }
        val last = walker.stops.last().let { it.latitude to it.longitude }
        var shownAt: Pair<Double, Double>? = null
        var driving = origin
        walker.onFix = { lat, lng ->
            driving = lat to lng
            if (shownAt == null && popup.appears(Duration.ofMillis(200))) {
                shownAt = lat to lng
                Artifacts(DriverSession.driver, DriverSession.config.artifactsDir.resolve("trip-completed")).screenshot("popup-" + System.currentTimeMillis())
            }
        }
        walker.driveTo(walker.stops.last().id)
        walker.returnToOrigin()
        walker.onFix = null
        val at = shownAt ?: driving.takeIf { popup.appears(Duration.ofSeconds(60)) }
        assertNotNull(at, "'Trip completed. Great Job!' by the time the shuttle is back at the origin")
        val toOrigin = RouteWalker.metres(at!!, origin).toInt()
        val toLast = RouteWalker.metres(at, last).toInt()
        println("Trip completed popup first seen with the shuttle $toOrigin m from the origin and $toLast m from the last stop, at $at")
        assertTrue(
            toOrigin <= NEAR_ORIGIN_METRES,
            "The trip ended while the shuttle was still $toOrigin m from the origin ($toLast m from the last stop ${walker.stops.last().name})",
        )
    }

    private companion object {
        const val NEAR_ORIGIN_METRES = 200
    }

    @Test
    @DisplayName("[PM-G01] Two riders: one picked up, one no-show, round the route; the trip ends itself at the origin")
    fun wholeTripTwoRiders(route: PickMeConfig, rider: PickMeRiderClient, second: SecondPickMeRider, backend: PickMeDriverBackend) {
        val list = startTrip(route)
        val first = requestPickup(rider)
        acceptInTrip(list, route, rider, first)
        val other = requestPickup(second.client)
        acceptInTrip(list, route, second.client, other)

        step("When the shuttle reaches ${route.stopName}, both riders are listed and marked")
        val arrived = PickMeTestSupport.arriveAtPickMeStop(list, walker, route)
        arrived.markPickedUp(rider.riderName).markNoShow(second.client.riderName)
        arrived.tapNextStop()
        expectStatus(rider, first, "accepted", "picked_up")
        expectStatus(second.client, other, "accepted", "no_show")

        step("And the shuttle finishes the loop, and the trip ends by itself at the origin")
        finishLoopAndExpectCompletion()

        step("Then the driver is on Home and no trip runs")
        PickMeHomeScreen().waitUntilShown(Duration.ofSeconds(30))
        assertEquals(0L, backend.login().runningRouteId(), "No trip left running on the server")
    }

    @Test
    @DisplayName("[PM-G02] No riders: the trip ends itself at the origin and the popup leaves on its own")
    fun emptyTripEndsAtOrigin(route: PickMeConfig, backend: PickMeDriverBackend) {
        startTrip(route)
        finishLoopAndExpectCompletion()
        TripCompletedPopup().waitUntilGone(Duration.ofSeconds(20))
        PickMeHomeScreen().waitUntilShown(Duration.ofSeconds(30))
        assertEquals(0L, backend.login().runningRouteId(), "No trip left running on the server")
    }

    @Test
    @DisplayName("[PM-G04] A new trip started right after a finished loop keeps running while the shuttle waits at the origin")
    fun newTripAfterLoopStaysOpen(route: PickMeConfig, backend: PickMeDriverBackend) {
        startTrip(route)
        walker.driveTo(walker.stops.last().id)
        walker.returnToOrigin()
        val home = PickMeHomeScreen().waitUntilShown(Duration.ofSeconds(90))

        step("When the driver picks the shuttle again, starts the next trip and waits at the origin")
        // The 22 Dec build keeps the shuttle selected after a trip ends; older builds released it and showed "Select Shuttle".
        if (DriverSession.driver.findElements(org.openqa.selenium.By.xpath("//*[@text='Select Shuttle']")).isNotEmpty()) {
            home.tapSelectShuttle()
            val shuttles = SelectShuttleScreen().waitUntilShown()
            if (shuttleName !in shuttles.rowNames()) shuttles.openSearch().search(shuttleName)
            shuttles.tapRow(shuttleName)
            runCatching { DriverSession.driver.hideKeyboard() } // the search keyboard covers CONFIRM
            shuttles.confirm()
            home.waitUntilShown()
        }
        PickMeTestSupport.startTrip(home, route, shuttleName)

        step("Then the trip is not ended by the app")
        assertFalse(TripCompletedPopup().appears(Duration.ofSeconds(90)), "'Trip completed' on a trip that has not moved")
        assertTrue(FixedRouteTripScreen().waitUntilShown().isRunning(), "COMPLETE TRIP should still be offered")
        assertEquals(route.routeId, backend.login().runningRouteId(), "The new trip should still be running")
    }

    @Test
    @DisplayName("[PM-G03] An accepted rider never marked: reaching the origin must not complete the trip")
    fun unmarkedRiderKeepsTripOpen(route: PickMeConfig, rider: PickMeRiderClient, backend: PickMeDriverBackend) {
        val list = startTrip(route)
        val request = requestPickup(rider)
        acceptInTrip(list, route, rider, request)

        step("When the driver leaves Pick Me Arrived without marking the rider and drives the whole loop")
        PickMeTestSupport.arriveAtPickMeStop(list, walker, route).tapBack().goBack()
        walker.driveTo(walker.stops.last().id)
        walker.returnToOrigin()

        step("Then no 'Trip completed' popup shows and the trip stays open with the rider still waiting")
        assertFalse(TripCompletedPopup().appears(Duration.ofSeconds(30)), "The trip must not complete with an unmarked rider")
        assertTrue(FixedRouteTripScreen().waitUntilShown().isRunning(), "COMPLETE TRIP should still be offered")
        assertEquals("on_trip", rider.read(request).pickupState)
        assertEquals(route.routeId, backend.login().runningRouteId(), "The trip should still be running")
    }
}
