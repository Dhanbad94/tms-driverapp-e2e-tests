package tms.driver.explore

import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import tms.driver.backend.DriverApiClient
import tms.driver.backend.DriverApiConfig
import tms.driver.base.DriverExtension
import tms.driver.core.config.Credentials
import tms.driver.core.device.Adb
import tms.driver.core.driver.DriverSession
import tms.driver.core.report.Artifacts
import tms.driver.fixtures.RideFixture
import tms.driver.fixtures.RideSpec
import tms.driver.fixtures.TripFixtureExtension
import tms.driver.flows.LoginFlow
import tms.driver.screens.home.OdHomeScreen
import tms.driver.screens.trip.ArrivedScreen
import tms.driver.screens.trip.ConfirmShuttleDialog
import tms.driver.screens.trip.ReviewRequestsSheet
import tms.driver.screens.trip.TripViewScreen
import java.io.File
import java.time.Duration

/**
 * Recording tool (tag "explore", nothing is asserted): drives the same scripted trips from the same GPS points and writes
 * down what the driver sees at every dispatch stage, plus the app's own log with the server's route answers, so two
 * routing providers can be compared. Output: build/routing/<TMS_ROUTING_LABEL>/<scenario>/.
 */
@Tag("explore")
@Tag("device")
@ExtendWith(DriverExtension::class, TripFixtureExtension::class)
@DisplayName("Routing record")
class RoutingRecordTest {
    private val adb = Adb()
    private lateinit var creds: Credentials
    private val label = System.getenv("TMS_ROUTING_LABEL") ?: "unlabelled"
    private lateinit var dir: File
    private lateinit var shots: Artifacts

    // Fixed GPS points, the same for every provider (they are not taken from any provider's route).
    private val downtown = 41.8781 to -87.6298
    private val kennedyMid = 41.9460 to -87.7300
    private val kennedyWest = 41.9830 to -87.8380
    private val offRoute = 41.9300 to -87.8830

    @BeforeEach
    fun prepare() {
        val c = Credentials.fromEnvironment(); assumeTrue(c != null, "QA driver credentials not set"); creds = c!!
        adb.setLocationEnabled(true)
        move(downtown)
    }

    private fun move(p: Pair<Double, Double>) { adb.setEmulatorLocation(p.first, p.second) }
    private fun mark(text: String) { adb.run("shell", "log", "-t", "TMSMARK", "'$text'") }
    private fun note(line: String) { println("ROUTE $line"); File(dir, "ui.tsv").appendText(line + "\n") }

    private fun scenario(name: String, body: () -> Unit) {
        dir = File("build/routing/$label/$name").apply { deleteRecursively(); mkdirs() }
        shots = Artifacts(DriverSession.driver, dir.toPath())
        adb.run("logcat", "-G", "16M"); adb.run("logcat", "-c")
        try {
            body()
        } catch (e: Throwable) {
            note("ERROR\t${e.javaClass.simpleName}\t${e.message?.lineSequence()?.firstOrNull()?.take(200)}")
            shots.screenshot("error"); shots.pageSource("error")
            throw e
        } finally {
            File(dir, "logcat.log").writeText(adb.run("logcat", "-d", "-s", "okhttp.OkHttpClient", "TMSMARK", "SOCKET_T_LOG", "STOP_ETA_LOG", "RIDE_DETAIL_LOG", timeoutSeconds = 90).output)
            move(downtown)
        }
    }

    private fun startTrip(): TripViewScreen {
        LoginFlow(creds).loginToHome()
        val home = OdHomeScreen()
        check(home.waitForTrip(Duration.ofSeconds(60))) { "no trip on Home" }
        mark("home"); Thread.sleep(3_000); shots.screenshot("00-home")
        home.tapStartTrip()
        val confirm = ConfirmShuttleDialog()
        if (confirm.isShown(Duration.ofSeconds(8))) confirm.confirm()
        return TripViewScreen().waitUntilShown(Duration.ofSeconds(60))
    }

