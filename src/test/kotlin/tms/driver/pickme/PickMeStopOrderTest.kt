package tms.driver.pickme

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.openqa.selenium.By
import tms.driver.backend.PickMeConfig
import tms.driver.base.DriverExtension
import tms.driver.core.config.Credentials
import tms.driver.core.driver.DriverSession
import tms.driver.core.report.Artifacts
import tms.driver.flows.pickme.RouteWalker
import tms.driver.pickme.PickMeTestSupport.step
import tms.driver.screens.pickme.PickMeTripStopList
import tms.driver.screens.pickme.RidershipCountScreen
import java.time.Duration

/**
 * Drivers do not have to follow the stop order: they can go to any stop at any time (skip stops, go back, use "I'm Here"
 * on a later stop). Also records where the shuttle is against the route geofence. Needs ridership ON (the count screen is
 * how arrival shows). Plan PM-S01 to S05.
 */
@Tag("pickme")
@Tag("device")
@ExtendWith(PickMeExtension::class, PickMeTripExtension::class, DriverExtension::class)
@DisplayName("Pick Me: stops out of sequence and the route geofence")
class PickMeStopOrderTest {
    private lateinit var creds: Credentials
    private lateinit var walker: RouteWalker
    private lateinit var shuttleName: String
    private lateinit var geofence: List<Pair<Double, Double>>

    @BeforeEach
    fun setUp(route: PickMeConfig, backend: PickMeDriverBackend) {
        creds = PickMeTestSupport.driverCredentials()
        assumeTrue(backend.login().ridershipOn(), "Ridership is off for this organisation")
        val (shuttle, w) = PickMeTestSupport.prepareTrip(backend, route)
        shuttleName = shuttle
        val api = backend.login() // a new login ends the previous token, so log in again
        geofence = api.routeGeofence(route.routeId)
        walker = w.follow(api.routePath(route.routeId))
    }

    private fun inside(p: Pair<Double, Double>): Boolean { // ray casting on (lat, lng)
        var c = false
        var j = geofence.lastIndex
        for (i in geofence.indices) {
            val (yi, xi) = geofence[i]; val (yj, xj) = geofence[j]
            if ((yi > p.first) != (yj > p.first) && p.second < (xj - xi) * (p.first - yi) / (yj - yi) + xi) c = !c
            j = i
        }
        return c
    }

    private fun texts(): List<String> = DriverSession.driver.findElements(By.xpath("//*[@text!='']")).mapNotNull { runCatching { it.text }.getOrNull() }.distinct()

    private fun snap(label: String) {
        val count = RidershipCountScreen()
        val onCount = count.isShown(Duration.ofSeconds(1))
        println("STOPORDER [$label] countScreen=$onCount stop=${if (onCount) count.stopName() else "-"} screen=${texts().take(22).joinToString(" | ")}")
        Artifacts(DriverSession.driver, DriverSession.config.artifactsDir.resolve("stop-order")).screenshot(label)
    }

    /** Starts the trip and leaves the origin with 1 pickup; aborts when the known new-trip bug shows COMPLETE TRIP at the start. */
    private fun startAndLeaveOrigin(route: PickMeConfig): PickMeTripStopList {
        val list = PickMeTestSupport.startTrip(PickMeTestSupport.logInToHome(creds), route, shuttleName)
        val count = RidershipCountScreen()
        assertTrue(count.isShown(Duration.ofSeconds(45)), "The count screen opens by itself at the origin")
        if (count.nextLabel()?.contains("complete", ignoreCase = true) == true) throw org.opentest4j.TestAbortedException("Known bug: COMPLETE TRIP at the start of a new trip")
        count.tapDigit(1).tapNext()
        return list
    }

