package tms.driver.screens.pickme

import org.openqa.selenium.By
import tms.driver.screens.BaseScreen
import tms.driver.screens.pickme.PickMeLocators.text
import java.time.Duration

/**
 * "Select Reason" sheet opened by REJECT and by Move Request to Queue (staging, v2.0.7, 2026-12-07). Options:
 * "Shuttle is Full", "Can’t Fulfill Special Request" (curly apostrophe), "Service Temporarily Unavailable", "Other".
 * "Other" switches to "Enter Reason" with a text box ("Write rejecting request reason"). The button is DONE.
 *
 * In this build DONE sends the reject or move at once: there is no "Reject Request?" confirmation (roadmap card, 2026-12-07).
 */
class PickMeReasonSheet : BaseScreen() {
    init { PickMeLocators.useXPath1(driver) }

    private val title: By = text("Select Reason")
    private val enterReasonTitle: By = text("Enter Reason")
    private val reasonBox: By = By.className("android.widget.EditText")
    private val done: By = text("DONE")

    fun waitUntilShown(timeout: Duration = Duration.ofSeconds(15)): PickMeReasonSheet {
        waits.visible(title, timeout)
        PickMeLocators.waitUntilSettled(waits, title)
        return this
    }

    fun options(): List<String> = REASONS.filter { waits.isVisibleNow(text(it)) }

    fun choose(reason: String): PickMeReasonSheet {
        tap(text(reason))
        return this
    }

    /** Picks "Other" and types [reason] into the Enter Reason box, then hides the keyboard. */
    fun chooseOther(reason: String): PickMeReasonSheet {
        tap(text(OTHER))
        waits.visible(enterReasonTitle)
        type(reasonBox, reason)
        runCatching { driver.hideKeyboard() }
        return this
    }

    fun isDoneShown(): Boolean = waits.isVisibleNow(done)

    /** DONE is off until a reason is chosen; with "Other" until the text has something besides spaces. */
    fun isDoneEnabled(): Boolean {
        val el = driver.findElements(done).firstOrNull() ?: return false
        if (el.getAttribute("enabled") == "false") return false
        // Compose puts enabled on the clickable button node that holds the label
        return driver.findElements(By.xpath("//*[@text='DONE']/ancestor::*[@clickable='true' or @enabled='false'][1]"))
            .firstOrNull()?.getAttribute("enabled") != "false"
    }

    /** Picks "Other" without typing, which shows the Enter Reason box. */
    fun chooseOtherWithoutText(): PickMeReasonSheet {
        tap(text(OTHER))
        waits.visible(enterReasonTitle)
        return this
    }

    /** Replaces the Enter Reason text with [reason] and hides the keyboard. */
    fun typeReason(reason: String): PickMeReasonSheet {
        val box = waits.visible(reasonBox)
        box.clear()
        if (reason.isNotEmpty()) box.sendKeys(reason)
        runCatching { driver.hideKeyboard() }
        return this
    }

    fun isShown(timeout: Duration = Duration.ofSeconds(1)): Boolean =
        waits.appears(By.xpath("//*[@text='Select Reason' or @text='Enter Reason']"), timeout)

    /** Waits until the sheet closes on its own (e.g. the request it was for went away); true if it did. */
    fun waitUntilClosed(timeout: Duration = Duration.ofSeconds(20)): Boolean =
        runCatching { waits.gone(By.xpath("//*[@text='Select Reason' or @text='Enter Reason']"), timeout) }.getOrDefault(false)

    /** Taps DONE without waiting for the sheet to close (for a send expected to fail). */
    fun tapDoneOnly() = tap(done)

    /** DONE: sends the reject (or the move to the queue). Waits for the sheet to close. */
    fun tapDone() {
        tap(done)
        waits.gone(done, Duration.ofSeconds(60))
    }

    companion object {
        const val SHUTTLE_FULL = "Shuttle is Full"
        const val SPECIAL_REQUEST = "Can’t Fulfill Special Request"
        const val SERVICE_UNAVAILABLE = "Service Temporarily Unavailable"
        const val OTHER = "Other"
        val REASONS = listOf(SHUTTLE_FULL, SPECIAL_REQUEST, SERVICE_UNAVAILABLE, OTHER)
    }
}
