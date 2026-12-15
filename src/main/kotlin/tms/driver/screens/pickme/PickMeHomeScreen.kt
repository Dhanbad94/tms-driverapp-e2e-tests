package tms.driver.screens.pickme

import org.openqa.selenium.By
import tms.driver.screens.BaseScreen
import tms.driver.screens.Ids
import tms.driver.screens.pickme.PickMeLocators.text
import tms.driver.screens.pickme.PickMeLocators.textContaining
import tms.driver.screens.pickme.PickMeLocators.textStarting
import java.time.Duration

/**
 * Home of a Fixed Route driver (With Route Schedule): organisation, Select Shuttle, and the route cards under
 * "Select Route" (or "Assigned Route" / "Other Routes"). Seen on staging, driver 3656, 2026-12-07:
 *
 *  - a route card shows the route name, "7 Stops", the driver ("--" when unassigned), the next trip time and a chip
 *    such as "STARTS IN 31 MIN"; tapped, it expands to VIEW DETAILS / START TRIP / "VIEW ALL 2 TRIPS";
 *  - a new Pick Me request shows an orange banner "You have On-Demand Request at <route>" with the stop name below and a
 *    Close button, and a box on the card "1 New On-Demand Request" with REVIEW;
 *  - once accepted the box reads "1 On-Demand Request Accepted" with REVIEW;
 *  - after a reject (or a cancel by the rider) the box goes away.
 */
class PickMeHomeScreen : BaseScreen() {
    init { PickMeLocators.useXPath1(driver) }

    private val driverName: By = Ids.by("tv_driver_name")
    private val selectShuttle: By = text("Select Shuttle")
    private val banner: By = textStarting("You have On-Demand Request at")
    private val bannerClose: By = PickMeLocators.desc("Close")
    private val newRequestBox: By = textContaining("New On-Demand Request")
    private val acceptedBox: By = textContaining("On-Demand Request Accepted")
    /** The card's request box in any state; the banner also says "On-Demand Request", so it is left out. */
    private val anyRequestBox: By =
        By.xpath("//*[contains(@text, 'On-Demand Request') and not(starts-with(@text, 'You have'))]")
    private val review: By = text("REVIEW")

    fun waitUntilShown(timeout: Duration = Duration.ofSeconds(45)): PickMeHomeScreen {
        waits.visible(driverName, timeout)
        waits.anyVisible(text("Select Route"), text("Assigned Route"), text("Other Routes"), selectShuttle, timeout = timeout)
        return this
    }

    fun isRouteShown(routeName: String): Boolean = waits.isVisibleNow(text(routeName))

    /** Taps the route card's header, which expands (or collapses) it. */
    fun tapRoute(routeName: String) = tap(text(routeName))

    fun isStartTripShown(): Boolean = waits.isVisibleNow(text("START TRIP"))

    /**
     * START TRIP inside [routeName]'s card, or null when that card is not expanded. Another card may be expanded instead
     * (only one is open at a time), so a START TRIP counts only when no other card's "n Stops" line sits between the
     * route's title and the button (seen 2026-12-08: route 2500's card open while the test wanted 2499).
     */
    private fun startTripIn(routeName: String): org.openqa.selenium.WebElement? {
        val title = driver.findElements(text(routeName)).firstOrNull() ?: return null
        val titleY = title.location.y
        val stopsYs = driver.findElements(By.xpath("//*[contains(@text, ' Stop') or substring(@text, string-length(@text) - 2) = ' mi' or substring(@text, string-length(@text) - 2) = ' km']")).map { it.location.y }
        return driver.findElements(text("START TRIP")).firstOrNull { button ->
            val y = button.location.y
            y > titleY && stopsYs.count { it > titleY && it < y } == 1
        }
    }

    /** Expands [routeName]'s card unless it already shows START TRIP. */
    fun expandRoute(routeName: String, timeout: Duration = Duration.ofSeconds(15)): PickMeHomeScreen {
        if (startTripIn(routeName) == null) tapRoute(routeName)
        val end = System.nanoTime() + timeout.toNanos()
        while (startTripIn(routeName) == null) {
            check(System.nanoTime() < end) { "START TRIP did not appear in the $routeName card" }
            Thread.sleep(500)
        }
        return this
    }

