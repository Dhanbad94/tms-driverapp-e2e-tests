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
import tms.driver.backend.ExpectedPopup
import tms.driver.backend.PickMeConfig
import tms.driver.backend.RouteTrips
import tms.driver.backend.ScheduleText
import tms.driver.backend.ScheduledTrip
import tms.driver.base.DriverExtension
import tms.driver.core.config.Credentials
import tms.driver.core.device.Adb
import tms.driver.core.driver.DriverSession
import tms.driver.pickme.PickMeTestSupport.logInToHome
import tms.driver.pickme.PickMeTestSupport.step
import tms.driver.screens.pickme.FixedRouteTripScreen
import tms.driver.screens.pickme.PickMeHomeScreen
import tms.driver.screens.pickme.StartTripPopup
import tms.driver.screens.trip.ConfirmShuttleDialog
import java.time.Duration
import java.time.LocalDate
import java.time.ZoneId

/**
 * The route schedule on the driver app (plan PM-D01 to D06): the trip list, the chips, and the two start-trip popups.
 *
 * Route 2499's schedule is never edited (temporary schedules belong on route 2500, plan decision 1, still open), so each
 * test reads the live schedule through the driver API before the app logs in, works out what the app should show with
 * [ScheduleText] (mirrored from the 4 Dec build), and checks the screen against it. A test whose case the live schedule
 * cannot give at the time of the run (for example D04 needs the next trip 15 to 45 min away) is skipped, with the reason.
 *
 * PM-D06 only checks the take-over popup and cancels it, unless TMS_PICKME_ALLOW_TAKEOVER=yes: taking over notifies the
 * other driver and their operator.
 */
@Tag("pickme")
@Tag("device")
@ExtendWith(PickMeExtension::class, PickMeTripExtension::class, DriverExtension::class)
@DisplayName("Pick Me: route schedule, chips and start-trip popups")
class PickMeScheduleTest {
    private lateinit var creds: Credentials

    /** The device's zone: the app uses it for "Today" and for the start-trip popups. */
    private lateinit var zone: ZoneId

    @BeforeEach
    fun setUp() {
        creds = PickMeTestSupport.driverCredentials()
        val adb = Adb(DriverSession.config.udid)
        zone = adb.run("shell", "getprop", "persist.sys.timezone").output.takeIf { it.isNotBlank() }
            ?.let { runCatching { ZoneId.of(it) }.getOrNull() } ?: ZoneId.of("Asia/Kolkata")
        runCatching { adb.setEmulatorLocation(28.6020885646616, 77.3472314588955) }
    }

    private fun now(): Long = System.currentTimeMillis() / 1000

    /** The route's next trip and today's trips, read before the app logs in (an API login signs the app out). */
    private fun schedule(backend: PickMeDriverBackend, route: PickMeConfig): Pair<ScheduledTrip?, RouteTrips> {
        val api = backend.login()
        return api.nextTrip(route.routeId) to api.routeTrips(route.routeId)
    }

    /** Holds a free shuttle (so START TRIP reaches the trip) and logs in. Returns Home. */
    private fun homeWithShuttle(backend: PickMeDriverBackend, route: PickMeConfig): PickMeHomeScreen {
        PickMeTestSupport.prepareTrip(backend, route)
        return logInToHome(creds)
    }

    @Test
    @DisplayName("[PM-D01] VIEW ALL TRIPS opens today's trips; only the earliest upcoming one can start")
    fun tripList(route: PickMeConfig, backend: PickMeDriverBackend) {
        val (_, trips) = schedule(backend, route)
        val home = logInToHome(creds)

        step("When the driver opens the trip list of ${route.routeName}")
        val footer = home.viewAllTripsText(route.routeName)
        assumeTrue(footer != null, "No VIEW ALL TRIPS on ${route.routeName}: the route has no schedule today")
        val expectedFooter = if (trips.trips.size == 1) "VIEW 1 TRIP" else "VIEW ALL ${trips.trips.size} TRIPS"
        assertEquals(expectedFooter, footer, "Footer for ${trips.trips.size} trips")
        val list = home.openTripList(route.routeName)

        step("Then the header names the service day and the rows match the schedule")
        if (trips.trips.isEmpty()) {
            assertTrue(list.isNoTripsShown(), "'No Trips for the day' with an empty schedule")
            return
        }
        trips.serviceDate?.let {
            assertEquals(ScheduleText.tripListHeader(it, LocalDate.now(zone)), list.headerText() ?: list.waitUntilShown().headerText())
        }
        val shown = list.tripTimes()
        assertTrue(shown.isNotEmpty(), "Rows on the trip list")
        val expected = trips.trips.mapNotNull { t -> t.startSec?.let { ScheduleText.clock(it, ORG_ZONE) } }
        assertEquals(expected.take(shown.size), shown, "Trip times in order (first ${shown.size} on screen)")

        step("And START TRIP is enabled only where the app's rule allows it")
        val at = now()
        trips.trips.filter { it.startSec != null }.take(shown.size).forEach { t ->
            val time = ScheduleText.clock(t.startSec!!, ORG_ZONE)
            assertEquals(ScheduleText.canStart(t, trips.trips, at), list.isStartEnabled(time), "START TRIP on the $time trip")
        }
    }