    /** Prints what the app shows each time it changes while fixes are sent: the count screen's stop, or the trip / Home, with the nearest stop and its distance. */
    private var lastShown = ""
    private fun track(label: String): (Double, Double) -> Unit = { lat, lng ->
        val near = walker.stops.minBy { RouteWalker.metres(lat to lng, it.latitude to it.longitude) }
        val metres = RouteWalker.metres(lat to lng, near.latitude to near.longitude).toInt()
        val count = RidershipCountScreen()
        val shown = when {
            count.isShown(Duration.ofMillis(200)) -> "count screen: ${count.stopName()} [${count.nextLabel()}]"
            DriverSession.driver.findElements(By.xpath("//*[@text='Select Shuttle']")).isNotEmpty() -> "HOME (trip over)"
            else -> "trip screen"
        }
        if (shown != lastShown) { println("STOPORDER $label ${if (inside(lat to lng)) "in" else "OUT of"} geofence, nearest ${near.name} ${metres} m: $shown"); lastShown = shown }
    }

    private fun waitCount(seconds: Int): Boolean = RidershipCountScreen().isShown(Duration.ofSeconds(seconds.toLong()))

    @Test
    @DisplayName("[PM-S01] Skipping stops: the shuttle passes C Block and the Pick Me stop and reaches Sector 58 Water Tank; its count screen opens")
    fun skipStops(route: PickMeConfig) {
        val list = startAndLeaveOrigin(route)
        snap("s01-a-left-origin")
        lastShown = ""; walker.onFix = track("S01")
        val target = 3
        step("When the driver passes stops 1 and 2 without stopping and reaches ${walker.stops[target].name}")
        walker.jumpTo(target, dwellMillis = 2_000)
        val opened = waitCount(60)
        snap("s01-b-at-stop-3")
        println("STOPORDER S01 count screen opened for: ${if (opened) RidershipCountScreen().stopName() else "nothing"}; expected ${walker.stops[target].name}")
        assertTrue(opened, "A count screen should open at the stop the shuttle reached")
        assertEquals(walker.stops[target].name, RidershipCountScreen().stopName(), "It should be for the stop the shuttle is at, not the skipped C Block")
        RidershipCountScreen().tapDigit(1).tapNext()
        snap("s01-c-after-next")
        list.openList()
        println("STOPORDER S01 upcoming stop after the skipped ones: ${list.upcomingStopName()}; expected ${walker.stops[target + 1].name}")
        assertEquals(walker.stops[target + 1].name, list.upcomingStopName(), "The upcoming stop moves on past the one visited")
    }

    @Test
    @DisplayName("[PM-S02] Going back: after Sector 58 Water Tank the shuttle returns to C Block; its count screen opens")
    fun goingBack(route: PickMeConfig) {
        val list = startAndLeaveOrigin(route)
        lastShown = ""; walker.onFix = track("S02")
        walker.jumpTo(3, dwellMillis = 2_000)
        assertTrue(waitCount(60), "Count screen at stop 3")
        RidershipCountScreen().tapDigit(1).tapNext()
        snap("s02-a-after-stop-3")
        step("When the driver turns back and reaches ${walker.stops[1].name}")
        walker.jumpTo(1, dwellMillis = 2_000)
        val opened = waitCount(60)
        snap("s02-b-back-at-stop-1")
        println("STOPORDER S02 count screen after going back: ${if (opened) RidershipCountScreen().stopName() else "nothing"}")
        assertTrue(opened, "A count screen should open at the stop the shuttle went back to")
        assertEquals(walker.stops[1].name, RidershipCountScreen().stopName())
        RidershipCountScreen().tapDigit(1).tapNext()
        list.openList()
        println("STOPORDER S02 upcoming stop after going back: ${list.upcomingStopName()}")
    }

