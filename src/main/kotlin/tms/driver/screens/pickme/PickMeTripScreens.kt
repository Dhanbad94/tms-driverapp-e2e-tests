package tms.driver.screens.pickme

import org.openqa.selenium.By
import tms.driver.screens.BaseScreen
import tms.driver.screens.Ids
import tms.driver.screens.pickme.PickMeLocators.text
import tms.driver.screens.pickme.PickMeLocators.textStarting
import java.time.Duration

/**
 * Popups START TRIP can show on a Fixed Route card (Compose, no ids; source StartTripPopupDialog.kt, v2.0.7):
 *
 *  - "Start a separate trip now?" when the route's next trip is the driver's own (or unassigned) and its buffer has not
 *    opened yet. START TRIP (or START ANYWAY when the extra trip would make the scheduled one late) starts a separate trip
 *    (trip_id 0); "WAIT UNTIL <time>" closes the popup;
 *  - "Take over this trip?" when the next trip belongs to another driver: TAKE OVER AND START / CANCEL.
 *
 * Back closes either popup; tapping outside does nothing.
 */
class StartTripPopup : BaseScreen() {
    init { PickMeLocators.useXPath1(driver) }

    private val separateTitle: By = text(SEPARATE_TITLE)
    private val takeOverTitle: By = text(TAKE_OVER_TITLE)
    private val startTrip: By = text("START TRIP")
    private val startAnyway: By = text("START ANYWAY")
    private val waitUntil: By = textStarting("WAIT UNTIL")
    private val takeOverAndStart: By = text("TAKE OVER AND START")
    private val conflict: By = textStarting("Conflict:")

    /** The popup's title when one is shown within [timeout], else null. */
    fun titleOrNull(timeout: Duration = Duration.ofSeconds(4)): String? = when {
        !waits.appears(By.xpath("//*[@text='$SEPARATE_TITLE' or @text='$TAKE_OVER_TITLE']"), timeout) -> null
        waits.isVisibleNow(separateTitle) -> SEPARATE_TITLE
        else -> TAKE_OVER_TITLE
    }

    fun isSeparateTrip(): Boolean = waits.isVisibleNow(separateTitle)
    fun isTakeOver(): Boolean = waits.isVisibleNow(takeOverTitle)
    fun hasConflict(): Boolean = waits.isVisibleNow(conflict)

    /** "WAIT UNTIL 02:00 PM": the scheduled time the separate trip leaves unchanged. */
    fun waitUntilText(): String = textOf(waitUntil)

    /** Starts the separate trip (START TRIP, or START ANYWAY on a conflict). */
    fun startSeparateTrip() = tap(if (hasConflict()) startAnyway else startTrip)

    fun takeOverAndStart() = tap(takeOverAndStart)

    /** All texts in the popup, top to bottom (title, rows, notes, buttons). */
    fun texts(): List<String> = driver.findElements(By.xpath("//*[@text!='']")).mapNotNull { runCatching { it.text }.getOrNull() }

    /** "New Trip" row value, e.g. "09:36 PM – 10:21 PM". */
    fun newTripRange(): String = textOf(By.xpath("//*[@text='New Trip']/following::*[contains(@text, ' – ')][1]"))

    /** "Trip Scheduled" row value, e.g. "10:00 PM". */
    fun scheduledTime(): String = textOf(By.xpath("//*[@text='Trip Scheduled']/following::*[@text!=''][1]"))

    fun isUnchangedShown(): Boolean = waits.isVisibleNow(text("UNCHANGED"))

    /** The green "Ends about …" or red "Conflict: …" line. */
    fun noteText(): String = textOf(By.xpath("//*[starts-with(@text, 'Ends about') or starts-with(@text, 'Conflict:')]"))

    /** Take over: "<driver> and your operator will be notified." */
    fun notifiedText(): String = textOf(PickMeLocators.textContaining("and your operator will be notified."))

    fun isTextShown(t: String): Boolean = waits.isVisibleNow(text(t))

    /** WAIT UNTIL (separate trip) or CANCEL (take over): closes the popup without starting. */
    fun dismiss() {
        if (waits.isVisibleNow(waitUntil)) tap(waitUntil) else tap(text("CANCEL"))
        waits.gone(By.xpath("//*[@text='$SEPARATE_TITLE' or @text='$TAKE_OVER_TITLE']"), Duration.ofSeconds(10))
    }

    companion object {
        const val SEPARATE_TITLE = "Start a separate trip now?"
        const val TAKE_OVER_TITLE = "Take over this trip?"
    }
}

/**
 * The Fixed Route trip screen (RouteDetailContainerFragment, XML views): LIST VIEW / MAP VIEW tabs and, at the bottom,
 * COMPLETE TRIP (`end_btn`) once the trip runs, or START TRIP (`confirm_btn`) when opened by VIEW DETAILS.
 * "Your shuttle location is now live" (`tv_route_Status`) shows for a moment after the start.
 */
class FixedRouteTripScreen : BaseScreen() {
    private val listTab: By = Ids.by("tv_list")
    private val mapTab: By = Ids.by("tv_map")
    private val endTrip: By = Ids.by("end_btn")
    private val startTrip: By = Ids.by("confirm_btn")

    fun waitUntilShown(timeout: Duration = Duration.ofSeconds(60)): FixedRouteTripScreen {
        waits.visible(listTab, timeout)
        return this
    }

    /** Waits for COMPLETE TRIP, which shows once the server has started the trip. */
    fun waitUntilRunning(timeout: Duration = Duration.ofSeconds(60)): FixedRouteTripScreen {
        waits.visible(endTrip, timeout)
        return this
    }

