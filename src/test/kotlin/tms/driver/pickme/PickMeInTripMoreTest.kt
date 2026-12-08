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
import tms.driver.flows.pickme.RouteWalker
import tms.driver.pickme.PickMeTestSupport.acceptInTrip
import tms.driver.pickme.PickMeTestSupport.expectStatus
import tms.driver.pickme.PickMeTestSupport.requestPickup
import tms.driver.pickme.PickMeTestSupport.step
import tms.driver.pickme.PickMeTestSupport.waitUntil
import tms.driver.screens.pickme.FixedRouteTripScreen
import tms.driver.screens.pickme.PickMeArrivedScreen
import tms.driver.screens.pickme.PickMeReasonSheet
import tms.driver.screens.pickme.PickMeTripStopList
import java.time.Duration

/**
 * More of Pick Me during a running trip (plan PM-B09, B10, B12) and its corner cases (PM-F20 to F26): reject in the trip,
 * the rider cancelling, the trip screen's banner, and the Pick Me Arrived edge cases (STAY ON PAGE, changing a mark,
 * two riders, system back). Same set-up and clean-up as [PickMeInTripTest].
 */
@Tag("pickme")
@Tag("device")
@ExtendWith(PickMeTripExtension::class, DriverExtension::class, PickMeExtension::class)
@DisplayName("Pick Me: more requests during a trip, and corner cases")
class PickMeInTripMoreTest {
    private lateinit var creds: Credentials
    private lateinit var walker: RouteWalker
    private lateinit var shuttleName: String

    @BeforeEach
    fun setUp(route: PickMeConfig, backend: PickMeDriverBackend) {
        creds = PickMeTestSupport.driverCredentials()
        val (shuttle, w) = PickMeTestSupport.prepareTrip(backend, route)
        shuttleName = shuttle
        walker = w
    }

    private fun startTrip(route: PickMeConfig): PickMeTripStopList =
        PickMeTestSupport.startTrip(PickMeTestSupport.logInToHome(creds), route, shuttleName)

    private fun arrive(list: PickMeTripStopList, route: PickMeConfig): PickMeArrivedScreen {
        walker.driveTo(route.stopId)
        list.openMap()
        assertTrue(list.isArriveShown(Duration.ofSeconds(60)), "The map card should offer arrival at ${route.stopName}")
        return list.tapArrive()
    }

    @Test
    @DisplayName("[PM-B09] REJECT during a trip with a reason: the request leaves the stop and the server reads rejected")
    fun rejectDuringTrip(route: PickMeConfig, rider: PickMeRiderClient) {
        val list = startTrip(route)
        val request = requestPickup(rider)
        assertNotNull(list.waitForPendingBox(route.stopName))

        step("When the driver opens the request from the stop and rejects it as 'Shuttle is Full'")
        val reasons = list.tapAccept(route.stopName).waitForRider(rider.riderName).tapReject(rider.riderName).waitUntilShown()
        assertEquals(PickMeReasonSheet.REASONS, reasons.options(), "The same four reasons as on Home")
        reasons.choose(PickMeReasonSheet.SHUTTLE_FULL).tapDone()

        step("Then the pending box and the rider leave the stop, and the server reads rejected")
        expectStatus(rider, request, "rejected")
        assertTrue(waitUntil { !list.isPendingBoxShown(route.stopName) }, "The pending box should go")
    }

    @Test
    @DisplayName("[PM-B10] The rider cancels an accepted request during the trip: the rider leaves the stop list")
    fun riderCancelsAccepted(route: PickMeConfig, rider: PickMeRiderClient) {
        val list = startTrip(route)
        val request = requestPickup(rider)
        acceptInTrip(list, route, rider, request)
        assertTrue(list.waitForRiderChip(rider.riderName), "Accepted chip")

        step("When the rider cancels")
        rider.cancel(request)

        step("Then the rider's chip leaves ${route.stopName} and the server reads cancelled")
        assertTrue(list.waitForRiderChipGone(rider.riderName), "The chip should leave the stop list")
        expectStatus(rider, request, "cancelled")
    }

    @Test
    @DisplayName("[PM-F20] The rider cancels a pending request during the trip: the pending box goes")
    fun riderCancelsPending(route: PickMeConfig, rider: PickMeRiderClient) {
        val list = startTrip(route)
        val request = requestPickup(rider)
        assertNotNull(list.waitForPendingBox(route.stopName))

        step("When the rider cancels before the driver acts")
        rider.cancel(request)

        step("Then the pending box and chip leave the stop")
        assertTrue(waitUntil(Duration.ofSeconds(45)) { !list.isPendingBoxShown(route.stopName) }, "The pending box should go")
        assertFalse(list.isRiderChipShown(rider.riderName), "No chip left for the rider")
    }

    @Test
    @DisplayName("[PM-B12] The trip screen shows the Pick Me banner for its route; VIEW opens the sheet with the rider")
    fun bannerOnTripScreen(route: PickMeConfig, rider: PickMeRiderClient) {
        val list = startTrip(route)

        step("When a rider asks for a pickup on the trip's route")
        requestPickup(rider)

        step("Then the banner names the route, and VIEW opens the sheet with the rider")
        assertEquals("You have On-Demand Request at ${route.routeName}", list.bannerText())
        val sheet = list.tapBannerView().waitForRider(rider.riderName)
        assertTrue(sheet.isStopShown(route.stopName), "The sheet should group the rider under ${route.stopName}")
        sheet.close()
    }

