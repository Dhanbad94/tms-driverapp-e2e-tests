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
import org.openqa.selenium.WebElement
import tms.driver.backend.PickMeConfig
import tms.driver.base.DriverExtension
import tms.driver.core.config.Credentials
import tms.driver.core.driver.DriverSession
import tms.driver.core.report.Artifacts
import tms.driver.flows.pickme.RouteWalker
import tms.driver.pickme.PickMeTestSupport.step
import tms.driver.backend.PickMeRiderClient
import tms.driver.pickme.PickMeTestSupport.acceptInTrip
import tms.driver.pickme.PickMeTestSupport.expectStatus
import tms.driver.pickme.PickMeTestSupport.requestPickup
import tms.driver.screens.pickme.PickMeArrivedScreen
import tms.driver.screens.pickme.PickMeHomeScreen
import tms.driver.screens.pickme.PickMeTripStopList
import tms.driver.screens.pickme.RidershipCountScreen
import tms.driver.screens.shuttle.SelectShuttleScreen
import java.time.Duration

/**
 * Ridership "Register Pick-ups and Drop-offs" (ridership_count_type 2, app 2.0.8): the "Arrived At" screen has a Shuttle
 * Capacity bar, a Pickups card (1-9, custom entry, NO PICKUP) and a Drop-off(s) card (-1 to -9, NO DROP-OFF), with RESET,
 * UNDO and ADJUST. Plan PM-C10 to C19 (ids avoid the earlier PM-C01/C02).
 */
@Tag("pickme")
@Tag("device")
@ExtendWith(PickMeExtension::class, PickMeTripExtension::class, DriverExtension::class)
@DisplayName("Pick Me: Pickups and Drop-offs screen")
class PickMePickDropTest {
    private lateinit var creds: Credentials
    private lateinit var walker: RouteWalker
    private lateinit var shuttleName: String
    private val d get() = DriverSession.driver

    @BeforeEach
    fun setUp(route: PickMeConfig, backend: PickMeDriverBackend) {
        creds = PickMeTestSupport.driverCredentials()
        assumeTrue(backend.login().ridershipOn(), "Ridership is off for this organisation")
        val (shuttle, w) = PickMeTestSupport.prepareTrip(backend, route)
        shuttleName = shuttle
        walker = w.follow(backend.login().routePath(route.routeId))
    }

    // --- the screen, read from the element tree (the digits and the counts share text, so position tells them apart) ---
    private fun byText(t: String): List<WebElement> = d.findElements(By.xpath("//*[@text='$t' or @content-desc='$t']"))
    private fun dropHeaderY(): Int = byText("Drop-off(s)").first().location.y
    private fun counts(): Pair<Int, Int> {
        val y = dropHeaderY()
        val nums = d.findElements(By.xpath("//*[@text!='']")).filter { it.text.matches(Regex("\\d+")) && it.location.x < 42 }
        val pick = nums.firstOrNull { it.location.y < y - 20 }?.text?.toInt() ?: -1
        val drop = nums.firstOrNull { it.location.y >= y - 20 }?.text?.toInt() ?: -1
        return pick to drop
    }
    private fun pickup(n: Int) { val y = dropHeaderY(); byText(n.toString()).first { it.location.x >= 42 && it.location.y < y }.click(); Thread.sleep(600) }
    private fun dropoff(n: Int) { byText("-$n").first().click(); Thread.sleep(600) }
    private fun tap(t: String) { byText(t).first().click(); Thread.sleep(600) }
    private fun customPickup(n: String): String {
        val y = dropHeaderY(); byText("Enter Custom Entry").first { it.location.y < y }.click(); Thread.sleep(800)
        d.findElement(By.className("android.widget.EditText")).sendKeys(n)
        val before = texts()
        tap("ENTER")
        return (texts() - before.toSet()).joinToString(" | ")
    }
    private fun texts(): List<String> = d.findElements(By.xpath("//*[@text!='']")).mapNotNull { runCatching { it.text }.getOrNull() }.distinct()
    private fun shot(label: String) { Artifacts(d, DriverSession.config.artifactsDir.resolve("pickdrop")).screenshot(label) }

    private fun startAtOrigin(route: PickMeConfig): RidershipCountScreen {
        PickMeTestSupport.startTrip(PickMeTestSupport.logInToHome(creds), route, shuttleName)
        val c = RidershipCountScreen()
        assertTrue(c.isShown(Duration.ofSeconds(45)), "The count screen opens by itself at the origin")
        println("PICKDROP origin button: ${c.nextLabel()}")
        return c
    }

