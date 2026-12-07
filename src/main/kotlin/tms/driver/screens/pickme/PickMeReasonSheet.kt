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
