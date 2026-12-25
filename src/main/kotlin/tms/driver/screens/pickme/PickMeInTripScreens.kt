package tms.driver.screens.pickme

import org.openqa.selenium.By
import tms.driver.screens.BaseScreen
import tms.driver.screens.Ids
import tms.driver.screens.pickme.PickMeLocators.text
import tms.driver.screens.pickme.PickMeLocators.textAfter
import java.time.Duration

/**
 * The stop list and map card of a running Fixed Route trip (Compose inside the trip screen; source RouteStopListScreen.kt,
 * build v2.0.7 of 4 Dec):
 *
 *  - the upcoming stop carries an "UPCOMING STOP" tag ("CURRENT STOP" once the shuttle is at it);
 *  - an on-demand stop with a pending request shows an orange box "1 On-Demand Request" (or "1 New On-Demand Request"
 *    when the stop was added) with ACCEPT, which opens the review sheet, and a chip per rider (name, party size);
 *  - an accepted rider shows as a chip under the stop, outside the box;
 *  - with ridership off (AUTOFR), only the MAP VIEW's upcoming-stop card offers arrival on an on-demand stop:
 *    "I've Arrived", or "Confirm Arrival" when already at it. It opens Pick Me Arrived.
 */
class PickMeTripStopList : BaseScreen() {
    init { PickMeLocators.useXPath1(driver) }

    private val upcomingTag: By = By.xpath("//*[@text='UPCOMING STOP' or @text='CURRENT STOP']")
    private val arrive: By = By.xpath("//*[@text=\"I've Arrived\" or @text='Confirm Arrival']")

    fun openList() = tap(Ids.by("tv_list"))
    fun openMap() = tap(Ids.by("tv_map"))

    /** The stop named right after the UPCOMING / CURRENT STOP tag, or null when none is shown. */
    fun upcomingStopName(): String? = driver.findElements(By.xpath("//*[@text='UPCOMING STOP' or @text='CURRENT STOP']/following::*[@text!=''][1]"))
        .firstOrNull()?.let { runCatching { it.text }.getOrNull() }

    /** Waits until [stopName] is the upcoming stop (the server moves it as the shuttle drives). */
    fun waitForUpcomingStop(stopName: String, timeout: Duration = Duration.ofSeconds(90)): Boolean {
        val end = System.nanoTime() + timeout.toNanos()
        while (System.nanoTime() < end) {
            if (upcomingStopName() == stopName) return true
            Thread.sleep(1_000)
        }
        return false
    }

    fun isUpcomingTagShown(): Boolean = waits.isVisibleNow(upcomingTag)

    /** The pending box under [stopName], e.g. "1 On-Demand Request"; null when it does not appear within [timeout]. */
    fun waitForPendingBox(stopName: String, timeout: Duration = Duration.ofSeconds(45)): String? {
        val box = By.xpath("//*[@text='$stopName']/following::*[contains(@text, 'On-Demand Request')][1]")
        return if (waits.appears(box, timeout)) textOf(box) else null
    }

    /** A request nobody has accepted: the box reads "1 New On-Demand Request" and offers ACCEPT. */
    fun isPendingBoxShown(stopName: String): Boolean =
        waits.isVisibleNow(By.xpath("//*[@text='$stopName']/following::*[contains(@text, 'New On-Demand Request')][1]"))

    /** ACCEPT in [stopName]'s pending box: opens the review sheet for that stop. */
    fun tapAccept(stopName: String): PickMeReviewSheet {
        val accept = textAfter(stopName, "ACCEPT")
        PickMeLocators.waitUntilSettled(waits, accept)
        tap(accept)
        return PickMeReviewSheet()
    }

    /**
     * The Pick Me banner on the trip screen (PickMeRequestBanner.kt): "You have On-Demand Request at <route>" with the stop
     * name below, VIEW (opens the review sheet) and Close. Shown for requests on the trip's own route.
     */
    fun bannerText(timeout: Duration = Duration.ofSeconds(45)): String? {
        val banner = PickMeLocators.textStarting("You have On-Demand Request at")
        return if (waits.appears(banner, timeout)) textOf(banner) else null
    }

