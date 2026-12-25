package tms.driver.pickme

import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.openqa.selenium.By
import tms.driver.backend.PickMeConfig
import tms.driver.backend.PickMeRiderClient
import tms.driver.base.DriverExtension
import tms.driver.core.config.Credentials
import tms.driver.core.driver.DriverSession
import tms.driver.core.report.Artifacts
import tms.driver.flows.pickme.RouteWalker
import tms.driver.pickme.PickMeTestSupport.acceptInTrip
import tms.driver.pickme.PickMeTestSupport.arriveAtPickMeStop
import tms.driver.pickme.PickMeTestSupport.expectStatus
import tms.driver.pickme.PickMeTestSupport.requestPickup
import java.time.Duration

/**
 * A new Pick Me request arrives while the driver is on the Arrived screen (app build of 16 Dec): the banner's VIEW opens the
 * pickup sheet and the driver accepts there, for the same stop (PM-N01) and for a different stop (PM-N02).
 */
@Tag("pickme")
@Tag("device")
@ExtendWith(PickMeExtension::class, PickMeTripExtension::class, DriverExtension::class)
@DisplayName("Pick Me: new request while on the Arrived screen")
class PickMeArrivedNewRequestTest {
    private lateinit var creds: Credentials
    private lateinit var walker: RouteWalker
    private lateinit var shuttleName: String
    private val d get() = DriverSession.driver

    @BeforeEach
    fun setUp(route: PickMeConfig, backend: PickMeDriverBackend) {
        creds = PickMeTestSupport.driverCredentials()
        PickMeTestSupport.assumeRidershipOff(backend)
        val (shuttle, w) = PickMeTestSupport.prepareTrip(backend, route)
        shuttleName = shuttle
        walker = w.follow(backend.login().routePath(route.routeId))
    }

    private fun texts() = d.findElements(By.xpath("//*[@text!='']")).mapNotNull { runCatching { it.text }.getOrNull() }.distinct()
    private fun snap(label: String) {
        println("NEWREQ [$label] ${texts().joinToString(" | ")}")
        Artifacts(d, DriverSession.config.artifactsDir.resolve("arrived-new-request")).screenshot(label)
    }
    private fun find(text: String, seconds: Long): Boolean {
        val end = System.nanoTime() + Duration.ofSeconds(seconds).toNanos()
        while (System.nanoTime() < end) {
            if (d.findElements(By.xpath("//*[starts-with(@text,'$text')]")).isNotEmpty()) return true
            Thread.sleep(700)
        }
        return false
    }
    private fun tap(text: String) { d.findElement(By.xpath("//*[@text='$text']")).click(); Thread.sleep(1500) }

    @Test
    @DisplayName("[PM-N01] Same stop: a new request while on Pick Me Arrived is accepted from the sheet and joins the list; the first rider's mark is kept")
    fun sameStop(route: PickMeConfig, rider: PickMeRiderClient, second: SecondPickMeRider) {
        val other = second.client
        val list = PickMeTestSupport.startTrip(PickMeTestSupport.logInToHome(creds), route, shuttleName)
        val first = requestPickup(rider)
        acceptInTrip(list, route, rider, first)
        val arrived = arriveAtPickMeStop(list, walker, route)
        arrived.markPickedUp(rider.riderName)

        val request = requestPickup(other)
        val banner = find("You have On-Demand Request", 45)
        snap("n01-a-banner")
        assertTrue(banner, "The new-request banner should show on Pick Me Arrived")
        tap("VIEW")
        snap("n01-b-sheet")
        assertTrue(find(other.riderName, 15), "The sheet should list the new rider")
        d.findElement(By.xpath("//*[@text='${other.riderName}']/following::*[@text='ASSIGN TO SELF' or @text='ACCEPT'][1]")).click()
        Thread.sleep(1500)
        if (d.findElements(By.xpath("//*[@text='CONFIRM']")).isNotEmpty()) tap("CONFIRM")
        expectStatus(other, request, "accepted", "on_trip")
        snap("n01-c-accepted")
        if (d.findElements(By.xpath("//*[@text='PICK-UPS']")).isEmpty() || d.findElements(By.xpath("//*[@text='CONFIRM']")).isNotEmpty()) d.navigate().back()
        Thread.sleep(3000)
        snap("n01-d-back-on-arrived")
        assertTrue(arrived.isShown(Duration.ofSeconds(10)), "Still on Pick Me Arrived after accepting")
        assertTrue(arrived.isRiderShown(other.riderName), "The new rider should be on the Arrived list")
        assertTrue(arrived.isPickedUp(rider.riderName), "The first rider's PICKED UP mark should be kept")
        arrived.markPickedUp(other.riderName).tapNextStop()
        expectStatus(rider, first, "accepted", "picked_up")
        expectStatus(other, request, "accepted", "picked_up")
    }

