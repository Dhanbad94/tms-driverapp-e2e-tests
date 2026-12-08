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
import tms.driver.backend.PickMeConfig
import tms.driver.backend.PickMeDriverClient
import tms.driver.backend.PickMeDriverConfig
import tms.driver.backend.PickMeRiderClient
import tms.driver.base.DriverExtension
import tms.driver.core.config.Credentials
import tms.driver.core.config.EnvConfig
import tms.driver.pickme.PickMeTestSupport.expectStatus
import tms.driver.pickme.PickMeTestSupport.logInToHome
import tms.driver.pickme.PickMeTestSupport.requestPickup
import tms.driver.pickme.PickMeTestSupport.step
import tms.driver.screens.pickme.FixedRouteTripScreen
import tms.driver.screens.pickme.PickMeHomeScreen
import tms.driver.screens.pickme.StartTripPopup
import tms.driver.screens.trip.ConfirmShuttleDialog
import java.time.Duration

/**
 * A request accepted on Home before the trip (plan PM-C01, C02) and what an accepted request does to other routes (PM-F30).
 *
 * PM-C02 logs the second Pick Me driver (3657) in through the driver API, which signs that driver out of any app. It runs
 * only with TMS_PICKME_DRIVER2_PHONE / _PASSCODE set and TMS_PICKME_ALLOW_DRIVER2=yes (plan decision 3).
 */
@Tag("pickme")
@Tag("device")
@ExtendWith(PickMeTripExtension::class, DriverExtension::class, PickMeExtension::class)
@DisplayName("Pick Me: accepted on Home, then started")
class PickMeAcceptedFromHomeTest {
    private lateinit var creds: Credentials
    private lateinit var shuttleName: String

    @BeforeEach
    fun setUp(route: PickMeConfig, backend: PickMeDriverBackend) {
        creds = PickMeTestSupport.driverCredentials()
        shuttleName = PickMeTestSupport.prepareTrip(backend, route).first
    }

    /** Requests a pickup and accepts it from Home (REVIEW, ASSIGN TO SELF, CONFIRM). */
    private fun acceptOnHome(home: PickMeHomeScreen, rider: PickMeRiderClient) = requestPickup(rider).also { request ->
        assertNotNull(home.waitForNewRequestBox(), "New On-Demand Request box")
        home.openReview().waitForRider(rider.riderName).tapAssignToSelf(rider.riderName).tapConfirm()
        assertNotNull(home.waitForAcceptedBox(), "On-Demand Request Accepted box")
        expectStatus(rider, request, "accepted", "waiting")
    }

    @Test
    @DisplayName("[PM-C01] Accepted on Home, then START TRIP: the trip's stop list carries the rider at the on-demand stop")
    fun acceptedThenStarted(route: PickMeConfig, rider: PickMeRiderClient) {
        step("Given the driver accepted a request on Home")
        val home = logInToHome(creds)
        val request = acceptOnHome(home, rider)

        step("When they start the trip on ${route.routeName}")
        val list = PickMeTestSupport.startTrip(home, route, shuttleName)

        step("Then ${route.stopName} carries the rider's accepted chip and no pending box")
        assertTrue(list.waitForRiderChip(rider.riderName), "The accepted rider should be on the stop list")
        assertFalse(list.isPendingBoxShown(route.stopName), "No pending box: the request is already accepted")
        assertEquals("waiting", rider.read(request).pickupState)
    }

    @Test
    @DisplayName("[PM-C02] Another driver accepts the request: it leaves this driver's Home")
    fun otherDriverAccepts(rider: PickMeRiderClient) {
        assumeTrue(System.getenv("TMS_PICKME_ALLOW_DRIVER2") == "yes", "Driver 3657 may not be logged in by API (plan decision 3)")
        val driver2 = PickMeDriverConfig.fromEnvironment(EnvConfig.resolveEnvName(), "TMS_PICKME_DRIVER2")
        assumeTrue(driver2 != null, "TMS_PICKME_DRIVER2_PHONE / _PASSCODE and the gateway are not set")

        val home = logInToHome(creds)
        val request = requestPickup(rider)
        assertNotNull(home.waitForNewRequestBox())

        step("When the second Pick Me driver accepts it")
        val accepted = PickMeDriverClient.login(driver2!!).pickMeAction(request.uid, action = 1)
        assertTrue(accepted.ok, "pick-me-action accept by driver 2: ${accepted.code} ${accepted.message}")

        step("Then the request leaves this driver's Home")
        assertTrue(home.waitForNoRequestBox(Duration.ofSeconds(45)), "The box should go: ${home.requestBoxText()}")
        expectStatus(rider, request, "accepted")
    }

    @Test
    @DisplayName("[PM-F30] With an accepted Pick Me rider, starting a trip on another route is refused")
    fun acceptedRiderBlocksOtherRoute(route: PickMeConfig, rider: PickMeRiderClient, backend: PickMeDriverBackend) {
        val otherRoute = System.getenv("TMS_PICKME_OTHER_ROUTE_NAME") ?: "Lt. Vijyant Thapar Marg".takeIf { EnvConfig.resolveEnvName() == "staging" }
        assumeTrue(otherRoute != null, "TMS_PICKME_OTHER_ROUTE_NAME is not set")

        val home = logInToHome(creds)
        acceptOnHome(home, rider)

        step("When the driver starts a trip on $otherRoute")
        home.tapStartTrip(otherRoute!!)
        val popup = StartTripPopup()
        when (popup.titleOrNull()) {
            StartTripPopup.TAKE_OVER_TITLE -> { popup.dismiss(); assumeTrue(false, "$otherRoute's next trip is another driver's") }
            StartTripPopup.SEPARATE_TITLE -> popup.startSeparateTrip()
        }
        ConfirmShuttleDialog().waitUntilShown().confirm()

        step("Then no trip runs on $otherRoute")
        val trip = FixedRouteTripScreen()
        val running = runCatching { trip.waitUntilRunning(Duration.ofSeconds(30)); true }.getOrDefault(false)
        val serverRoute = backend.login().runningRouteId()
        assertFalse(running && serverRoute != 0L && serverRoute != route.routeId,
            "A trip started on $otherRoute (server route $serverRoute) although a Pick Me rider on ${route.routeName} is accepted")
    }
}