    /** VIEW on the banner: opens the review sheet. */
    fun tapBannerView(): PickMeReviewSheet {
        tap(text("VIEW"))
        return PickMeReviewSheet()
    }

    /** True when the stop list (or map card) lists [riderName] anywhere, pending or accepted. */
    fun waitForRiderChipGone(riderName: String, timeout: Duration = Duration.ofSeconds(45)): Boolean =
        runCatching { waits.gone(text(riderName), timeout) }.getOrDefault(false)

    /** True when a rider chip with [riderName] is on screen (list or map card). */
    fun isRiderChipShown(riderName: String, timeout: Duration = Duration.ofSeconds(1)): Boolean = waits.appears(text(riderName), timeout)

    fun waitForRiderChip(riderName: String, timeout: Duration = Duration.ofSeconds(30)): Boolean = waits.appears(text(riderName), timeout)

    /** On MAP VIEW: "I've Arrived" / "Confirm Arrival" on the upcoming-stop card. */
    fun isArriveShown(timeout: Duration = Duration.ofSeconds(1)): Boolean = waits.appears(arrive, timeout)

    fun arriveText(): String = textOf(arrive)

    /** Taps "I've Arrived" / "Confirm Arrival", which opens Pick Me Arrived for an on-demand stop. */
    fun tapArrive(): PickMeArrivedScreen {
        tap(arrive)
        return PickMeArrivedScreen().waitUntilShown()
    }
}

/**
 * Pick Me Arrived (OnDemandStopArrivalScreen.kt): column headers PICK-UPS / NO SHOW / PICKED UP, one row per accepted
 * rider (chip with name and party size, then two radio boxes whose content descriptions are "no show" and "picked up"),
 * and a bottom bar BACK / GO TO NEXT STOP. GO TO NEXT STOP is enabled once every rider is marked; it sends pickup-status
 * (picked up = 1, no show = 0). BACK and system back ask "Go back?" (GO BACK / STAY ON PAGE) and drop the marks.
 */
class PickMeArrivedScreen : BaseScreen() {
    init { PickMeLocators.useXPath1(driver) }

    private val pickUps: By = text("PICK-UPS")
    private val nextStop: By = text("GO TO NEXT STOP")
    private val back: By = text("BACK")

    fun waitUntilShown(timeout: Duration = Duration.ofSeconds(30)): PickMeArrivedScreen {
        waits.visible(pickUps, timeout)
        return this
    }

    fun isShown(timeout: Duration = Duration.ofSeconds(2)): Boolean = waits.appears(pickUps, timeout)

    fun isRiderShown(riderName: String): Boolean = waits.isVisibleNow(text(riderName))

    private fun box(riderName: String, description: String): By =
        By.xpath("//*[@text='$riderName']/following::*[@content-desc='$description'][1]")

    fun markPickedUp(riderName: String): PickMeArrivedScreen { tap(box(riderName, "picked up")); return this }
    fun markNoShow(riderName: String): PickMeArrivedScreen { tap(box(riderName, "no show")); return this }

    /** Whether the radio box is ticked (Compose exposes it as checked on the toggleable node or its parent). */
    fun isPickedUp(riderName: String): Boolean = isChecked(box(riderName, "picked up"))
    fun isNoShow(riderName: String): Boolean = isChecked(box(riderName, "no show"))

    private fun isChecked(by: By): Boolean {
        val el = driver.findElements(by).firstOrNull() ?: return false
        if (el.getAttribute("checked") == "true") return true
        return driver.findElements(By.xpath("(//*[@content-desc='${el.getAttribute("content-desc")}'])/..")).any { it.getAttribute("checked") == "true" }
    }