    @Test
    @DisplayName("[PM-F21] Pick Me Arrived: BACK then STAY ON PAGE keeps the mark, which is then sent")
    fun stayOnPageKeepsMark(route: PickMeConfig, rider: PickMeRiderClient) {
        val list = startTrip(route)
        val request = requestPickup(rider)
        acceptInTrip(list, route, rider, request)
        val arrived = arrive(list, route)

        step("When the driver marks PICKED UP, taps BACK and then STAY ON PAGE")
        arrived.markPickedUp(rider.riderName)
        arrived.tapBack().stayOnPage()

        step("Then the screen and the mark stay, and GO TO NEXT STOP sends picked_up")
        assertTrue(arrived.isShown(), "Still on Pick Me Arrived")
        assertTrue(arrived.isNextStopEnabled(), "The mark should still count")
        arrived.tapNextStop()
        expectStatus(rider, request, "accepted", "picked_up")
    }

    @Test
    @DisplayName("[PM-F22] Pick Me Arrived: changing PICKED UP to NO SHOW before leaving sends no_show")
    fun changeMarkBeforeLeaving(route: PickMeConfig, rider: PickMeRiderClient) {
        val list = startTrip(route)
        val request = requestPickup(rider)
        acceptInTrip(list, route, rider, request)
        val arrived = arrive(list, route)

        step("When the driver ticks PICKED UP, then NO SHOW, and goes on")
        arrived.markPickedUp(rider.riderName).markNoShow(rider.riderName)
        assertTrue(arrived.isNoShow(rider.riderName), "NO SHOW should be ticked")
        assertFalse(arrived.isPickedUp(rider.riderName), "Only one box per rider (radio)")
        arrived.tapNextStop()

        step("Then the server reads the last mark, no_show")
        expectStatus(rider, request, "accepted", "no_show")
    }

    @Test
    @DisplayName("[PM-F23] Two riders at the stop: GO TO NEXT STOP waits for both; mixed marks reach the server per rider")
    fun twoRidersMixedMarks(route: PickMeConfig, rider: PickMeRiderClient, second: SecondPickMeRider) {
        val list = startTrip(route)
        val first = requestPickup(rider)
        acceptInTrip(list, route, rider, first)
        val other = requestPickup(second.client)
        acceptInTrip(list, route, second.client, other)
        val arrived = arrive(list, route)

        step("Then Pick Me Arrived lists both riders")
        assertTrue(arrived.isRiderShown(rider.riderName) && arrived.isRiderShown(second.client.riderName), "Both riders")

        step("When only the first is marked, GO TO NEXT STOP stays off")
        arrived.markPickedUp(rider.riderName)
        assertFalse(arrived.isNextStopEnabled(), "Every rider must be marked first")

        step("When the second is marked NO SHOW, the driver can go on, and each rider gets their own state")
        arrived.markNoShow(second.client.riderName)
        assertTrue(arrived.isNextStopEnabled())
        arrived.tapNextStop()
        expectStatus(rider, first, "accepted", "picked_up")
        expectStatus(second.client, other, "accepted", "no_show")
    }

    @Test
    @DisplayName("[PM-F24] System back on Pick Me Arrived asks 'Go back?' like BACK")
    fun systemBackAsks(route: PickMeConfig, rider: PickMeRiderClient) {
        val list = startTrip(route)
        val request = requestPickup(rider)
        acceptInTrip(list, route, rider, request)
        val arrived = arrive(list, route)

        step("When the driver presses the system back key")
        DriverSession.driver.navigate().back()

        step("Then 'Go back?' asks first; GO BACK returns to the trip with the rider still waiting")
        tms.driver.screens.pickme.GoBackDialog().waitUntilShown().goBack()
        assertTrue(FixedRouteTripScreen().waitUntilShown().isRunning())
        assertFalse(arrived.isShown(Duration.ofSeconds(1)))
        assertEquals("waiting", rider.read(request).pickupState)
    }

    @Test
    @DisplayName("[PM-F25] GO TO NEXT STOP is off while the only rider is unmarked")
    fun nextStopOffUntilMarked(route: PickMeConfig, rider: PickMeRiderClient) {
        val list = startTrip(route)
        val request = requestPickup(rider)
        acceptInTrip(list, route, rider, request)
        val arrived = arrive(list, route)

        step("Then GO TO NEXT STOP is off, and tapping it sends nothing")
        assertFalse(arrived.isNextStopEnabled())
        runCatching { arrived.tapNextStop() }
        assertTrue(arrived.isShown(), "Still on Pick Me Arrived")
        assertEquals("waiting", rider.read(request).pickupState)
    }

    @Test
    @DisplayName("[PM-F26] Party of three: the stop chip and Pick Me Arrived show 3")
    fun partyOfThree(route: PickMeConfig, rider: PickMeRiderClient) {
        val list = startTrip(route)
        val request = requestPickup(rider, riders = 3)

        step("Then the sheet shows the party size 3")
        assertNotNull(list.waitForPendingBox(route.stopName))
        val sheet = list.tapAccept(route.stopName).waitForRider(rider.riderName)
        assertEquals("3", sheet.partySizeText(rider.riderName))
        sheet.tapAssignToSelf(rider.riderName).tapConfirm()
        expectStatus(rider, request, "accepted", "waiting")

        step("And Pick Me Arrived lists the rider with 3")
        val arrived = arrive(list, route)
        assertTrue(arrived.isRiderShown(rider.riderName))
        arrived.markPickedUp(rider.riderName).tapNextStop()
        expectStatus(rider, request, "accepted", "picked_up")
    }
}
