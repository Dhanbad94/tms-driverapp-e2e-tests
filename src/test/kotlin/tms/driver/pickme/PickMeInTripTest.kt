package tms.driver.pickme

import io.qameta.allure.Allure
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
import tms.driver.backend.CreatedPickMe
import tms.driver.backend.PickMeConfig
import tms.driver.backend.PickMeRiderClient
import tms.driver.base.DriverExtension
import tms.driver.core.config.Credentials
import tms.driver.core.device.Adb
import tms.driver.core.driver.DriverSession
import tms.driver.core.wait.Toasts
import tms.driver.flows.LoginFlow
import tms.driver.flows.pickme.RouteWalker
import tms.driver.screens.pickme.FixedRouteTripScreen
import tms.driver.screens.pickme.PickMeArrivedScreen
import tms.driver.screens.pickme.PickMeHomeScreen
import tms.driver.screens.pickme.PickMeTripStopList
import tms.driver.screens.pickme.StartTripPopup
import tms.driver.screens.trip.ConfirmShuttleDialog
import java.time.Duration

/**
 * Pick Me during a running Fixed Route trip (plan PM-B01 to B08), driver app v2.0.7 build of 4 Dec.
 *
 * Each test holds a free AUTOFR shuttle (driver API), puts the emulator at the route's origin, logs in, starts a trip on the
 * Pick Me route, then has a rider ask for a pickup at the on-demand stop. To reach that stop, [RouteWalker] drives the
 * emulator stop by stop; the server's driver board then makes it the upcoming stop.
 *
 * [PickMeTripExtension] (listed first) ends the trip afterwards, marking any rider still unmarked as no-show, and releases
 * the shuttle; [PickMeExtension] cancels the requests. Server checks run through the rider API (no driver login needed),
 * except where the trip state is read at the very end.
 *
 * Rider requests are refused after the route's last trip of the day ("No more trips on this route today"), so these tests
 * skip then. Route 2499's last trip is at 10:00 PM IST and its first at 06:00 AM IST.
 */
@Tag("pickme")
@Tag("device")
@ExtendWith(PickMeTripExtension::class, DriverExtension::class, PickMeExtension::class)
@DisplayName("Pick Me: requests during a trip")
class PickMeInTripTest {
    private lateinit var creds: Credentials
    private lateinit var walker: RouteWalker

    @BeforeEach
    fun setUp(route: PickMeConfig, backend: PickMeDriverBackend) {
        val c = Credentials.fromEnvironment("TMS_PICKME_DRIVER")
        assumeTrue(c != null, "TMS_PICKME_DRIVER_PHONE / TMS_PICKME_DRIVER_PASSCODE are not set, so this test is skipped")
        require(!c!!.phoneDigits().endsWith(RESERVED_DRIVER_PHONE)) {
            "Refusing to log in $RESERVED_DRIVER_PHONE: it is reserved for the 24-hour stale-trip test"
        }
        creds = c
        // Before the app logs in: an API login signs the app out.
        val api = backend.login()
        val free = api.shuttles().firstOrNull { !it.assigned }
        assumeTrue(free != null, "No free AUTOFR shuttle on the server, so this test is skipped")
        assertTrue(api.pickShuttle(free!!.vin).ok, "pick-shuttle should hold ${free.name}")
        shuttleName = free.name
        walker = RouteWalker(Adb(DriverSession.config.udid), api.routeStops(route.routeId)).atOrigin()
    }

    private lateinit var shuttleName: String

    private fun step(text: String) = Allure.step(text)

    /** Logs in and starts a trip on the Pick Me route (separate trip when outside the schedule's buffer). */
    private fun startTrip(route: PickMeConfig): PickMeTripStopList {
        LoginFlow(creds).loginToHome()
        val home = PickMeHomeScreen().waitUntilShown()
        home.tapStartTrip(route.routeName)
        val popup = StartTripPopup()
        when (popup.titleOrNull()) {
            StartTripPopup.TAKE_OVER_TITLE -> { popup.dismiss(); assumeTrue(false, "The next trip belongs to another driver; not taking it over") }
            StartTripPopup.SEPARATE_TITLE -> popup.startSeparateTrip()
        }
        val confirm = ConfirmShuttleDialog().waitUntilShown()
        assertTrue(confirm.messageText().contains(shuttleName), "Confirm Shuttle should name $shuttleName")
        confirm.confirm()
        FixedRouteTripScreen().waitUntilShown().waitUntilRunning(Duration.ofSeconds(90))
        return PickMeTripStopList()
    }

    /** A rider asks for a pickup at the on-demand stop; skips when the route takes no more requests today. */
    private fun requestPickup(rider: PickMeRiderClient): CreatedPickMe = try {
        rider.create()
    } catch (e: tms.driver.backend.PickMeApiException) {
        assumeTrue(!e.message.orEmpty().contains("No more trips"), "The route takes no more Pick Me requests today: ${e.message}")
        throw e
    }