    fun isNextStopEnabled(): Boolean = driver.findElements(nextStop).firstOrNull()?.let { el ->
        el.isEnabled && driver.findElements(By.xpath("//*[@text='GO TO NEXT STOP']/ancestor::*[@clickable='true'][1]"))
            .firstOrNull()?.isEnabled != false
    } ?: false

    /** GO TO NEXT STOP: sends the marks and returns to the trip screen. */
    fun tapNextStop() {
        tap(nextStop)
        waits.gone(pickUps, Duration.ofSeconds(60))
    }

    /** BACK: opens the "Go back?" confirmation. */
    fun tapBack(): GoBackDialog {
        tap(back)
        return GoBackDialog().waitUntilShown()
    }
}

/** "Go back?" on Pick Me Arrived: GO BACK leaves without saving the marks, STAY ON PAGE keeps them. */
class GoBackDialog : BaseScreen() {
    init { PickMeLocators.useXPath1(driver) }

    private val title: By = text("Go back?")

    fun waitUntilShown(timeout: Duration = Duration.ofSeconds(10)): GoBackDialog {
        waits.visible(title, timeout)
        return this
    }

    fun goBack() {
        tap(text("GO BACK"))
        waits.gone(title, Duration.ofSeconds(10))
    }

    fun stayOnPage() {
        tap(text("STAY ON PAGE"))
        waits.gone(title, Duration.ofSeconds(10))
    }
}

/**
 * The rider count screen (ridership ON, app 2.0.8): "Arrived At <stop>", a count of riders boarded at the stop with a 1-9
 * keypad, CUSTOM, RESET (and UNDO once a count is set), NO PICKUP, BACK and GO TO NEXT STOP (COMPLETE TRIP at the origin
 * after the last stop). The app opens it by itself when the shuttle is at the upcoming stop.
 */
class RidershipCountScreen : BaseScreen() {
    init { PickMeLocators.useXPath1(driver) }

    private val arrivedAt: By = text("Arrived At")
    private val next: By = By.xpath("//*[@text='GO TO NEXT STOP' or @text='COMPLETE TRIP' or @text='Complete Trip']")

    fun isShown(timeout: Duration = Duration.ofSeconds(2)): Boolean = waits.appears(arrivedAt, timeout)

    fun waitUntilShown(timeout: Duration = Duration.ofSeconds(60)): RidershipCountScreen {
        waits.visible(arrivedAt, timeout)
        return this
    }

    /** The stop named under "Arrived At". */
    fun stopName(): String? = driver.findElements(By.xpath("//*[@text='Arrived At']/following::*[@text!=''][1]")).firstOrNull()?.text

    /** The count shown under the "Pick Count" label. */
    fun count(): String? = driver.findElements(By.xpath("//*[@content-desc='Pick Count']/following::*[@text!=''][1]")).firstOrNull()?.text

    fun tapDigit(n: Int): RidershipCountScreen { tap(text(n.toString())); return this }
    fun isUndoShown(): Boolean = waits.isVisibleNow(text("UNDO"))
    fun tapUndo(): RidershipCountScreen { tap(text("UNDO")); return this }
    fun tapReset(): RidershipCountScreen { tap(text("RESET")); return this }
    fun isNoPickupShown(): Boolean = waits.isVisibleNow(text("NO PICKUP"))
    fun isCustomShown(): Boolean = waits.isVisibleNow(text("CUSTOM"))

    /** The label of the bottom right button: GO TO NEXT STOP, or COMPLETE TRIP at the end of the loop. */
    fun nextLabel(): String? = driver.findElements(next).firstOrNull()?.text

    fun tapNext() {
        tap(next)
        waits.gone(arrivedAt, Duration.ofSeconds(60))
    }

    /** Taps the bottom right button without waiting for the screen to go: "Trip completed" can show over it for 8 s. */
    fun tapNextAndReturn() = tap(next)

    /** BACK: asks "Go back?" like Pick Me Arrived. */
    fun tapBack(): GoBackDialog {
        tap(text("BACK"))
        return GoBackDialog().waitUntilShown()
    }
}