    fun isRunning(): Boolean = waits.isVisibleNow(endTrip)
    fun isStartTripShown(): Boolean = waits.isVisibleNow(startTrip)
    fun endTripText(): String = textOf(endTrip)
    fun listTabText(): String = textOf(listTab)
    fun mapTabText(): String = textOf(mapTab)

    /** COMPLETE TRIP: opens the "Are you sure want to complete trip on <route>" confirmation. */
    fun tapEndTrip(): EndTripDialog {
        tap(endTrip)
        return EndTripDialog().waitUntilShown()
    }
}

/**
 * Confirmation of COMPLETE TRIP on the Fixed Route trip screen (the app's common alert dialog, no title): message
 * "Are you sure want to complete trip on <route>.", COMPLETE TRIP (`btn_positive_vert`) / CANCEL. Seen on staging 2026-12-08.
 */
class EndTripDialog : BaseScreen() {
    private val message: By = Ids.by("tv_msg")
    private val positive: By = Ids.by("btn_positive_vert")
    private val negative: By = Ids.by("btn_negative")

    fun waitUntilShown(timeout: Duration = Duration.ofSeconds(15)): EndTripDialog {
        waits.visible(positive, timeout)
        return this
    }

    /** "Are you sure want to complete trip on\n<route>." */
    fun messageText(): String = textOf(message)
    fun confirmText(): String = textOf(positive)

    fun confirm() = tap(positive)
    fun cancel() = tap(negative)
}

/**
 * "Select Shuttle" alert shown by START TRIP when the driver holds no shuttle (common alert dialog): message
 * "Please pick shuttle to start trip.", SELECT SHUTTLE (`btn_positive_vert`) / CANCEL. SELECT SHUTTLE opens the Select Shuttle
 * list, whose button then reads START TRIP and starts the trip at once (no Confirm Shuttle). Seen on staging 2026-12-08.
 */
class NoShuttleDialog : BaseScreen() {
    private val title: By = Ids.by("tv_title")
    private val message: By = Ids.by("tv_msg")
    private val positive: By = Ids.by("btn_positive_vert")
    private val negative: By = Ids.by("btn_negative")

    fun waitUntilShown(timeout: Duration = Duration.ofSeconds(15)): NoShuttleDialog {
        waits.visible(message, timeout)
        return this
    }

    fun isShown(timeout: Duration = Duration.ofSeconds(3)): Boolean = waits.appears(message, timeout)
    fun titleText(): String = textOf(title)
    fun messageText(): String = textOf(message)
    fun selectShuttle() = tap(positive)
    fun cancel() = tap(negative)
}

/**
 * The route's trip list (TripListScreen.kt), opened by "VIEW ALL n TRIPS": header "Today, <Mmm d yyyy>" (the bare date when
 * the service day is not today), then a card per trip with its time, chip, stop count and driver ("--", or "<name> (You)"),
 * VIEW DETAILS and START TRIP. START TRIP is enabled only for the earliest upcoming trip, or a late trip until its buffer
 * ends. With no trips: "No Trips for the day".
 */
class PickMeTripListScreen : BaseScreen() {
    init { PickMeLocators.useXPath1(driver) }

    private val header: By = By.xpath("//*[starts-with(@text, 'Today, ') or @text='No Trips for the day' or contains(@text, ' 20')]")
    private val noTrips: By = text("No Trips for the day")
    private val time: By = By.xpath("//*[string-length(@text)=8 and (substring(@text, 7)='AM' or substring(@text, 7)='PM') and substring(@text, 3, 1)=':']")

    fun waitUntilShown(timeout: Duration = Duration.ofSeconds(30)): PickMeTripListScreen {
        waits.visible(header, timeout)
        return this
    }

    fun headerText(): String? = driver.findElements(PickMeLocators.textStarting("Today, ")).firstOrNull()?.text
    fun isNoTripsShown(): Boolean = waits.isVisibleNow(noTrips)

    /** Trip times on screen, top to bottom ("06:00 AM"). */
    fun tripTimes(): List<String> = driver.findElements(time).map { it.text }

    /** Whether the START TRIP of the card with [time] is enabled. */
    fun isStartEnabled(time: String): Boolean {
        val button = driver.findElements(By.xpath("//*[@text='$time']/following::*[@text='START TRIP'][1]")).firstOrNull() ?: return false
        if (button.getAttribute("enabled") == "false") return false
        return driver.findElements(By.xpath("//*[@text='$time']/following::*[@text='START TRIP'][1]/ancestor::*[@clickable='true' or @enabled='false'][1]"))
            .firstOrNull()?.getAttribute("enabled") != "false"
    }

    /** The chip of the card with [time]. */
    fun chipText(time: String): String? = driver.findElements(
        By.xpath("//*[@text='$time']/following::*[starts-with(@text, 'STARTS ') or starts-with(@text, 'TRIP DELAYED BY')][1]"),
    ).firstOrNull()?.text

    fun back() = driver.navigate().back()
}

/** "Trip completed. Great Job!" (FRTripCompletedDialog, app 2.0.8): "Back To Home" fills over 8 s, then it leaves by itself. */
class TripCompletedPopup : BaseScreen() {
    init { PickMeLocators.useXPath1(driver) }

    private val title: By = text("Trip completed. Great Job!")
    private val backToHome: By = PickMeLocators.textStartingIgnoreCase("back to home")

    fun appears(timeout: Duration): Boolean = waits.appears(title, timeout)
    fun tapBackToHome() = tap(backToHome)
    fun waitUntilGone(timeout: Duration = Duration.ofSeconds(15)) = waits.gone(title, timeout)
}
