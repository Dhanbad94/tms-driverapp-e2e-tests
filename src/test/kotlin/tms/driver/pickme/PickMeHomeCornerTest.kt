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
import tms.driver.core.device.Adb
import tms.driver.core.driver.DriverSession
import tms.driver.pickme.PickMeTestSupport.expectStatus
import tms.driver.pickme.PickMeTestSupport.requestPickup
import tms.driver.pickme.PickMeTestSupport.step
import tms.driver.screens.pickme.PickMeHomeScreen
import tms.driver.screens.pickme.PickMeReasonSheet
import java.time.Duration

/**
 * Corner cases of Pick Me on the Fixed Route Home (plan PM-F01 to F11), positive and negative: reason validation, the
 * rider cancelling while a sheet is open, two riders at one stop, a mixed new + accepted box, party size, the banner coming
 * back, a restart, and a reject sent while offline. Source of the rules: PickMeCancellationVM / UiState, PickupRequestsSheet,
 * FRHomeScreen (v2.0.7, 4 Dec build).
 */
@Tag("pickme")
@Tag("device")
@ExtendWith(DriverExtension::class, PickMeExtension::class)
@DisplayName("Pick Me: Home corner cases")
class PickMeHomeCornerTest {
    private lateinit var creds: Credentials
    private val adb get() = Adb(DriverSession.config.udid)

    @BeforeEach
    fun setUp() {
        creds = PickMeTestSupport.driverCredentials()
        runCatching { adb.setEmulatorLocation(28.4296, 77.1003) }
    }

    private fun homeWithRequest(rider: PickMeRiderClient, riders: Int = 1): Pair<PickMeHomeScreen, tms.driver.backend.CreatedPickMe> {
        val home = PickMeTestSupport.logInToHome(creds)
        val request = requestPickup(rider, riders)
        assertNotNull(home.waitForNewRequestBox(), "New On-Demand Request box")
        return home to request
    }

    @Test
    @DisplayName("[PM-F01] Reason sheet: DONE stays off until a reason is chosen")
    fun doneOffWithoutReason(rider: PickMeRiderClient) {
        val (home, request) = homeWithRequest(rider)
        val reasons = home.openReview().waitForRider(rider.riderName).tapReject(rider.riderName).waitUntilShown()

        step("Then DONE is off with nothing chosen, and on once a reason is picked")
        assertFalse(reasons.isDoneEnabled(), "DONE with no reason")
        reasons.choose(PickMeReasonSheet.SERVICE_UNAVAILABLE)
        assertTrue(reasons.isDoneEnabled(), "DONE after a reason")
        expectStatus(rider, request, "pending")
    }

    @Test
    @DisplayName("[PM-F02] 'Other': DONE stays off for empty or spaces-only text and comes on with text")
    fun otherNeedsText(rider: PickMeRiderClient) {
        val (home, request) = homeWithRequest(rider)
        val reasons = home.openReview().waitForRider(rider.riderName).tapReject(rider.riderName).waitUntilShown()

        reasons.chooseOtherWithoutText()
        assertFalse(reasons.isDoneEnabled(), "DONE with an empty reason")
        reasons.typeReason("    ")
        assertFalse(reasons.isDoneEnabled(), "DONE with spaces only (the app trims)")
        reasons.typeReason("Road closed")
        assertTrue(reasons.isDoneEnabled(), "DONE with a typed reason")
        expectStatus(rider, request, "pending")
    }

    @Test
    @DisplayName("[PM-F03] The rider cancels while the reason sheet is open: the sheet closes and nothing is rejected")
    fun riderCancelsDuringReason(rider: PickMeRiderClient) {
        val (home, request) = homeWithRequest(rider)
        home.openReview().waitForRider(rider.riderName).tapReject(rider.riderName).waitUntilShown()
            .choose(PickMeReasonSheet.SHUTTLE_FULL)

        step("When the rider cancels before DONE")
        rider.cancel(request)

        step("Then the reason sheet closes by itself and the request reads cancelled, not rejected")
        assertTrue(PickMeReasonSheet().waitUntilClosed(Duration.ofSeconds(30)), "The reason sheet should close")
        expectStatus(rider, request, "cancelled")
        assertTrue(home.waitForNoRequestBox(), "The box should leave Home")
    }

    @Test
    @DisplayName("[PM-F04] The rider cancels while the review sheet is open: the row leaves the sheet")
    fun riderCancelsDuringReview(rider: PickMeRiderClient) {
        val (home, request) = homeWithRequest(rider)
        val sheet = home.openReview().waitForRider(rider.riderName)

        rider.cancel(request)

        assertTrue(sheet.waitForRiderGone(rider.riderName), "The row should leave the open sheet")
        assertTrue(home.waitForNoRequestBox(), "The box should leave Home")
    }

