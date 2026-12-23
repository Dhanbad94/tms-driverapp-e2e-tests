package tms.driver.screens.pickme

import org.openqa.selenium.By
import tms.driver.screens.BaseScreen
import tms.driver.screens.pickme.PickMeLocators.desc
import tms.driver.screens.pickme.PickMeLocators.text
import tms.driver.screens.pickme.PickMeLocators.textAfter
import java.time.Duration

/**
 * The review bottom sheet opened by REVIEW on Home (staging, v2.0.7, 2026-12-07). One group per stop: the stop name,
 * then a row per request: rider name, rider count, "Just now" / "Request 1 min ago", "+91-<phone>", Call Now, and:
 *
 *  - a pending request: REJECT and ASSIGN TO SELF. ASSIGN TO SELF only marks the row ("ASSIGNED TO YOU") and adds
 *    CANCEL / CONFIRM at the bottom; nothing reaches the server until CONFIRM;
 *  - an accepted request: "Move Request to Queue". After the move (reason + DONE) the sheet stays open and the row
 *    shows REJECT / ASSIGN TO SELF again.
 *
 * Row buttons are looked up after the rider's name, so a test acts on its own request even when others are listed.
 * The close button above the sheet has the content description "Cancel".
 */
class PickMeReviewSheet : BaseScreen() {
    init { PickMeLocators.useXPath1(driver) }

    private val closeButton: By = desc("Cancel")
    private val confirm: By = text("CONFIRM")
    private val cancel: By = text("CANCEL")

    /** Waits until the sheet lists [riderName] and has stopped sliding in. */
    fun waitForRider(riderName: String, timeout: Duration = Duration.ofSeconds(20)): PickMeReviewSheet {
        try {
            waits.visible(text(riderName), timeout)
        } catch (e: org.openqa.selenium.TimeoutException) {
            // Say what the sheet did show, so a name the server changed or a missing request can be told apart from a slow screen.
            val shown = runCatching {
                driver.findElements(By.xpath("//*[@text!='']")).map { it.getAttribute("text") }.distinct().take(25)
            }.getOrDefault(emptyList())
            throw AssertionError("Rider '$riderName' is not in the review sheet after ${timeout.seconds}s. Texts on screen: $shown", e)
        }
        PickMeLocators.waitUntilSettled(waits, text(riderName))
        return this
    }

    fun isStopShown(stopName: String): Boolean = waits.isVisibleNow(text(stopName))

    /** The phone shown under the rider, e.g. "+91-8676913831". */
    fun phoneText(riderName: String): String = textOf(By.xpath("//*[@text='$riderName']/following::*[starts-with(@text, '+')][1]"))

    /** The party size shown right after the rider's name, e.g. "3". */
    fun partySizeText(riderName: String): String = textOf(By.xpath("//*[@text='$riderName']/following::*[@text!=''][1]"))

    /** "just now" or "Request n min ago" on the rider's row. */
    fun requestAgeText(riderName: String): String = textOf(By.xpath("//*[@text='$riderName']/following::*[@text!=''][2]"))

    fun isRiderShown(riderName: String, timeout: Duration = Duration.ofSeconds(1)): Boolean = waits.appears(text(riderName), timeout)

    /** Waits until the rider's row leaves the sheet (or the sheet closes); true if it did. */
    fun waitForRiderGone(riderName: String, timeout: Duration = Duration.ofSeconds(30)): Boolean =
        runCatching { waits.gone(text(riderName), timeout) }.getOrDefault(false)

    /** How many times [stopName] heads a group (one header per stop, however many riders). */
    fun stopHeaderCount(stopName: String): Int = driver.findElements(text(stopName)).size

    fun isCallNowShown(): Boolean = waits.isVisibleNow(text("Call Now"))

    fun isRejectShown(riderName: String): Boolean = waits.isVisibleNow(textAfter(riderName, "REJECT"))
    fun isAssignToSelfShown(riderName: String): Boolean = waits.isVisibleNow(textAfter(riderName, "ASSIGN TO SELF"))
    fun isAssignedToYouShown(riderName: String): Boolean = waits.isVisibleNow(textAfter(riderName, "ASSIGNED TO YOU"))
    fun isMoveToQueueShown(riderName: String, timeout: Duration = Duration.ofSeconds(1)): Boolean =
        waits.appears(textAfter(riderName, "Move Request to Queue"), timeout)
    fun isConfirmShown(): Boolean = waits.isVisibleNow(confirm)

    fun tapReject(riderName: String): PickMeReasonSheet {
        tap(textAfter(riderName, "REJECT"))
        return PickMeReasonSheet()
    }

    fun tapAssignToSelf(riderName: String): PickMeReviewSheet {
        tap(textAfter(riderName, "ASSIGN TO SELF"))
        waits.visible(confirm)
        return this
    }

    /** CONFIRM after ASSIGN TO SELF: sends the accept and closes the sheet. */
    fun tapConfirm() {
        tap(confirm)
        waits.gone(confirm, Duration.ofSeconds(60))
    }

    /** CANCEL after ASSIGN TO SELF: drops the selection and closes the whole sheet; the request stays pending. */
    fun tapCancel() {
        tap(cancel)
        waits.gone(cancel, Duration.ofSeconds(10))
    }

    fun tapMoveToQueue(riderName: String): PickMeReasonSheet {
        tap(textAfter(riderName, "Move Request to Queue"))
        return PickMeReasonSheet()
    }

    fun close() {
        tap(closeButton)
        waits.gone(closeButton, Duration.ofSeconds(10))
    }
}