    /** Waits for the server to see the position, refreshes, and writes the list and map views down. */
    private fun record(stage: String, settleMs: Long = 45_000) {
        val trip = TripViewScreen()
        mark("begin $stage")
        Thread.sleep(settleMs)
        if (!trip.isShown(Duration.ofSeconds(5))) { note("$stage\tTRIP VIEW NOT SHOWN"); shots.screenshot("$stage-other"); return }
        trip.pullToRefresh(); Thread.sleep(4_000)
        trip.waitForEstimatedTimes(Duration.ofSeconds(30))
        note("$stage\tlist\t${trip.stopNames()}\t${trip.estimatedTimes()}")
        shots.screenshot("$stage-list")
        runCatching {
            trip.openMap(); Thread.sleep(5_000)
            note("$stage\tmap\t${trip.mapDestinationName()}\t${trip.mapEstimatedTime()}")
            shots.screenshot("$stage-map")
            trip.openList(); Thread.sleep(1_000)
        }.onFailure { note("$stage\tmap\tFAILED ${it.message?.take(120)}") }
        mark("end $stage")
    }

    /** Moves next to the current stop and records whether the app arrived by itself; otherwise taps I've Arrived. */
    private fun arriveAt(stage: String, lat: Double, lon: Double): ArrivedScreen {
        mark("begin $stage"); move(lat to lon)
        val arrived = ArrivedScreen()
        val started = System.nanoTime()
        val auto = arrived.isShown(Duration.ofSeconds(60))
        if (auto) note("$stage\tarrival\tautomatic after ${(System.nanoTime() - started) / 1_000_000_000}s")
        else {
            note("$stage\tarrival\tNOT automatic within 60s; tapping I've Arrived")
            shots.screenshot("$stage-before-tap")
            TripViewScreen().tapArrived()
        }
        arrived.waitUntilShown()
        note("$stage\tarrived\t${arrived.stopName()}\tseats ${arrived.seatsOccupied()}")
        shots.screenshot("$stage-arrived"); mark("end $stage")
        return arrived
    }

    private fun pickUpAll(arrived: ArrivedScreen) {
        repeat(arrived.pickedUpBoxCount()) { arrived.tapPickedUpAt(it); Thread.sleep(500) }
        arrived.tapProceed(); Thread.sleep(6_000)
        val sheet = ReviewRequestsSheet()
        if (sheet.isShown(Duration.ofSeconds(4))) sheet.later()
    }

    @Test
    @DisplayName("[ROUTE-1] One ride, Terminal 5E to Door 3: every stage, with the shuttle moved along fixed points")
    fun oneRide(rides: RideFixture) = scenario("one-ride") {
        val ride = rides.assignedRide(RideSpec(partySize = 3, ada = false, note = "Route", seed = 901, pickupName = "Terminal 5E", dropoffName = "Door 3 - Bus/Shuttle Ctr"))
        startTrip()
        record("01-downtown")
        move(kennedyMid); record("02-midway")
        move(kennedyWest); record("03-near-airport")
        move(offRoute); record("04-off-route")
        val p = ride.request.pickup
        pickUpAll(arriveAt("05-pickup", p.latitude, p.longitude))
        record("06-after-pickup")
        move(offRoute); record("07-leaving-pickup-off-route")
        val d = ride.request.dropoff
        val atDrop = arriveAt("08-dropoff", d.latitude, d.longitude)
        atDrop.tapProceed(); Thread.sleep(6_000); shots.screenshot("09-completed")
    }

    @Test
    @DisplayName("[ROUTE-2] A long ride, organisation address to Terminal 5E")
    fun longRide(rides: RideFixture) = scenario("long-ride") {
        val org = if (tms.driver.fixtures.TestEnv.preProduction) "Automated OD ASAP" else "Automated OD ASAP QA"
        rides.assignedRide(RideSpec(partySize = 2, ada = false, note = "Route", seed = 902, pickupName = org, dropoffName = "Terminal 5E"))
        startTrip()
        record("01-downtown")
        move(kennedyMid); record("02-midway")
    }

    @Test
    @DisplayName("[ROUTE-3] Two riders from Terminal 5E to Door 3 and to the middle stop: stop order and times")
    fun twoDropoffs(rides: RideFixture) = scenario("two-dropoffs") {
        val a = rides.assignedRide(RideSpec(partySize = 3, ada = false, note = "A", seed = 903, pickupName = "Terminal 5E", dropoffName = "Door 3 - Bus/Shuttle Ctr"))
        rides.assignedRide(RideSpec(partySize = 2, ada = false, note = "B", seed = 904, pickupName = "Terminal 5E", dropoffName = tms.driver.fixtures.TestEnv.MIDDLE_STOP))
        startTrip()
        record("01-downtown")
        val p = a.request.pickup
        pickUpAll(arriveAt("02-pickup", p.latitude, p.longitude))
        record("03-after-pickup")
    }

