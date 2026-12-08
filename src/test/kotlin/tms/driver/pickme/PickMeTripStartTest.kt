package tms.driver.pickme

import io.qameta.allure.Allure
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeFalse
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import tms.driver.backend.ApiShuttle
import tms.driver.backend.PickMeConfig
import tms.driver.base.DriverExtension
import tms.driver.core.config.Credentials
import tms.driver.core.device.Adb
import tms.driver.core.driver.DriverSession
import tms.driver.flows.LoginFlow
import tms.driver.screens.pickme.FixedRouteTripScreen
import tms.driver.screens.pickme.NoShuttleDialog
import tms.driver.screens.pickme.PickMeHomeScreen
import tms.driver.screens.pickme.StartTripPopup
import tms.driver.screens.shuttle.SelectShuttleScreen
import tms.driver.screens.trip.ConfirmShuttleDialog
import java.time.Duration

/**
 * Fixed Route shuttle and trip start for the Pick Me driver (plan PM-A01, A03, A04, A05). These come before every Pick Me
 * scenario that runs during a trip.
 *
 * [PickMeTripExtension] ends any open trip and releases any held shuttle before and after each test, through the driver
 * API, so each test starts with no trip and no shuttle. Server checks run at the end of a test, because the API login
 * signs the app out.
 *
 * Shuttle: the first AUTOFR shuttle no driver holds (`shuttle-list`, `assigned == false`); it is released afterwards.
 *
 * Schedule: route 2499's schedule is never edited, so whether START TRIP starts the scheduled trip (inside its buffer) or
 * offers "Start a separate trip now?" depends on the time of the run. The start tests accept both and record which one
 * ran; a take-over popup (another driver's trip) skips them, since taking over would notify that driver.
 */
@Tag("pickme")
@Tag("device")
@ExtendWith(PickMeTripExtension::class, DriverExtension::class, PickMeExtension::class)
@DisplayName("Pick Me: Fixed Route shuttle and trip start")
class PickMeTripStartTest {
    private lateinit var creds: Credentials

    @BeforeEach
    fun setUp() {
        val c = Credentials.fromEnvironment("TMS_PICKME_DRIVER")
        assumeTrue(c != null, "TMS_PICKME_DRIVER_PHONE / TMS_PICKME_DRIVER_PASSCODE are not set, so this test is skipped")
        require(!c!!.phoneDigits().endsWith(RESERVED_DRIVER_PHONE)) {
            "Refusing to log in $RESERVED_DRIVER_PHONE: it is reserved for the 24-hour stale-trip test"
        }
        creds = c
        runCatching { Adb(DriverSession.config.udid).setEmulatorLocation(ROUTE_AREA_LAT, ROUTE_AREA_LON) }
    }

    private fun step(text: String) = Allure.step(text)

    private fun logInToHome(): PickMeHomeScreen {
        LoginFlow(creds).loginToHome()
        return PickMeHomeScreen().waitUntilShown()
    }

    /** A shuttle no driver holds. Read before the app logs in, since the API login signs the app out. */
    private fun freeShuttle(backend: PickMeDriverBackend): ApiShuttle {
        val free = backend.login().shuttles().firstOrNull { !it.assigned }
        assumeTrue(free != null, "No free AUTOFR shuttle on the server, so this test is skipped")
        return free!!
    }

    /** Holds [shuttle] through the API (before the app logs in), so the app starts with it selected. */
    private fun holdShuttle(backend: PickMeDriverBackend, shuttle: ApiShuttle) {
        val picked = backend.login().pickShuttle(shuttle.vin)
        assertTrue(picked.ok, "pick-shuttle should hold ${shuttle.name}: ${picked.code} ${picked.message}")
    }

    /**
     * START TRIP on the route card. Handles the separate-trip popup if the run is before the trip's buffer; skips on a
     * take-over popup. Returns the popup title seen, or null when the scheduled trip started straight away.
     */
    private fun tapStartTrip(home: PickMeHomeScreen, route: PickMeConfig): String? {
        home.tapStartTrip(route.routeName)
        val popup = StartTripPopup()
        val title = popup.titleOrNull()
        if (title == StartTripPopup.TAKE_OVER_TITLE) {
            popup.dismiss()
            assumeFalse(true, "The next trip on ${route.routeName} belongs to another driver; not taking it over")
        }
        if (title == StartTripPopup.SEPARATE_TITLE) {
            step("Outside the trip's buffer: the app offers a separate trip (${popup.waitUntilText()}); start it")
            popup.startSeparateTrip()
        } else {
            step("Inside the trip's buffer: no popup, the scheduled trip starts")
        }
        return title
    }

    /** Starts a trip on the route with [shuttle] held; returns the running trip screen. */
    private fun startTrip(home: PickMeHomeScreen, route: PickMeConfig, shuttle: ApiShuttle): FixedRouteTripScreen {
        tapStartTrip(home, route)
        val confirm = ConfirmShuttleDialog().waitUntilShown()
        assertTrue(confirm.messageText().contains(shuttle.name), "Confirm Shuttle should name ${shuttle.name}: '${confirm.messageText()}'")
        confirm.confirm()
        return FixedRouteTripScreen().waitUntilShown().waitUntilRunning(Duration.ofSeconds(90))
    }