    /** Accepts the rider's request from the stop list: ACCEPT, then ASSIGN TO SELF and CONFIRM in the sheet. */
    private fun accept(list: PickMeTripStopList, route: PickMeConfig, rider: PickMeRiderClient, request: CreatedPickMe) {
        assertNotNull(list.waitForPendingBox(route.stopName), "${route.stopName} should show the pending request")
        val sheet = list.tapAccept(route.stopName).waitForRider(rider.riderName)
        sheet.tapAssignToSelf(rider.riderName).tapConfirm()
        expectStatus(rider, request, "accepted", "waiting")
    }

    /** Drives to the on-demand stop and opens Pick Me Arrived from the map's upcoming-stop card. */
    private fun arriveAtPickMeStop(list: PickMeTripStopList, route: PickMeConfig): PickMeArrivedScreen {
        walker.driveTo(route.stopId)
        list.openMap()
        assertTrue(list.isArriveShown(Duration.ofSeconds(60)), "The map card should offer arrival at ${route.stopName}")
        return list.tapArrive()
    }

    @Test
    @DisplayName("[PM-B01] A request on the running trip's route shows on the stop; ACCEPT opens the sheet without Move to Queue")
    fun requestDuringTrip(route: PickMeConfig, rider: PickMeRiderClient) {
        step("Given the driver is running a trip on ${route.routeName}")
        val list = startTrip(route)

        step("When a rider asks for a pickup at ${route.stopName}")
        requestPickup(rider)

        step("Then the stop shows '1 On-Demand Request' with ACCEPT and the rider's chip")
        val box = list.waitForPendingBox(route.stopName)
        assertEquals("1 On-Demand Request", box)
        assertTrue(list.isRiderChipShown(rider.riderName, Duration.ofSeconds(5)), "The rider's chip should show under the stop")

        step("And ACCEPT opens the sheet with REJECT and ASSIGN TO SELF, and no Move Request to Queue")
        val sheet = list.tapAccept(route.stopName).waitForRider(rider.riderName)
        assertTrue(sheet.isRejectShown(rider.riderName), "REJECT")
        assertTrue(sheet.isAssignToSelfShown(rider.riderName), "ASSIGN TO SELF")
        assertFalse(sheet.isMoveToQueueShown(rider.riderName), "Move Request to Queue is hidden during a trip")
        sheet.close()
    }

    @Test
    @DisplayName("[PM-B02] Accepting in the trip puts the rider on the on-demand stop and the server reads accepted")
    fun acceptDuringTrip(route: PickMeConfig, rider: PickMeRiderClient) {
        val list = startTrip(route)
        val request = requestPickup(rider)

        step("When the driver accepts the request from ${route.stopName}")
        accept(list, route, rider, request)

        step("Then the pending box goes and the rider stays as an accepted chip on the stop")
        assertTrue(waitUntil { !list.isPendingBoxShown(route.stopName) }, "The pending box should go")
        assertTrue(list.waitForRiderChip(rider.riderName), "The accepted rider's chip should stay on ${route.stopName}")

        step("And the server reads accepted, waiting for pickup")
        assertEquals("waiting", rider.read(request).pickupState)
    }

    @Test
    @DisplayName("[PM-B03] Reaching the on-demand stop offers arrival, which opens Pick Me Arrived with the rider")
    fun arriveAtStop(route: PickMeConfig, rider: PickMeRiderClient) {
        val list = startTrip(route)
        val request = requestPickup(rider)
        accept(list, route, rider, request)

        step("When the shuttle drives to ${route.stopName}")
        walker.driveTo(route.stopId)
        list.openMap()

        step("Then the map card shows ${route.stopName} as upcoming with an arrival button")
        assertTrue(list.waitForUpcomingStop(route.stopName), "Upcoming stop should be ${route.stopName}, was ${list.upcomingStopName()}")
        assertTrue(list.isArriveShown(Duration.ofSeconds(30)), "I've Arrived / Confirm Arrival")

        step("And it opens Pick Me Arrived listing the rider, with GO TO NEXT STOP off until the rider is marked")
        val arrived = list.tapArrive()
        assertTrue(arrived.isRiderShown(rider.riderName), "Pick Me Arrived should list ${rider.riderName}")
        assertFalse(arrived.isNextStopEnabled(), "GO TO NEXT STOP should wait for a mark")
    }