    @Test
    @DisplayName("[PM-N02] Different stop: a request for Block C arrives while on Pick Me Arrived; it can be accepted there and is served at Block C, not here")
    fun differentStop(route: PickMeConfig, rider: PickMeRiderClient, backend: PickMeDriverBackend) {
        val blockC = walker.stops.first { it.name == "Block C" }
        val other = PickMeRiderClient(route.copy(riderPhone = PickMeExtension.SECOND_RIDER_PHONE, stopId = blockC.id, stopName = blockC.name))
        try {
            val list = PickMeTestSupport.startTrip(PickMeTestSupport.logInToHome(creds), route, shuttleName)
            val first = requestPickup(rider)
            acceptInTrip(list, route, rider, first)
            val arrived = arriveAtPickMeStop(list, walker, route)

            val request = requestPickup(other)
            val banner = find("You have On-Demand Request", 45)
            snap("n02-a-banner")
            expectStatus(other, request, "pending")
            if (!banner) {
                println("NEWREQ N02 no banner on Pick Me Arrived; checking the trip screen")
                arrived.markPickedUp(rider.riderName).tapNextStop()
                val box = list.waitForPendingBox(blockC.name)
                snap("n02-b-trip-after-leaving")
                println("NEWREQ N02 pending box for Block C on the trip screen: $box")
            }
            assertTrue(banner, "The banner should show for a request at another stop")
            tap("VIEW")
            snap("n02-b-sheet")
            assertTrue(find(other.riderName, 15), "The sheet should list the rider for Block C")
            d.findElement(By.xpath("//*[@text='${other.riderName}']/following::*[@text='ASSIGN TO SELF' or @text='ACCEPT'][1]")).click()
            Thread.sleep(1500)
            if (d.findElements(By.xpath("//*[@text='CONFIRM']")).isNotEmpty()) tap("CONFIRM")
            expectStatus(other, request, "accepted", "on_trip")
            snap("n02-c-accepted")
            if (d.findElements(By.xpath("//*[@text='PICK-UPS']")).isEmpty()) d.navigate().back()
            Thread.sleep(3000)
            snap("n02-d-back-on-arrived")
            assertTrue(arrived.isShown(Duration.ofSeconds(10)), "Still on Pick Me Arrived after accepting")
            assertTrue(!arrived.isRiderShown(other.riderName), "A rider of another stop must not be on this stop's list")
            arrived.markPickedUp(rider.riderName).tapNextStop()
            snap("n02-e-trip")
            assertNotNull(list.upcomingStopName())
            walker.driveTo(blockC.id)
            val opened = find("PICK-UPS", 60)
            snap("n02-f-block-c")
            assertTrue(opened, "Pick Me Arrived should open by itself at Block C")
            assertTrue(find(other.riderName, 5), "The Block C rider is listed at Block C")
            tms.driver.screens.pickme.PickMeArrivedScreen().markPickedUp(other.riderName).tapNextStop()
            expectStatus(other, request, "accepted", "picked_up")
        } finally {
            runCatching { backend.login().finishOpenTrip(route.routeId) } // a rider cannot cancel while the trip runs
            runCatching { other.cancelEverythingCreated() }
        }
    }
}
