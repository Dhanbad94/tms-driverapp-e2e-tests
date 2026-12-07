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

    /** The orange banner's first line, e.g. "You have On-Demand Request at E Block Sector 55 Market"; null when not shown. */
    fun bannerText(timeout: Duration = Duration.ofSeconds(1)): String? =
        if (waits.appears(banner, timeout)) textOf(banner) else null

    fun closeBanner() = tap(bannerClose)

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
