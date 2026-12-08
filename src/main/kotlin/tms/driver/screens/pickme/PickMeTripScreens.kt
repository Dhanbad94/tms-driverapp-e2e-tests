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