    @Test
    @DisplayName("[PM-D02] The route card's chip reads STARTS IN / STARTS NOW / TRIP DELAYED BY for the next trip")
    fun chip(route: PickMeConfig, backend: PickMeDriverBackend) {
        val (next, _) = schedule(backend, route)
        assumeTrue(next?.startSec != null, "${route.routeName} has no next trip today")
        val home = logInToHome(creds)
        home.expandRoute(route.routeName)

        step("Then the chip on ${route.routeName} matches the time to ${next!!.startTime}")
        val chip = home.chipText(route.routeName)
        assertNotNull(chip, "A chip on ${route.routeName}")
        val allowed = ScheduleText.chipsAround(next.startSec!!, now())
        assertTrue(chip in allowed, "Chip '$chip', expected one of $allowed")
    }

    /** Taps START TRIP and checks the popup [ScheduleText] predicts for [next] at this moment. */
    private fun openSeparatePopup(home: PickMeHomeScreen, route: PickMeConfig, next: ScheduledTrip): Pair<StartTripPopup, ExpectedPopup.SeparateTrip> {
        val expected = ScheduleText.expectedPopup(next, now())
        assumeTrue(expected is ExpectedPopup.SeparateTrip, "The next trip ($next) gives no separate-trip popup now: $expected")
        home.tapStartTrip(route.routeName)
        val popup = StartTripPopup()
        assertEquals(StartTripPopup.SEPARATE_TITLE, popup.titleOrNull(Duration.ofSeconds(10)))
        return popup to expected as ExpectedPopup.SeparateTrip
    }

    /**
     * [tripId] as the server has it now: from `route-trips` (today's service day) or, for tomorrow's first trip after the
     * last trip of the day, from `next_trip` (seen on staging 2026-12-08 22:40: `route-trips` empty, `next_trip` 9556).
     */
    private fun tripNow(backend: PickMeDriverBackend, route: PickMeConfig, tripId: Long): ScheduledTrip? {
        val api = backend.login()
        return api.routeTrips(route.routeId).trips.firstOrNull { it.tripId == tripId }
            ?: api.nextTrip(route.routeId)?.takeIf { it.tripId == tripId }
    }

    /** The scheduled trip, read after the test, must still have its driver (a separate trip leaves it alone). */
    private fun assertUnchanged(backend: PickMeDriverBackend, route: PickMeConfig, before: ScheduledTrip) {
        val after = tripNow(backend, route, before.tripId)
        assertNotNull(after, "Trip ${before.tripId} still on the schedule")
        assertEquals(before.driverId, after!!.driverId, "The scheduled trip's driver is unchanged")
    }

    @Test
    @DisplayName("[PM-D03] Before the buffer, START TRIP offers a separate trip; it starts and the scheduled trip is unchanged")
    fun separateTripNoConflict(route: PickMeConfig, backend: PickMeDriverBackend) {
        val (next, _) = schedule(backend, route)
        assumeTrue(next != null && !next.isOtherDriver, "No own or unassigned next trip on ${route.routeName}")
        val predicted = ScheduleText.expectedPopup(next, now() + 120)
        assumeTrue(predicted is ExpectedPopup.SeparateTrip && !predicted.conflict,
            "The live schedule gives no conflict-free separate trip now (under 45 min to the next trip is PM-D04): $predicted")
        val home = homeWithShuttle(backend, route)
        val (popup, expected) = openSeparatePopup(home, route, next!!)
        assumeTrue(!expected.conflict, "The clock moved into the conflict window")

        step("Then the popup shows the new trip, the scheduled trip UNCHANGED, and 'Ends about …'")
        assertEquals(ScheduleText.clock(next.startSec!!, zone), popup.scheduledTime())
        assertTrue(popup.isUnchangedShown(), "UNCHANGED chip")
        assertTrue(popup.noteText().startsWith("Ends about"), "Note: ${popup.noteText()}")
        assertTrue(popup.waitUntilText().endsWith(ScheduleText.clock(next.startSec, zone)), "WAIT UNTIL <scheduled time>: ${popup.waitUntilText()}")

        step("When START TRIP is tapped, the trip runs and the scheduled trip keeps its driver")
        popup.startSeparateTrip()
        ConfirmShuttleDialog().waitUntilShown().confirm()
        FixedRouteTripScreen().waitUntilShown().waitUntilRunning(Duration.ofSeconds(90))
        assertEquals(route.routeId, backend.login().runningRouteId(), "Server: a trip runs on ${route.routeName}")
        assertUnchanged(backend, route, next)
    }