    @Test
    @DisplayName("[PM-A01] Select Shuttle on Home lists the shuttles; the one chosen shows on Home and is held on the server")
    fun selectShuttleFromHome(backend: PickMeDriverBackend) {
        val shuttle = freeShuttle(backend)

        step("Given the Pick Me driver is on Home with no shuttle")
        val home = logInToHome()
        assertTrue(home.isNoShuttleShown(), "Home should read 'Select Shuttle' when the driver holds no shuttle")

        step("When they open Select Shuttle and choose ${shuttle.name}")
        home.tapSelectShuttle()
        val list = SelectShuttleScreen().waitUntilShown()
        assertEquals("Select Shuttle", list.titleText())
        if (shuttle.name !in list.rowNames()) list.openSearch().search(shuttle.name)
        assertTrue(list.rowNames().contains(shuttle.name), "The list should offer ${shuttle.name}: ${list.rowNames()}")
        list.tapRow(shuttle.name)
        runCatching { DriverSession.driver.hideKeyboard() } // the search keyboard covers CONFIRM
        list.confirm()

        step("Then Home shows ${shuttle.name} instead of 'Select Shuttle'")
        val back = PickMeHomeScreen().waitUntilShown()
        assertTrue(back.isShuttleShown(shuttle.name), "Home should show ${shuttle.name}")

        step("And the server has ${shuttle.name} held by the driver")
        assertEquals(shuttle.id, backend.login().heldShuttleId(), "trip-details shuttle_id")
    }

    @Test
    @DisplayName("[PM-A03] START TRIP with no shuttle asks for one and starts nothing")
    fun startTripWithoutShuttle(route: PickMeConfig, backend: PickMeDriverBackend) {
        step("Given the Pick Me driver is on Home with no shuttle")
        val home = logInToHome()
        assertTrue(home.isNoShuttleShown(), "Home should read 'Select Shuttle'")

        step("When they tap START TRIP on ${route.routeName}")
        tapStartTrip(home, route)

        step("Then the app asks them to pick a shuttle")
        val dialog = NoShuttleDialog().waitUntilShown()
        assertEquals("Please pick shuttle to start trip.", dialog.messageText())

        step("And after CANCEL they stay on Home with no trip running")
        dialog.cancel()
        PickMeHomeScreen().waitUntilShown()
        assertFalse(FixedRouteTripScreen().isRunning(), "No trip screen should open")
        assertEquals(0L, backend.login().runningRouteId(), "trip-details should show no running trip")
    }

    @Test
    @DisplayName("[PM-A04] START TRIP with a shuttle opens the running trip and starts it on the server")
    fun startTripWithShuttle(route: PickMeConfig, backend: PickMeDriverBackend) {
        val shuttle = freeShuttle(backend)
        holdShuttle(backend, shuttle)

        step("Given the Pick Me driver is on Home holding ${shuttle.name}")
        val home = logInToHome()
        assertTrue(home.isShuttleShown(shuttle.name), "Home should show ${shuttle.name}")

        step("When they start a trip on ${route.routeName} and confirm the shuttle")
        val trip = startTrip(home, route, shuttle)

        step("Then the trip screen shows COMPLETE TRIP")
        assertEquals("COMPLETE TRIP", trip.endTripText().uppercase())

        step("And the server has the trip running on ${route.routeName} with ${shuttle.name}")
        val api = backend.login()
        assertEquals(route.routeId, api.runningRouteId(), "trip-details route_id")
        assertEquals(shuttle.id, api.heldShuttleId(), "trip-details shuttle_id")
    }

    @Test
    @DisplayName("[PM-A05] COMPLETE TRIP with no Pick Me rider ends the trip and returns to Home")
    fun endTripWithoutPickMe(route: PickMeConfig, backend: PickMeDriverBackend) {
        val shuttle = freeShuttle(backend)
        holdShuttle(backend, shuttle)

        step("Given the Pick Me driver is running a trip on ${route.routeName}")
        val trip = startTrip(logInToHome(), route, shuttle)

        step("When they tap COMPLETE TRIP")
        val dialog = trip.tapEndTrip()
        assertTrue(dialog.messageText().contains(route.routeName), "The confirmation should name ${route.routeName}: '${dialog.messageText()}'")

        step("And confirm it")
        dialog.confirm()

        step("Then they are back on Home with START TRIP offered again")
        val home = PickMeHomeScreen().waitUntilShown(Duration.ofSeconds(60))
        home.expandRoute(route.routeName)
        assertTrue(home.isStartTripShown(), "START TRIP should be offered again")

        step("And the server has no trip running")
        assertEquals(0L, backend.login().runningRouteId(), "trip-details should show no running trip")
    }

    private companion object {
        const val RESERVED_DRIVER_PHONE = "9205313838"
        const val ROUTE_AREA_LAT = 28.4296
        const val ROUTE_AREA_LON = 77.1003
    }
}
