package tms.driver.pickme

import io.qameta.allure.Allure
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import tms.driver.backend.CreatedPickMe
import tms.driver.backend.PickMeConfig
import tms.driver.backend.PickMeRiderClient
import tms.driver.base.DriverExtension
import tms.driver.core.config.Credentials
import tms.driver.core.device.Adb
import tms.driver.core.driver.DriverSession
import tms.driver.core.wait.Toasts
import tms.driver.flows.LoginFlow
import tms.driver.screens.pickme.PickMeHomeScreen
import tms.driver.screens.pickme.PickMeReasonSheet
import tms.driver.screens.pickme.PickMeReviewSheet
import java.time.Duration

/**
 * Fixed Route Pick Me, driver side: a rider's request reaching the driver app on Home, and the driver rejecting it,
 * assigning it to themself, and moving it back to the queue. Driver app v2.0.7 (versionCode 135) and later.
 *
 * Each test logs in the Pick Me driver (TMS_PICKME_DRIVER_PHONE / _PASSCODE), then creates its own request through the
 * rider API with a unique rider name, and checks both the app and the server's view of the request. The fixture cancels
 * every request afterwards.
 *
 * Shared-data rules: the Pick Me drivers (3656 / 3657) are shared with other suites and a login ends that driver's open
 * trip, so run one Pick Me session at a time. Never use "Pick Me Android Driver" (9205313838): it is reserved for a
 * long-running stale-trip test. Route 2499's schedule is never edited.
 *
 * Not asserted, because this build differs from the Figma design (roadmap cards for harleen.kaur, 2026-12-07): the
 * "Reject Request?" confirmation, the schedule impact box, the "Request Accepted by You" line, and the clipped
 * "ASSIGNED TO YOU" label (the full text is in the hierarchy, so the label check below still passes).
 */
@Tag("pickme")
@Tag("device")
@ExtendWith(DriverExtension::class, PickMeExtension::class)
@DisplayName("Pick Me: driver reviews, rejects, accepts and re-queues a request")
class PickMeRequestsTest {
    private lateinit var creds: Credentials

    @BeforeEach
    fun setUp() {
        val c = Credentials.fromEnvironment("TMS_PICKME_DRIVER")
        assumeTrue(c != null, "TMS_PICKME_DRIVER_PHONE / TMS_PICKME_DRIVER_PASSCODE are not set, so this test is skipped")
        require(!c!!.phoneDigits().endsWith(RESERVED_DRIVER_PHONE)) {
            "Refusing to log in $RESERVED_DRIVER_PHONE: it is reserved for the 24-hour stale-trip test"
        }
        creds = c
        // DriverExtension puts the emulator in Chicago for the ASAP suite; the Pick Me routes are in Gurugram.
        runCatching { Adb(DriverSession.config.udid).setEmulatorLocation(ROUTE_AREA_LAT, ROUTE_AREA_LON) }
    }

    private fun step(text: String) = Allure.step(text)

    private fun logInToHome(): PickMeHomeScreen {
        LoginFlow(creds).loginToHome()
        return PickMeHomeScreen().waitUntilShown()
    }

    /** Logs in, creates a request and waits for it on Home; returns the request. */
    private fun requestOnHome(rider: PickMeRiderClient, home: PickMeHomeScreen = logInToHome()): CreatedPickMe {
        val request = rider.create()
        assertNotNull(home.waitForNewRequestBox(), "The route card should show a new On-Demand request box")
        return request
    }

    private fun openReview(home: PickMeHomeScreen, rider: PickMeRiderClient): PickMeReviewSheet =
        home.openReview().waitForRider(rider.riderName)