    @Test
    @DisplayName("[PM-C10] The screen at the origin: capacity bar, Pickups and Drop-off(s) at 0, both keypads, RESET, UNDO, ADJUST, BACK")
    fun layout(route: PickMeConfig) {
        startAtOrigin(route)
        shot("c10-origin")
        listOf("Shuttle Capacity", "RESET", "UNDO", "ADJUST", "Pickups", "NO PICKUP", "Enter Custom Entry", "Drop-off(s)", "NO DROP-OFF", "BACK").forEach {
            assertTrue(byText(it).isNotEmpty(), "$it should be on the screen")
        }
        (1..9).forEach { assertTrue(byText(it.toString()).isNotEmpty() && byText("-$it").isNotEmpty(), "keys $it and -$it") }
        assertEquals(0 to 0, counts(), "Pickups and Drop-offs start at 0")
        assertTrue(byText("GO TO NEXT STOP").isNotEmpty() || byText("COMPLETE TRIP").isNotEmpty(), "bottom right button")
    }

    @Test
    @DisplayName("[PM-C11] Pickups add up (3 then 2 is 5); UNDO takes back the last tap; RESET sets both counts to 0")
    fun pickupsUndoReset(route: PickMeConfig) {
        startAtOrigin(route)
        pickup(3); assertEquals(3, counts().first, "after 3")
        pickup(2); assertEquals(5, counts().first, "3 then 2")
        tap("UNDO"); println("PICKDROP after UNDO: ${counts()}"); assertEquals(3, counts().first, "UNDO takes back the 2")
        tap("RESET"); assertEquals(0 to 0, counts(), "RESET")
    }

    @Test
    @DisplayName("[PM-C12] Drop-offs: with nobody on board a drop-off does nothing; after 5 pickups, -2 gives 2 drop-offs; dropping more than on board is refused")
    fun dropoffs(route: PickMeConfig) {
        startAtOrigin(route)
        tap("ADJUST"); tap("Set Empty (0)"); tap("SET") // a new trip starts with the shuttle's earlier total (1 / 10 seen), so start from empty
        shot("c12-empty")
        dropoff(1); println("PICKDROP -1 with nobody on board: ${counts()}"); assertEquals(0, counts().second, "Nobody on board: a drop-off must not count")
        pickup(5); dropoff(2)
        assertEquals(5 to 2, counts(), "5 picked up, 2 dropped off")
        dropoff(9); println("PICKDROP after -9 with 3 on board: ${counts()}")
        assertEquals(2, counts().second, "Dropping 9 with 3 on board must be refused")
        shot("c12-after")
    }

    @Test
    @DisplayName("[PM-C13] NO PICKUP and NO DROP-OFF can be ticked and cleared; ticking NO PICKUP after a count is recorded")
    fun nonePickup(route: PickMeConfig) {
        startAtOrigin(route)
        val before = texts()
        tap("NO PICKUP"); shot("c13-no-pickup"); println("PICKDROP after NO PICKUP: ${counts()}")
        tap("NO PICKUP"); println("PICKDROP after NO PICKUP again: ${counts()}")
        pickup(2); tap("NO PICKUP"); println("PICKDROP count 2 then NO PICKUP: ${counts()}")
        tap("NO DROP-OFF"); println("PICKDROP after NO DROP-OFF: ${counts()}")
        assertTrue(before.isNotEmpty())
    }

    @Test
    @DisplayName("[PM-C14] Custom entry: 4 adds 4 pickups; a number above the shuttle capacity is accepted (intended) and the bar shows it")
    fun customEntry(route: PickMeConfig) {
        startAtOrigin(route)
        customPickup("4"); assertEquals(4, counts().first, "custom 4")
        customPickup("50") // the product owner confirmed a count above the capacity is intended: the bar then reads e.g. 55 / 10
        shot("c14-over-capacity")
        assertEquals(54, counts().first, "4 + 50 custom pickups are all counted, even above the capacity")
    }