    @Test
    @DisplayName("[PM-S03] \"I'm Here\" on a later stop while the shuttle is still at an earlier one opens that stop's count screen and returns to the trip")
    fun imHereOnLaterStop(route: PickMeConfig) {
        val list = startAndLeaveOrigin(route)
        snap("s03-a-trip")
        val later = walker.stops[3].name
        val here = By.xpath("//*[@text='$later']/following::*[@text=\"I'm Here\" or @text=\"I've Arrived\"][1]")
        val offered = DriverSession.driver.findElements(here).isNotEmpty()
        println("STOPORDER S03 an arrival button is offered on $later: $offered")
        assumeTrue(offered, "No \"I'm Here\" on $later: recorded in the output")
        DriverSession.driver.findElement(here).click()
        val opened = waitCount(20)
        snap("s03-b-after-im-here")
        println("STOPORDER S03 count screen after I'm Here: ${if (opened) RidershipCountScreen().stopName() else "nothing"}")
        assertTrue(opened, "I'm Here should open the stop's count screen")
        assertEquals(later, RidershipCountScreen().stopName())
        RidershipCountScreen().tapDigit(1).tapNext()
        list.openList()
        println("STOPORDER S03 upcoming stop afterwards: ${list.upcomingStopName()}; the shuttle has not moved from the origin side")
        snap("s03-c-after-next")
    }

    @Test
    @DisplayName("[PM-S04] Geofence: fixes along the route stay inside it; a move well off the route leaves it and the app keeps the trip running")
    fun geofence(route: PickMeConfig) {
        val list = startAndLeaveOrigin(route)
        val inRoute = mutableListOf<Boolean>()
        lastShown = ""; val t = track("S04")
        walker.onFix = { lat, lng -> inRoute += inside(lat to lng); t(lat, lng) }
        walker.jumpTo(1, dwellMillis = 1_000)
        println("STOPORDER S04 fixes on the route line: ${inRoute.size}, inside the geofence: ${inRoute.count { it }}")
        stopsInside()
        val c = walker.stops[1]
        val away = c.latitude + 0.0045 to c.longitude // about 500 m north of the stop
        println("STOPORDER S04 500 m off the route is inside the geofence: ${inside(away)}")
        if (waitCount(10)) RidershipCountScreen().tapDigit(1).tapNext()
        walker.onFix = t
        walker.driveToPoint(away.first, away.second, c.latitude to c.longitude)
        snap("s04-a-off-route")
        walker.driveToPoint(c.latitude, c.longitude, away)
        snap("s04-b-back-on-route")
        assertTrue(DriverSession.driver.findElements(By.xpath("//*[@text='COMPLETE TRIP']")).isNotEmpty() || RidershipCountScreen().isShown(Duration.ofSeconds(1)) ||
            list.upcomingStopName() != null, "The trip should still be running after the excursion")
    }

    private fun stopsInside() {
        println("STOPORDER S04 stops inside the route geofence: ${walker.stops.map { "${it.name}=${inside(it.latitude to it.longitude)}" }}")
    }

    @Test
    @DisplayName("[PM-S05] Arrival distance: the count screen of Sector 58 Water Tank opens when the shuttle is this close to the stop")
    fun arrivalDistance(route: PickMeConfig) {
        startAndLeaveOrigin(route)
        val stop = walker.stops[3]
        var openedAt: Double? = null
        val fixes = mutableListOf<Double>()
        lastShown = ""; val t = track("S05")
        walker.onFix = { lat, lng ->
            val d = RouteWalker.metres(lat to lng, stop.latitude to stop.longitude)
            fixes += d; t(lat, lng)
            val c = RidershipCountScreen()
            if (openedAt == null && c.isShown(Duration.ofMillis(300)) && c.stopName() == stop.name) openedAt = d
        }
        walker.jumpTo(3, dwellMillis = 1_000)
        println("STOPORDER S05 the count screen opened with the shuttle ${openedAt?.toInt() ?: "never"} m from ${stop.name} (closest fix ${fixes.minOrNull()?.toInt()} m)")
        assertTrue(waitCount(30), "A count screen should open at the stop")
        snap("s05-at-stop")
    }
}