    @Test
    @DisplayName("[PM-DRV-001] A new request shows the banner, the card's request box and the rider in the review sheet")
    fun newRequestReachesDriver(rider: PickMeRiderClient, route: PickMeConfig) {
        step("Given the Pick Me driver is on Home with ${route.routeName} listed")
        val home = logInToHome()
        assertTrue(home.isRouteShown(route.routeName), "Home should list ${route.routeName}")

        step("When a rider asks to be picked up at ${route.stopName}")
        val request = rider.create()

        step("Then the card shows 'New On-Demand Request' and the banner names the route")
        val box = home.waitForNewRequestBox()
        assertNotNull(box, "The route card should show a new On-Demand request box")
        assertTrue(box!!.endsWith("New On-Demand Request"), "Request box text: '$box'")
        assertEquals("You have On-Demand Request at ${route.routeName}", home.bannerText(Duration.ofSeconds(10)))

        step("And REVIEW lists the stop and the rider with phone, Call Now, REJECT and ASSIGN TO SELF")
        val sheet = openReview(home, rider)
        assertTrue(sheet.isStopShown(route.stopName), "The sheet should show the stop ${route.stopName}")
        assertEquals("${route.riderCountryCode}-${route.riderPhone}", sheet.phoneText(rider.riderName))
        assertTrue(sheet.isCallNowShown(), "Call Now should be shown")
        assertTrue(sheet.isRejectShown(rider.riderName), "REJECT should be shown")
        assertTrue(sheet.isAssignToSelfShown(rider.riderName), "ASSIGN TO SELF should be shown")

        step("And only looking at it changes nothing: the request is still pending")
        sheet.close()
        assertEquals("pending", rider.read(request).status)
    }

    @Test
    @DisplayName("[PM-DRV-002] REJECT offers the four reasons; a listed reason rejects the request and clears the card")
    fun rejectWithListedReason(rider: PickMeRiderClient) {
        step("Given a new request is on Home")
        val home = logInToHome()
        val request = requestOnHome(rider, home)

        step("When the driver taps REJECT")
        val reasons = openReview(home, rider).tapReject(rider.riderName).waitUntilShown()

        step("Then Select Reason lists the four reasons with DONE")
        assertEquals(PickMeReasonSheet.REASONS, reasons.options())
        assertTrue(reasons.isDoneShown(), "DONE should be shown")

        step("When the driver picks '${PickMeReasonSheet.SHUTTLE_FULL}' and taps DONE")
        reasons.choose(PickMeReasonSheet.SHUTTLE_FULL).tapDone()

        step("Then the server shows the request rejected and the card's request box goes away")
        assertEquals("rejected", rider.waitForStatus(request, "rejected").status)
        assertTrue(home.waitForNoRequestBox(), "The request box should leave the card, but it shows '${home.requestBoxText()}'")
    }

    @Test
    @DisplayName("[PM-DRV-003] REJECT with 'Other' and a typed reason rejects the request")
    fun rejectWithOtherReason(rider: PickMeRiderClient) {
        step("Given a new request is on Home")
        val home = logInToHome()
        val request = requestOnHome(rider, home)

        step("When the driver rejects it with 'Other' and types a reason")
        openReview(home, rider).tapReject(rider.riderName).waitUntilShown()
            .chooseOther("Automation test reason").tapDone()

        step("Then the server shows the request rejected")
        assertEquals("rejected", rider.waitForStatus(request, "rejected").status)
    }

    @Test
    @DisplayName("[PM-DRV-004] ASSIGN TO SELF then CANCEL leaves the request pending and the buttons as they were")
    fun assignThenCancelKeepsRequestPending(rider: PickMeRiderClient) {
        step("Given a new request is open in the review sheet")
        val home = logInToHome()
        val request = requestOnHome(rider, home)
        val sheet = openReview(home, rider)

        step("When the driver taps ASSIGN TO SELF")
        sheet.tapAssignToSelf(rider.riderName)

        step("Then the row says ASSIGNED TO YOU and CONFIRM appears, but nothing is sent yet")
        assertTrue(sheet.isAssignedToYouShown(rider.riderName), "The row should say ASSIGNED TO YOU")
        assertTrue(sheet.isConfirmShown(), "CONFIRM should be shown")
        assertEquals("pending", rider.read(request).status)

        step("When the driver taps CANCEL")
        sheet.tapCancel()

        step("Then the sheet closes, the card still shows the request as new and the request is still pending")
        assertNotNull(home.waitForNewRequestBox(Duration.ofSeconds(10)), "The card should still show the new request box")
        assertEquals("pending", rider.read(request).status)

        step("And REVIEW offers ASSIGN TO SELF again")
        assertTrue(openReview(home, rider).isAssignToSelfShown(rider.riderName), "ASSIGN TO SELF should be shown again")
    }

