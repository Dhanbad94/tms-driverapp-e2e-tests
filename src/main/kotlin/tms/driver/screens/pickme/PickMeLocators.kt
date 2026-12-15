package tms.driver.screens.pickme

import io.appium.java_client.android.AndroidDriver
import org.openqa.selenium.By
import org.openqa.selenium.Rectangle
import tms.driver.core.wait.Waits

/**
 * Locators for the Fixed Route (Pick Me) screens of driver app v2.0.7 (versionCode 135).
 *
 * Home and its bottom sheets are Jetpack Compose with no test tags, so apart from the toolbar and bottom navigation
 * nothing has a resource-id: elements are found by their visible text (confirmed in staging UI dumps, 2026-12-07).
 * Compose puts the click handler on a parent View, but UiAutomator2 taps the centre of the text, which lands inside it.
 * If the developers add test tags (testTagsAsResourceId), switch these to ids.
 */
internal object PickMeLocators {
    /**
     * The row lookups use `following::...[1]`, which the server's default XPath 2 engine fails on
     * ("ArrayList\$ListItr cannot be cast to NodeType"); XPath 1 handles it. Set once per session by each Pick Me screen.
     */
    fun useXPath1(driver: AndroidDriver) {
        runCatching { driver.setSetting("enforceXPath1", true) }
    }

    private fun literal(s: String): String =
        if (!s.contains('\'')) "'$s'" else "concat('" + s.replace("'", "', \"'\", '") + "')"

    fun text(t: String): By = By.xpath("//*[@text=${literal(t)}]")
    /** The button text is upper-cased by some styles and not others, so both are accepted. */
    fun textStartingIgnoreCase(t: String): By =
        By.xpath("//*[starts-with(translate(@text, 'ABCDEFGHIJKLMNOPQRSTUVWXYZ', 'abcdefghijklmnopqrstuvwxyz'), ${literal(t.lowercase())})]")

    fun textStarting(t: String): By = By.xpath("//*[starts-with(@text, ${literal(t)})]")
    fun textContaining(t: String): By = By.xpath("//*[contains(@text, ${literal(t)})]")
    fun desc(d: String): By = By.xpath("//*[@content-desc=${literal(d)}]")

    /** The first element with text [target] after the element with text [anchor] in document order (the same row of a sheet). */
    fun textAfter(anchor: String, target: String): By =
        By.xpath("//*[@text=${literal(anchor)}]/following::*[@text=${literal(target)}][1]")

    /**
     * Waits until the element stops moving, then returns. Bottom sheets slide up for a moment after they appear, and a tap
     * during the slide is lost (seen on REJECT on 2026-12-07).
     */
    fun waitUntilSettled(waits: Waits, by: By, attempts: Int = 10) {
        var last: Rectangle? = null
        repeat(attempts) {
            val now = runCatching { waits.visible(by).rect }.getOrNull()
            if (now != null && now == last) return
            last = now
            Thread.sleep(250)
        }
    }
}