    @Test
    @DisplayName("[PM-B04] PICKED UP then GO TO NEXT STOP: the server reads picked_up and the trip goes on")
    fun pickedUp(route: PickMeConfig, rider: PickMeRiderClient) {
        val list = startTrip(route)
        val request = requestPickup(rider)
        accept(list, route, rider, request)
        val arrived = arriveAtPickMeStop(list, route)

        step("When the driver marks the rider PICKED UP and taps GO TO NEXT STOP")
        arrived.markPickedUp(rider.riderName)
        assertTrue(arrived.isNextStopEnabled(), "GO TO NEXT STOP should be on once the rider is marked")
        arrived.tapNextStop()

        step("Then the server reads picked_up and the trip screen is back with COMPLETE TRIP")
        expectStatus(rider, request, "accepted", "picked_up")
        assertTrue(FixedRouteTripScreen().waitUntilShown().isRunning(), "The trip should go on")
    }

    @Test
    @DisplayName("[PM-B05] NO SHOW: the server reads no_show")
    fun noShow(route: PickMeConfig, rider: PickMeRiderClient) {
        val list = startTrip(route)
        val request = requestPickup(rider)
        accept(list, route, rider, request)
        val arrived = arriveAtPickMeStop(list, route)

        step("When the driver marks the rider NO SHOW and goes on")
        arrived.markNoShow(rider.riderName).tapNextStop()

        step("Then the server reads no_show")
        expectStatus(rider, request, "accepted", "no_show")
    }

    @Test
    @DisplayName("[PM-B06] BACK on Pick Me Arrived asks first and drops the mark")
    fun backDropsMarks(route: PickMeConfig, rider: PickMeRiderClient) {
        val list = startTrip(route)
        val request = requestPickup(rider)
        accept(list, route, rider, request)
        val arrived = arriveAtPickMeStop(list, route)

        step("When the driver marks the rider PICKED UP, then BACK and GO BACK")
        arrived.markPickedUp(rider.riderName)
        arrived.tapBack().goBack()

        step("Then the trip screen is back and the rider is still waiting on the server")
        assertTrue(FixedRouteTripScreen().waitUntilShown().isRunning(), "Trip screen")
        assertEquals("waiting", rider.read(request).pickupState, "The mark should not have been sent")
    }

    @Test
    @DisplayName("[PM-B07] COMPLETE TRIP with an accepted rider unmarked is refused with the server's message")
    fun endTripRefusedWhileRiderUnmarked(route: PickMeConfig, rider: PickMeRiderClient, backend: PickMeDriverBackend) {
        val list = startTrip(route)
        val request = requestPickup(rider)
        accept(list, route, rider, request)

        step("When the driver taps COMPLETE TRIP and confirms")
        val trip = FixedRouteTripScreen()
        val dialog = trip.tapEndTrip()
        Toasts.mark(DriverSession.driver)
        dialog.confirm()

        step("Then the app shows the server's refusal and stays on the running trip")
        val message = Toasts.read(DriverSession.driver, Duration.ofSeconds(20))
        Allure.addAttachment("End trip message", message ?: "(no toast)")
        assertNotNull(message, "The server's message should be shown")
        assertTrue(trip.waitUntilRunning(Duration.ofSeconds(20)).isRunning(), "The trip screen should still show COMPLETE TRIP")

        step("And the trip is still running on the server, with the rider still waiting")
        assertEquals("waiting", rider.read(request).pickupState)
        assertEquals(route.routeId, backend.login().runningRouteId(), "dashboard should still show the trip")
    }

    @Test
    @DisplayName("[PM-B08] After marking the rider, COMPLETE TRIP ends the trip and returns to Home")
    fun endTripAfterMarking(route: PickMeConfig, rider: PickMeRiderClient, backend: PickMeDriverBackend) {
        val list = startTrip(route)
        val request = requestPickup(rider)
        accept(list, route, rider, request)
        arriveAtPickMeStop(list, route).markPickedUp(rider.riderName).tapNextStop()
        expectStatus(rider, request, "accepted", "picked_up")

        step("When the driver taps COMPLETE TRIP and confirms")
        FixedRouteTripScreen().waitUntilShown().tapEndTrip().confirm()

        step("Then they are back on Home and the server has no trip running")
        PickMeHomeScreen().waitUntilShown(Duration.ofSeconds(60))
        assertTrue(rider.read(request).closed, "The request should be closed")
        assertEquals(0L, backend.login().runningRouteId(), "dashboard should show no trip")
    }

    /** Waits for the request to read [status] / [pickupState] on the server and fails if it does not. */
    private fun expectStatus(rider: PickMeRiderClient, request: CreatedPickMe, status: String, pickupState: String) {
        val state = rider.waitForStatus(request, status, pickupState)
        assertEquals(status to pickupState, state.status to state.pickupState, "Server state of ${request}")
    }

    private fun waitUntil(timeout: Duration = Duration.ofSeconds(30), condition: () -> Boolean): Boolean {
        val end = System.nanoTime() + timeout.toNanos()
        while (System.nanoTime() < end) {
            if (condition()) return true
            Thread.sleep(1_000)
        }
        return false
    }

    private companion object {
        const val RESERVED_DRIVER_PHONE = "9205313838"
    }
}
