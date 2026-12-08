package tms.driver.explore

import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.openqa.selenium.By
import tms.driver.base.DriverExtension
import tms.driver.core.config.Credentials
import tms.driver.core.device.Adb
import tms.driver.core.driver.DriverSession
import tms.driver.core.report.Artifacts
import tms.driver.flows.LoginFlow
import tms.driver.screens.Ids
import tms.driver.screens.pickme.PickMeHomeScreen

/**
 * Developer tool (tag "explore"): walks the Pick Me driver through START TRIP on the Pick Me route with the UI only, and
 * records each screen: the start-trip popup (if any), the shuttle dialogs, the Fixed Route trip screen and the COMPLETE
 * TRIP confirmation. It ends the trip it starts through the app. Nothing is asserted.
 */
@Tag("explore")
@Tag("device")
@ExtendWith(DriverExtension::class)
@DisplayName("Explore: Pick Me driver trip start and end")
class ExplorePickMeTripTest {
    private val d get() = DriverSession.driver
    private val shots by lazy { Artifacts(d, DriverSession.config.artifactsDir.resolve("ExplorePickMeTrip")) }

    private fun byText(t: String): By = By.xpath("//*[@text='$t']")
    private fun tap(by: By): Boolean = runCatching { d.findElement(by).click(); true }.getOrDefault(false)
    private fun shown(by: By): Boolean = d.findElements(by).any { runCatching { it.isDisplayed }.getOrDefault(false) }

    private fun snap(label: String, waitMs: Long = 2_500) {
        Thread.sleep(waitMs)
        shots.screenshot(label); shots.pageSource(label)
        val texts = d.findElements(By.xpath("//*[@text!='']")).mapNotNull { runCatching { it.text }.getOrNull() }.filter { it.isNotBlank() }
        println("EXPLORE [$label] ${texts.joinToString(" | ").take(1500)}")
    }

    @Test
    @DisplayName("[EXPLORE-PM-TRIP] START TRIP and COMPLETE TRIP on the Pick Me route")
    fun capture() {
        val creds = Credentials.fromEnvironment("TMS_PICKME_DRIVER"); assumeTrue(creds != null)
        require(!creds!!.phoneDigits().endsWith("9205313838"))
        val route = System.getenv("TMS_PICKME_ROUTE_NAME") ?: "E Block Sector 55 Market"
        runCatching { Adb(DriverSession.config.udid).setEmulatorLocation(28.4296, 77.1003) }

        LoginFlow(creds).loginToHome()
        val home = PickMeHomeScreen().waitUntilShown()
        snap("01-home")
        home.expandRoute(route)
        snap("02-route-expanded")
        home.tapStartTrip(route)
        snap("03-after-start-trip")

        if (shown(byText("Start a separate trip now?")) || shown(byText("Take over this trip?"))) {
            if (shown(byText("Take over this trip?"))) { tap(byText("CANCEL")); snap("04-take-over-cancelled"); return }
            if (!tap(byText("START ANYWAY"))) tap(byText("START TRIP"))
            snap("04-after-separate-trip")
        }
        if (shown(byText("Please pick shuttle to start trip."))) {
            // SELECT SHUTTLE (vertical button layout)
            if (!tap(Ids.by("btn_positive_vert"))) tap(Ids.by("btn_positive"))
            snap("05-select-shuttle-list", 4_000)
            val name = System.getenv("TMS_EXPLORE_SHUTTLE") ?: d.findElements(Ids.by("atv_name")).last().text
            tap(By.xpath("//*[@resource-id='${Ids.of("atv_name")}' and @text='$name']"))
            snap("06-shuttle-chosen-$name")
            if (shown(Ids.by("btn_pickup_another"))) { snap("06b-belongs-to-another"); tap(Ids.by("btn_pickup_another")); return }
            tap(Ids.by("btn_apply"))
            snap("07-after-apply", 4_000)
            if (shown(Ids.by("btn_pickup_another"))) { snap("07b-alert"); tap(Ids.by("btn_pickup_another")); return }
        }
        if (shown(Ids.by("btn_positive_vert"))) {
            snap("07c-confirm-shuttle", 0)
            tap(Ids.by("btn_positive_vert"))
            snap("08-after-confirm-shuttle", 4_000)
        }
        repeat(20) { if (!shown(Ids.by("end_btn"))) Thread.sleep(3_000) }
        snap("09-trip-screen")
        if (!tap(Ids.by("end_btn"))) return
        snap("10-end-trip-dialog")
        if (!tap(Ids.by("btn_positive_vert"))) tap(Ids.by("btn_positive"))
        snap("11-after-end-trip", 6_000)
    }
}