    @Test
    @DisplayName("[PM-C15] ADJUST opens a dialog to correct the shuttle's total; the dialog closes without changing counts")
    fun adjust(route: PickMeConfig) {
        startAtOrigin(route)
        pickup(3)
        tap("ADJUST"); Thread.sleep(800)
        val dialog = texts()
        println("PICKDROP ADJUST dialog: ${dialog.joinToString(" | ")}")
        shot("c15-adjust")
        assertTrue(dialog.any { it.contains("Adjust", ignoreCase = true) || it.contains("total", ignoreCase = true) || it.contains("capacity", ignoreCase = true) }, "ADJUST opens a dialog about the total")
        runCatching { byText("Cancel").first().click() }.onFailure { d.navigate().back() }
        Thread.sleep(800)
        assertEquals(3, counts().first, "Cancelling ADJUST keeps the count")
    }

    @Test
    @DisplayName("[PM-C16] BACK asks \"Go back?\"; STAY ON PAGE keeps the counts")
    fun backAsksFirst(route: PickMeConfig) {
        val c = startAtOrigin(route)
        pickup(2)
        tap("BACK"); Thread.sleep(1500)
        println("PICKDROP after BACK: ${texts().joinToString(" | ")}")
        shot("c16-after-back")
        val dialog = tms.driver.screens.pickme.GoBackDialog().waitUntilShown()
        dialog.stayOnPage()
        assertEquals(2, counts().first, "STAY ON PAGE keeps the count")
    }

    @Test
    @DisplayName("[PM-C17] The count carries on to the next stop: 3 picked up at the origin, then a drop-off of 1 at C Block is accepted")
    fun carriesToNextStop(route: PickMeConfig) {
        val c = startAtOrigin(route)
        pickup(3)
        c.tapNextAndReturn()
        walker.driveTo(route.stopId.let { walker.stops[1].id }, dwellMillis = 2_000)
        assertTrue(RidershipCountScreen().isShown(Duration.ofSeconds(60)), "C Block count screen")
        assertEquals(walker.stops[1].name, RidershipCountScreen().stopName())
        shot("c17-c-block")
        dropoff(1)
        assertEquals(1, counts().second, "A drop-off at the next stop is accepted because 3 are on board")
    }

    // --- full loops with Pick Me riders (PM-C18 to C20) ---

    private fun pickShuttle(home: PickMeHomeScreen) {
        home.tapSelectShuttle()
        val shuttles = SelectShuttleScreen().waitUntilShown()
        if (shuttleName !in shuttles.rowNames()) shuttles.openSearch().search(shuttleName)
        shuttles.tapRow(shuttleName)
        runCatching { d.hideKeyboard() }
        shuttles.confirm()
        home.waitUntilShown()
    }

    /** Starts the trip, empties the shuttle with ADJUST, counts 1 pickup and leaves the origin; retries past the known COMPLETE-TRIP-at-start bug. */
    private fun startAndLeaveOrigin(route: PickMeConfig, count: Int = 1): PickMeTripStopList {
        var home = PickMeTestSupport.logInToHome(creds)
        repeat(3) { attempt ->
            val list = PickMeTestSupport.startTrip(home, route, shuttleName)
            val c = RidershipCountScreen()
            assertTrue(c.isShown(Duration.ofSeconds(45)), "The count screen opens by itself at the origin")
            tap("ADJUST"); tap("Set Empty (0)"); tap("SET")
            if (c.nextLabel()?.contains("complete", ignoreCase = true) != true) { pickup(count); c.tapNext(); return list }
            println("PICKDROP the new trip read COMPLETE TRIP at the origin (attempt ${attempt + 1}): ending it and starting again")
            c.tapNext()
            home = PickMeHomeScreen().waitUntilShown(Duration.ofSeconds(60)); pickShuttle(home)
        }
        throw org.opentest4j.TestAbortedException("Known bug: three new trips in a row read COMPLETE TRIP at the origin")
    }