    @Test
    @DisplayName("[PM-F05] Two riders at one stop: '2 New On-Demand Requests', both under one stop header")
    fun twoRidersOneStop(route: PickMeConfig, rider: PickMeRiderClient, second: SecondPickMeRider) {
        val (home, _) = homeWithRequest(rider)
        requestPickup(second.client)

        step("Then the card counts two requests and the sheet groups both riders under ${route.stopName}")
        assertTrue(home.waitForBoxText("2 New On-Demand Requests"), "Box text: ${home.requestBoxText()}")
        val sheet = home.openReview().waitForRider(rider.riderName)
        assertTrue(sheet.isRiderShown(second.client.riderName, Duration.ofSeconds(10)), "Second rider in the sheet")
        assertEquals(1, sheet.stopHeaderCount(route.stopName), "One header for the stop")
    }

    @Test
    @DisplayName("[PM-F06] One of two accepted: the box reads '1 New Request' and '1 Accepted'")
    fun mixedBox(rider: PickMeRiderClient, second: SecondPickMeRider) {
        val (home, first) = homeWithRequest(rider)
        val other = requestPickup(second.client)
        assertTrue(home.waitForBoxText("2 New On-Demand Requests"))

        step("When the driver accepts only the first rider")
        home.openReview().waitForRider(rider.riderName).tapAssignToSelf(rider.riderName).tapConfirm()
        expectStatus(rider, first, "accepted", "waiting")

        step("Then the box shows one new and one accepted, and the second request is still pending")
        assertTrue(home.waitForBoxText("1 New Request"), "Box: ${home.requestBoxText()}")
        assertTrue(home.waitForBoxText("1 Accepted", Duration.ofSeconds(5)), "Accepted count")
        expectStatus(second.client, other, "pending")
    }

    @Test
    @DisplayName("[PM-F07] Party of three and 'just now': the sheet shows the party size and the request's age")
    fun partySizeAndAge(rider: PickMeRiderClient) {
        val (home, _) = homeWithRequest(rider, riders = 3)
        val sheet = home.openReview().waitForRider(rider.riderName)
        assertEquals("3", sheet.partySizeText(rider.riderName))
        val age = sheet.requestAgeText(rider.riderName)
        assertTrue(age.equals("just now", ignoreCase = true) || age.matches(Regex("Request \\d+ min ago")), "Age text: '$age'")
    }

    @Test
    @DisplayName("[PM-F08] After closing the banner, a new request brings it back")
    fun bannerComesBack(route: PickMeConfig, rider: PickMeRiderClient, second: SecondPickMeRider) {
        val (home, _) = homeWithRequest(rider)
        assertNotNull(home.bannerText(Duration.ofSeconds(10)), "Banner for the first request")
        home.closeBanner()
        assertFalse(home.isBannerShown(), "Banner closed")

        requestPickup(second.client)
        assertEquals("You have On-Demand Request at ${route.routeName}", home.bannerText(Duration.ofSeconds(45)))
    }

    @Test
    @DisplayName("[PM-F09] A pending request is still on Home after the app restarts")
    fun survivesRestart(rider: PickMeRiderClient) {
        val (_, request) = homeWithRequest(rider)
        val pkg = DriverSession.config.appPackage

        step("When the app is closed and opened again")
        DriverSession.driver.terminateApp(pkg)
        DriverSession.driver.activateApp(pkg)

        step("Then Home shows the request box again")
        val home = PickMeHomeScreen().waitUntilShown(Duration.ofSeconds(60))
        assertNotNull(home.waitForNewRequestBox(), "The pending request should be reloaded")
        expectStatus(rider, request, "pending")
    }

    @Test
    @DisplayName("[PM-F10] Reject while offline: the sheet stays open; back online DONE rejects")
    fun rejectOfflineThenRetry(rider: PickMeRiderClient) {
        val (home, request) = homeWithRequest(rider)
        val reasons = home.openReview().waitForRider(rider.riderName).tapReject(rider.riderName).waitUntilShown()
            .choose(PickMeReasonSheet.SHUTTLE_FULL)
        try {
            step("When the network is off and the driver taps DONE")
            adb.setWifi(false); adb.setMobileData(false)
            Thread.sleep(3_000)
            reasons.tapDoneOnly()
            Thread.sleep(8_000)

            step("Then the reason sheet stays open and the request is not rejected")
            assertTrue(reasons.isShown(Duration.ofSeconds(5)), "The sheet should stay open for a retry")
        } finally {
            adb.setWifi(true); adb.setMobileData(true)
        }
        expectStatus(rider, request, "pending")

        step("When the network is back and DONE is tapped again, the request is rejected")
        Thread.sleep(8_000)
        reasons.tapDone()
        expectStatus(rider, request, "rejected")
    }

    @Test
    @DisplayName("[PM-F11] Closing the review sheet without acting leaves the request pending")
    fun closeSheetNoAction(rider: PickMeRiderClient) {
        val (home, request) = homeWithRequest(rider)
        home.openReview().waitForRider(rider.riderName).close()
        assertNotNull(home.waitForNewRequestBox(Duration.ofSeconds(5)), "The box should stay")
        expectStatus(rider, request, "pending")
    }
}