    /** START TRIP in [routeName]'s card (expanding it first). What follows depends on the shuttle and the schedule (see [StartTripPopup]). */
    fun tapStartTrip(routeName: String) {
        expandRoute(routeName)
        Thread.sleep(700) // the card animates open
        startTripIn(routeName)!!.click()
    }

    /** The "STARTS IN …" / "STARTS NOW" / "TRIP DELAYED BY …" chip on [routeName]'s card, or null when it has none. */
    fun chipText(routeName: String): String? = driver.findElements(
        By.xpath("//*[@text='$routeName']/following::*[starts-with(@text, 'STARTS ') or starts-with(@text, 'TRIP DELAYED BY')][1]"),
    ).firstOrNull()?.let { runCatching { it.text }.getOrNull() }

    /** "VIEW ALL n TRIPS" (or "VIEW 1 TRIP") at the foot of [routeName]'s expanded card; null when not shown. */
    fun viewAllTripsText(routeName: String): String? {
        expandRoute(routeName)
        return driver.findElements(viewAllTrips(routeName)).firstOrNull()?.text
    }

    private fun viewAllTrips(routeName: String): By =
        By.xpath("//*[@text='$routeName']/following::*[starts-with(@text, 'VIEW ') and contains(@text, 'TRIP')][1]")

    /** Opens the route's trip list ("Today, <date>"). */
    fun openTripList(routeName: String): PickMeTripListScreen {
        expandRoute(routeName)
        tap(viewAllTrips(routeName))
        return PickMeTripListScreen().waitUntilShown()
    }

    /** The shuttle row under the organisation reads "Select Shuttle" while the driver holds none. */
    fun isNoShuttleShown(timeout: Duration = Duration.ofSeconds(5)): Boolean = waits.appears(selectShuttle, timeout)

    fun isShuttleShown(name: String, timeout: Duration = Duration.ofSeconds(15)): Boolean = waits.appears(text(name), timeout)

    /** Taps "Select Shuttle" (no shuttle held), which opens the Select Shuttle list. */
    fun tapSelectShuttle() = tap(selectShuttle)

    /** The orange banner's first line, e.g. "You have On-Demand Request at E Block Sector 55 Market"; null when not shown. */
    fun bannerText(timeout: Duration = Duration.ofSeconds(1)): String? =
        if (waits.appears(banner, timeout)) textOf(banner) else null

    fun closeBanner() {
        tap(bannerClose)
        runCatching { waits.gone(banner, Duration.ofSeconds(10)) }
    }

    fun isBannerShown(): Boolean = waits.isVisibleNow(banner)

    /** Waits until the card's box shows [text] (e.g. "2 New On-Demand Requests", "1 New Request"); true if it did. */
    fun waitForBoxText(boxText: String, timeout: Duration = Duration.ofSeconds(45)): Boolean = waits.appears(text(boxText), timeout)

    /** Waits for the "n New On-Demand Request" box; returns its text, or null if it does not appear in time. */
    fun waitForNewRequestBox(timeout: Duration = Duration.ofSeconds(45)): String? =
        if (waits.appears(newRequestBox, timeout)) textOf(newRequestBox) else null

    /** Waits for the "n On-Demand Request Accepted" box; returns its text, or null if it does not appear in time. */
    fun waitForAcceptedBox(timeout: Duration = Duration.ofSeconds(30)): String? =
        if (waits.appears(acceptedBox, timeout)) textOf(acceptedBox) else null

    /** True when no On-Demand request box is left on Home within [timeout]. */
    fun waitForNoRequestBox(timeout: Duration = Duration.ofSeconds(30)): Boolean =
        runCatching { waits.gone(anyRequestBox, timeout) }.getOrDefault(false)

    fun requestBoxText(): String? = driver.findElements(anyRequestBox).firstOrNull()?.let { runCatching { it.text }.getOrNull() }

    /** Opens the review sheet from the request box. */
    fun openReview(): PickMeReviewSheet {
        PickMeLocators.waitUntilSettled(waits, review)
        tap(review)
        return PickMeReviewSheet()
    }
}