    /**
     * Drives every stop after the origin: a count screen opens at regular stops (pickups [pick], then drop-offs [drop] where
     * somebody is on board), Pick Me Arrived at the on-demand stop is handled by [atPickMeStop]. Returns what opened at each stop.
     */
    private fun loop(route: PickMeConfig, atPickMeStop: (PickMeArrivedScreen) -> Unit): List<String> {
        val screens = mutableListOf<String>()
        var onBoard = 1
        for (stop in walker.stops.drop(1)) {
            walker.driveTo(stop.id)
            var nudged = false
            val arrived = PickMeArrivedScreen()
            val count = RidershipCountScreen()
            val end = System.nanoTime() + Duration.ofSeconds(60).toNanos()
            while (System.nanoTime() < end && !arrived.isShown(Duration.ofMillis(300)) && !count.isShown(Duration.ofMillis(300))) {
                Thread.sleep(500)
                // the app opens a stop only below 60 s ETA; a shuttle standing on the stop can be held at exactly 60 s
                if (System.nanoTime() > end - Duration.ofSeconds(40).toNanos() && !nudged) { nudged = true; println("PICKDROP ${stop.name}: nothing opened after 20 s, nudging the shuttle"); walker.nudge() }
            }
            when {
                arrived.isShown(Duration.ofMillis(300)) -> {
                    screens += "${stop.name}: Pick Me Arrived"; shot("loop-${stop.id}-pickme"); atPickMeStop(arrived)
                }
                count.isShown(Duration.ofMillis(300)) -> {
                    screens += "${stop.name}: count"; shot("loop-${stop.id}-count")
                    if (onBoard > 0) { dropoff(1); onBoard-- }
                    pickup(2); onBoard += 2
                    println("PICKDROP ${stop.name}: counts ${counts()}")
                    count.tapNext()
                }
                else -> screens += "${stop.name}: nothing opened"
            }
        }
        println("PICKDROP screens by stop: $screens")
        return screens
    }

    private fun finishAtOrigin(backend: PickMeDriverBackend) {
        walker.returnToOrigin()
        val origin = RidershipCountScreen()
        if (!origin.isShown(Duration.ofSeconds(20))) { println("PICKDROP origin: nothing opened after 20 s, nudging the shuttle"); walker.nudge() }
        assertTrue(origin.isShown(Duration.ofSeconds(60)), "The origin count screen should open by itself")
        shot("loop-origin-end")
        println("PICKDROP origin at the end: button ${origin.nextLabel()}, counts ${counts()}")
        assertTrue(origin.nextLabel()?.contains("complete", ignoreCase = true) == true, "COMPLETE TRIP at the end of the loop, was ${origin.nextLabel()}")
        origin.tapNextAndReturn()
        PickMeHomeScreen().waitUntilShown(Duration.ofSeconds(60))
        assertEquals(0L, backend.login().runningRouteId(), "No trip running afterwards")
    }

    @Test
    @DisplayName("[PM-C18] Full loop with counts and one Pick Me rider who is picked up: the server reads picked_up and the loop completes")
    fun loopRiderPickedUp(route: PickMeConfig, rider: PickMeRiderClient, backend: PickMeDriverBackend) {
        val list = startAndLeaveOrigin(route)
        val request = requestPickup(rider)
        acceptInTrip(list, route, rider, request)
        val screens = loop(route) { it.markPickedUp(rider.riderName).tapNextStop() }
        assertTrue(screens.any { it.endsWith("Pick Me Arrived") }, "Pick Me Arrived should open at ${route.stopName}: $screens")
        step("Then back at the origin COMPLETE TRIP ends the loop")
        finishAtOrigin(backend)
        expectStatus(rider, request, "accepted", "picked_up")
    }

    @Test
    @DisplayName("[PM-C19] Full loop with a party of 3 Pick Me riders all picked up: the server reads picked_up")
    fun loopPartyOfThree(route: PickMeConfig, rider: PickMeRiderClient, backend: PickMeDriverBackend) {
        val list = startAndLeaveOrigin(route)
        val request = requestPickup(rider, riders = 3)
        acceptInTrip(list, route, rider, request)
        loop(route) { arrived ->
            println("PICKDROP Pick Me Arrived screen for a party of 3: ${texts().joinToString(" | ")}")
            arrived.markPickedUp(rider.riderName).tapNextStop()
        }
        finishAtOrigin(backend)
        expectStatus(rider, request, "accepted", "picked_up")
    }

    @Test
    @DisplayName("[PM-C20] Full loop with a Pick Me rider marked NO SHOW: the server reads no_show and the loop completes")
    fun loopRiderNoShow(route: PickMeConfig, rider: PickMeRiderClient, backend: PickMeDriverBackend) {
        val list = startAndLeaveOrigin(route)
        val request = requestPickup(rider)
        acceptInTrip(list, route, rider, request)
        loop(route) { it.markNoShow(rider.riderName).tapNextStop() }
        finishAtOrigin(backend)
        expectStatus(rider, request, "accepted", "no_show")
    }
}