    @Test
    @DisplayName("[PM-D04] A separate trip that would overlap the next one: 'Conflict: …' and START ANYWAY")
    fun separateTripConflict(route: PickMeConfig, backend: PickMeDriverBackend) {
        val (next, _) = schedule(backend, route)
        assumeTrue(next != null && !next.isOtherDriver, "No own or unassigned next trip on ${route.routeName}")
        val predicted = ScheduleText.expectedPopup(next, now() + 120)
        assumeTrue(predicted is ExpectedPopup.SeparateTrip && predicted.conflict, "The live schedule gives no conflict now: $predicted")
        val home = homeWithShuttle(backend, route)
        val (popup, expected) = openSeparatePopup(home, route, next!!)
        assumeTrue(expected.conflict, "The clock moved past the conflict window")

        step("Then the red conflict line and START ANYWAY show")
        assertTrue(popup.noteText().startsWith("Conflict:"), "Note: ${popup.noteText()}")
        assertTrue(popup.noteText().contains("min late"), "Note: ${popup.noteText()}")
        assertTrue(popup.isTextShown("START ANYWAY"), "START ANYWAY")

        step("When START ANYWAY is tapped, the trip runs and the scheduled trip is unchanged")
        popup.startSeparateTrip()
        ConfirmShuttleDialog().waitUntilShown().confirm()
        FixedRouteTripScreen().waitUntilShown().waitUntilRunning(Duration.ofSeconds(90))
        assertEquals(route.routeId, backend.login().runningRouteId())
        assertUnchanged(backend, route, next)
    }

    @Test
    @DisplayName("[PM-D05] WAIT UNTIL closes the separate-trip popup and starts nothing")
    fun waitUntil(route: PickMeConfig, backend: PickMeDriverBackend) {
        val (next, _) = schedule(backend, route)
        assumeTrue(next != null && !next.isOtherDriver, "No own or unassigned next trip on ${route.routeName}")
        val home = homeWithShuttle(backend, route)
        val (popup, _) = openSeparatePopup(home, route, next!!)

        step("When the driver taps ${popup.waitUntilText()}")
        popup.dismiss()

        step("Then they stay on Home with no trip, on the app or the server")
        PickMeHomeScreen().waitUntilShown()
        assertFalse(FixedRouteTripScreen().isRunning(), "No trip screen")
        assertFalse(ConfirmShuttleDialog().isShown(Duration.ofSeconds(2)), "No shuttle confirmation")
        assertEquals(0L, backend.login().runningRouteId(), "No trip on the server")
    }

    @Test
    @DisplayName("[PM-D06] Another driver's trip: 'Take over this trip?' names them; taking over gives the trip to this driver")
    fun takeOver(route: PickMeConfig, backend: PickMeDriverBackend) {
        val (next, _) = schedule(backend, route)
        assumeTrue(next != null && next.isOtherDriver, "The next trip on ${route.routeName} is not another driver's: $next")
        val home = homeWithShuttle(backend, route)
        home.tapStartTrip(route.routeName)
        val popup = StartTripPopup()

        step("Then the take-over popup names ${next!!.driverName}")
        assertEquals(StartTripPopup.TAKE_OVER_TITLE, popup.titleOrNull(Duration.ofSeconds(10)))
        assertEquals("${next.driverName} and your operator will be notified.", popup.notifiedText())

        if (System.getenv("TMS_PICKME_ALLOW_TAKEOVER") != "yes") {
            step("TMS_PICKME_ALLOW_TAKEOVER is not 'yes': CANCEL, so ${next.driverName} is not notified")
            popup.dismiss()
            PickMeHomeScreen().waitUntilShown()
            assertEquals(0L, backend.login().runningRouteId(), "CANCEL starts nothing")
            return
        }

        step("When TAKE OVER AND START is tapped, the trip runs and is reassigned to this driver")
        popup.takeOverAndStart()
        ConfirmShuttleDialog().waitUntilShown().confirm()
        FixedRouteTripScreen().waitUntilShown().waitUntilRunning(Duration.ofSeconds(90))
        val after = tripNow(backend, route, next.tripId)
        assertTrue(after?.isMine == true, "Trip ${next.tripId} should now be this driver's: $after")
    }

    private companion object {
        /**
         * The test organisation's zone. The trip list shows the server's `start_time` text unchanged (AppMapper.toTripListContent),
         * so its times are in this zone even on a device set to another one, such as the UTC emulator on GitHub.
         */
        val ORG_ZONE: ZoneId = ZoneId.of("Asia/Kolkata")
    }
}