    @Test
    @DisplayName("[PM-DRV-005] ASSIGN TO SELF and CONFIRM accepts the request; the card and sheet show it as accepted")
    fun assignAndConfirmAccepts(rider: PickMeRiderClient) {
        step("Given a new request is open in the review sheet")
        val home = logInToHome()
        val request = requestOnHome(rider, home)
        val sheet = openReview(home, rider)

        step("When the driver taps ASSIGN TO SELF, then CONFIRM")
        sheet.tapAssignToSelf(rider.riderName).tapConfirm()

        step("Then the server shows the request accepted, waiting for pickup")
        val state = rider.waitForStatus(request, "accepted", pickupState = "waiting")
        assertEquals("accepted" to "waiting", state.status to state.pickupState)

        step("And the card says 'On-Demand Request Accepted', and REVIEW offers Move Request to Queue")
        val box = home.waitForAcceptedBox()
        assertNotNull(box, "The card should show the accepted request box, but it shows '${home.requestBoxText()}'")
        assertTrue(openReview(home, rider).isMoveToQueueShown(rider.riderName, Duration.ofSeconds(5)), "Move Request to Queue should be shown")
    }

    @Test
    @DisplayName("[PM-DRV-006] Move Request to Queue with a reason puts an accepted request back to pending")
    fun moveAcceptedRequestToQueue(rider: PickMeRiderClient) {
        step("Given the driver has accepted a request")
        val home = logInToHome()
        val request = requestOnHome(rider, home)
        openReview(home, rider).tapAssignToSelf(rider.riderName).tapConfirm()
        assertEquals("accepted", rider.waitForStatus(request, "accepted").status)
        assertNotNull(home.waitForAcceptedBox(), "The card should show the accepted request box")

        step("When the driver taps Move Request to Queue, picks '${PickMeReasonSheet.SHUTTLE_FULL}' and taps DONE")
        val reasons = openReview(home, rider).tapMoveToQueue(rider.riderName).waitUntilShown()
        assertEquals(PickMeReasonSheet.REASONS, reasons.options())
        reasons.choose(PickMeReasonSheet.SHUTTLE_FULL)
        Toasts.mark(DriverSession.driver)
        reasons.tapDone()

        step("Then the app says 'Request moved to queue successfully.' and the request is pending again")
        assertEquals("Request moved to queue successfully.", Toasts.read(DriverSession.driver, Duration.ofSeconds(15)))
        assertEquals("pending", rider.waitForStatus(request, "pending").status)

        step("And the sheet, still open, offers REJECT / ASSIGN TO SELF; closed, the card shows the request as new")
        val sheet = PickMeReviewSheet().waitForRider(rider.riderName)
        assertTrue(sheet.isAssignToSelfShown(rider.riderName), "ASSIGN TO SELF should be shown again")
        assertTrue(sheet.isRejectShown(rider.riderName), "REJECT should be shown again")
        sheet.close()
        assertNotNull(home.waitForNewRequestBox(Duration.ofSeconds(30)), "The card should show the request as new again")
    }

    @Test
    @DisplayName("[PM-DRV-007] When the rider cancels, the request leaves the driver's Home")
    fun riderCancelRemovesRequest(rider: PickMeRiderClient) {
        step("Given a new request is on Home")
        val home = logInToHome()
        val request = requestOnHome(rider, home)

        step("When the rider cancels it")
        assertEquals("cancelled", rider.cancel(request, reason = "Rider changed plans").status)

        step("Then the card's request box goes away")
        assertTrue(home.waitForNoRequestBox(Duration.ofSeconds(45)), "The request box should leave the card, but it shows '${home.requestBoxText()}'")
    }

    private companion object {
        /** "Pick Me Android Driver": never logged in by automation (reserved for the 24-hour stale-trip test). */
        const val RESERVED_DRIVER_PHONE = "9205313838"
        /** Sector 55, Gurugram: inside the AUTOFR service area. */
        const val ROUTE_AREA_LAT = 28.4296
        const val ROUTE_AREA_LON = 77.1003
    }
}
