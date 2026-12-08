package tms.driver.pickme

import io.qameta.allure.Allure
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import tms.driver.backend.CreatedPickMe
import tms.driver.backend.PickMeApiException
import tms.driver.backend.PickMeConfig
import tms.driver.backend.PickMeRiderClient
import tms.driver.core.config.Credentials
import tms.driver.core.device.Adb
import tms.driver.core.driver.DriverSession
import tms.driver.flows.LoginFlow
import tms.driver.flows.pickme.RouteWalker
import tms.driver.screens.pickme.FixedRouteTripScreen
import tms.driver.screens.pickme.PickMeHomeScreen
import tms.driver.screens.pickme.PickMeTripStopList
import tms.driver.screens.pickme.StartTripPopup
import tms.driver.screens.trip.ConfirmShuttleDialog
import java.time.Duration

/** Shared steps of the Pick Me device tests. */
internal object PickMeTestSupport {
    /** "Pick Me Android Driver": reserved for a long-running stale-trip test, never logged in here. */
    const val RESERVED_DRIVER_PHONE = "9205313838"

    fun step(text: String) = Allure.step(text)

    /** The Pick Me driver's credentials; skips the test when they are not set. */
    fun driverCredentials(): Credentials {
        val c = Credentials.fromEnvironment("TMS_PICKME_DRIVER")
        assumeTrue(c != null, "TMS_PICKME_DRIVER_PHONE / TMS_PICKME_DRIVER_PASSCODE are not set, so this test is skipped")
        require(!c!!.phoneDigits().endsWith(RESERVED_DRIVER_PHONE)) {
            "Refusing to log in $RESERVED_DRIVER_PHONE: it is reserved for the 24-hour stale-trip test"
        }
        return c
    }

    /**
     * Before the app logs in (an API login signs it out): holds a free shuttle and puts the emulator at the route's origin.
     * Returns the shuttle's name and the walker for the route.
     */
    fun prepareTrip(backend: PickMeDriverBackend, route: PickMeConfig): Pair<String, RouteWalker> {
        val api = backend.login()
        val free = api.shuttles().firstOrNull { !it.assigned }
        assumeTrue(free != null, "No free AUTOFR shuttle on the server, so this test is skipped")
        assertTrue(api.pickShuttle(free!!.vin).ok, "pick-shuttle should hold ${free.name}")
        val walker = RouteWalker(Adb(DriverSession.config.udid), api.routeStops(route.routeId)).atOrigin()
        return free.name to walker
    }

    fun logInToHome(creds: Credentials): PickMeHomeScreen {
        LoginFlow(creds).loginToHome()
        return PickMeHomeScreen().waitUntilShown()
    }

    /** START TRIP on the route from Home (separate trip outside the buffer; skips on a take-over), confirms the shuttle. */
    fun startTrip(home: PickMeHomeScreen, route: PickMeConfig, shuttleName: String): PickMeTripStopList {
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
    fun requestPickup(rider: PickMeRiderClient, riders: Int = 1): CreatedPickMe = try {
        rider.create(riders)
    } catch (e: PickMeApiException) {
        assumeTrue(!e.message.orEmpty().contains("No more trips"), "The route takes no more Pick Me requests today: ${e.message}")
        throw e
    }

    /** Accepts from the in-trip stop list: ACCEPT, then ASSIGN TO SELF and CONFIRM in the sheet. */
    fun acceptInTrip(list: PickMeTripStopList, route: PickMeConfig, rider: PickMeRiderClient, request: CreatedPickMe) {
        assertNotNull(list.waitForPendingBox(route.stopName), "${route.stopName} should show the pending request")
        list.tapAccept(route.stopName).waitForRider(rider.riderName).tapAssignToSelf(rider.riderName).tapConfirm()
        expectStatus(rider, request, "accepted", "waiting")
    }

    /** Waits for the request to read [status] / [pickupState] on the server; fails if it does not. */
    fun expectStatus(rider: PickMeRiderClient, request: CreatedPickMe, status: String, pickupState: String? = null) {
        val state = rider.waitForStatus(request, status, pickupState)
        if (pickupState == null) assertEquals(status, state.status, "Server status of $request")
        else assertEquals(status to pickupState, state.status to state.pickupState, "Server state of $request")
    }

    fun waitUntil(timeout: Duration = Duration.ofSeconds(30), condition: () -> Boolean): Boolean {
        val end = System.nanoTime() + timeout.toNanos()
        while (System.nanoTime() < end) {
            if (condition()) return true
            Thread.sleep(1_000)
        }
        return false
    }
}
