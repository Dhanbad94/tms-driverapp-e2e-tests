package tms.driver.pickme

import io.qameta.allure.Allure
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import tms.driver.backend.CreatedPickMe
import tms.driver.backend.PickMeApiException
import tms.driver.backend.PickMeConfig
import tms.driver.backend.PickMeDriverClient
import tms.driver.backend.PickMeRiderClient
import tms.driver.core.config.Credentials
import tms.driver.core.device.Adb
import org.openqa.selenium.By
import tms.driver.screens.Ids
import tms.driver.core.driver.DriverSession
import tms.driver.flows.LoginFlow
import tms.driver.flows.pickme.RouteWalker
import tms.driver.screens.pickme.FixedRouteTripScreen
import tms.driver.screens.pickme.PickMeHomeScreen
import tms.driver.screens.pickme.PickMeArrivedScreen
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
     * Shuttles the tests never take, comma separated, matched ignoring spaces and case (env `TMS_PICKME_SHUTTLE_EXCLUDE`).
     * Default: Digital Shuttle -3 and -4, which the team uses for manual testing (agreed 21 Dec 2026).
     */
    private val excludedShuttles: Set<String> =
        (System.getenv("TMS_PICKME_SHUTTLE_EXCLUDE") ?: "Digital Shuttle -3,Digital Shuttle- 4").split(",").map { it.filter { c -> !c.isWhitespace() }.lowercase() }.toSet()

    /** The first free shuttle that is not reserved for manual testing. */
    fun freeShuttle(api: PickMeDriverClient) =
        api.shuttles().firstOrNull { !it.assigned && it.name.filter { c -> !c.isWhitespace() }.lowercase() !in excludedShuttles }

    /**
     * Before the app logs in (an API login signs it out): holds a free shuttle and puts the emulator at the route's origin.
     * Returns the shuttle's name and the walker for the route.
     */
    /**
     * The trip stop list tests (ridership OFF) cannot run while the organisation has ridership ON: the app then opens the rider-count
     * screens instead of the stop list. Skips with the reason, the way the ridership-ON classes skip when it is off.
     */
    fun assumeRidershipOff(backend: PickMeDriverBackend) =
        assumeTrue(!backend.login().ridershipOn(), "Ridership is on for this organisation; this test needs it off (trip stop list)")

    fun prepareTrip(backend: PickMeDriverBackend, route: PickMeConfig): Pair<String, RouteWalker> {
        val api = backend.login()
        val free = freeShuttle(api)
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
        // With ridership on, the app opens the count screen at the origin by itself and covers the trip screen.
        val arrivedAt = By.xpath("//*[@text='Arrived At']")
        val ridershipShown = waitUntil(Duration.ofSeconds(90)) {
            DriverSession.driver.findElements(arrivedAt).isNotEmpty() || DriverSession.driver.findElements(Ids.by("tv_list")).isNotEmpty()
        }
        assertTrue(ridershipShown, "The trip screen (or the ridership count screen) should open")
        if (DriverSession.driver.findElements(arrivedAt).isEmpty()) FixedRouteTripScreen().waitUntilShown().waitUntilRunning(Duration.ofSeconds(90))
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
        expectStatus(rider, request, "accepted", "on_trip") // accepted while the trip runs
    }

    /** Waits for the request to read [status] / [pickupState] on the server; fails if it does not. */
    fun expectStatus(rider: PickMeRiderClient, request: CreatedPickMe, status: String, pickupState: String? = null) {
        val state = rider.waitForStatus(request, status, pickupState)
        if (pickupState == null) assertEquals(status, state.status, "Server status of $request")
        else assertEquals(status to pickupState, state.status to state.pickupState, "Server state of $request")
    }

    /**
     * Drives to the on-demand stop and returns Pick Me Arrived. App 2.0.8 opens it by itself on arrival; the map card's
     * arrival button is the fallback. Prints which of the two happened.
     */
    fun arriveAtPickMeStop(list: PickMeTripStopList, walker: RouteWalker, route: PickMeConfig): PickMeArrivedScreen {
        walker.driveTo(route.stopId)
        val arrived = PickMeArrivedScreen()
        if (arrived.isShown(Duration.ofSeconds(30))) {
            println("Pick Me Arrived opened by itself at ${route.stopName}")
            return arrived
        }
        println("Pick Me Arrived did not open by itself at ${route.stopName}; using the map card")
        list.openMap()
        assertTrue(list.isArriveShown(Duration.ofSeconds(60)), "The map card should offer arrival at ${route.stopName}")
        return list.tapArrive()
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