    @Test
    @DisplayName("[ROUTE-4] Two rides with different pickups and drop-offs: stop order and times")
    fun crossedRides(rides: RideFixture) = scenario("crossed-rides") {
        rides.assignedRide(RideSpec(partySize = 2, ada = false, note = "A", seed = 905, pickupName = "Door 1 - Bus/Shuttle Ctr", dropoffName = "Terminal 5E"))
        rides.assignedRide(RideSpec(partySize = 2, ada = false, note = "B", seed = 906, pickupName = tms.driver.fixtures.TestEnv.MIDDLE_STOP, dropoffName = "Door 4 - Bus/Shuttle Ctr"))
        startTrip()
        record("01-downtown")
        move(kennedyWest); record("02-near-airport")
    }

    private fun spec(note: String, seed: Long, from: String, to: String) = RideSpec(partySize = 2, ada = false, note = note, seed = seed, pickupName = from, dropoffName = to)

    @Test
    @DisplayName("[ROUTE-5] Pre-prod only: a hotel-side ride, Powell St to Terminal 5E, through to completion")
    fun hotelToTerminal(rides: RideFixture) = scenario("hotel-to-terminal") {
        val ride = rides.assignedRide(spec("Hotel", 907, "Powell St", "Terminal 5E"))
        startTrip()
        move(offRoute); record("01-off-route")
        val p = ride.request.pickup
        pickUpAll(arriveAt("02-pickup", p.latitude, p.longitude))
        record("03-after-pickup")
        val d = ride.request.dropoff
        val atDrop = arriveAt("04-dropoff", d.latitude, d.longitude)
        atDrop.tapProceed(); Thread.sleep(6_000); shots.screenshot("05-completed")
    }

    @Test
    @DisplayName("[ROUTE-6] A second ride is assigned by another driver while the trip is running")
    fun rideAddedMidTrip(rides: RideFixture) = scenario("ride-added") {
        rides.assignedRide(spec("A", 908, "Terminal 5E", "Door 3 - Bus/Shuttle Ctr"))
        val qaDriver = rides.qaDriverId()
        val second = checkNotNull(DriverApiConfig.forSecondDriverFromEnvironment()) { "TMS_DRIVER2_* not set" }
        startTrip()
        record("01-one-ride")
        val added = rides.liveRide(spec("B", 909, "Powell St", "O'Hare International Airport"))
        try {
            val operator = DriverApiClient.login(second)
            val queued = operator.waitForRequestByName(added.riderName, Duration.ofSeconds(40))
            val result = operator.assign(queued.id, qaDriver)
            note("add\tassign\t${result.ok} ${result.code} ${result.message}")
            check(result.ok) { "second driver could not assign: ${result.message}" }
        } catch (e: Throwable) {
            runCatching { rides.riderCancels(added) }
            throw e
        }
        val accept = ReviewRequestsSheet()
        if (accept.isShown(Duration.ofSeconds(15))) { shots.screenshot("02-new-request"); accept.later() }
        record("02-two-rides")
    }

    @Test
    @DisplayName("[ROUTE-7] The rider of one of two rides cancels while the trip is running")
    fun rideCancelledMidTrip(rides: RideFixture) = scenario("ride-cancelled") {
        rides.assignedRide(spec("A", 910, "Terminal 5E", "Door 3 - Bus/Shuttle Ctr"))
        val b = rides.assignedRide(spec("B", 911, "County Line Rd", "Terminal 5E"))
        startTrip()
        record("01-two-rides")
        rides.riderCancels(b)
        mark("cancelled"); Thread.sleep(8_000); shots.screenshot("02-cancel-notice")
        record("03-one-ride")
    }

    @Test
    @DisplayName("[ROUTE-8] Three rides across hotel and airport stops: stop order and times")
    fun threeRides(rides: RideFixture) = scenario("three-rides") {
        rides.assignedRide(spec("A", 912, "Terminal 5E", "Door 3 - Bus/Shuttle Ctr"))
        rides.assignedRide(spec("B", 913, "Powell St", "O'Hare International Airport"))
        rides.assignedRide(spec("C", 914, "9949 River", "Automated OD ASAP"))
        startTrip()
        record("01-downtown")
        move(offRoute); record("02-off-route")
    }
}
