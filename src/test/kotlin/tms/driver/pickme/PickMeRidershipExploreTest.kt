package tms.driver.pickme

import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.openqa.selenium.By
import tms.driver.backend.PickMeConfig
import tms.driver.backend.PickMeRiderClient
import tms.driver.base.DriverExtension
import tms.driver.core.config.Credentials
import tms.driver.core.driver.DriverSession
import tms.driver.core.report.Artifacts
import tms.driver.flows.pickme.RouteWalker
import tms.driver.pickme.PickMeTestSupport.acceptInTrip
import tms.driver.pickme.PickMeTestSupport.requestPickup

/** Throwaway exploration with ridership ON: records what the app shows as a trip is driven (not a pass/fail test). */
@Tag("pickme")
@Tag("device")
@ExtendWith(PickMeExtension::class, PickMeTripExtension::class, DriverExtension::class)
@DisplayName("Pick Me with ridership on: exploration")
class PickMeRidershipExploreTest {
    private lateinit var creds: Credentials
    private lateinit var walker: RouteWalker
    private lateinit var shuttleName: String

    @BeforeEach
    fun setUp(route: PickMeConfig, backend: PickMeDriverBackend) {
        creds = PickMeTestSupport.driverCredentials()
        val (shuttle, w) = PickMeTestSupport.prepareTrip(backend, route)
        shuttleName = shuttle
        walker = w.follow(backend.login().routePath(route.routeId))
    }

    private fun snap(label: String) {
        val texts = DriverSession.driver.findElements(By.xpath("//*[@text!='' or @content-desc!='']")).mapNotNull {
            runCatching { it.getAttribute("text").takeIf { t -> !t.isNullOrBlank() } ?: it.getAttribute("content-desc") }.getOrNull()
        }.filter { !it.isNullOrBlank() }.distinct()
        println("EXPLORE [$label] ${texts.joinToString(" | ")}")
        Artifacts(DriverSession.driver, DriverSession.config.artifactsDir.resolve("ridership-explore")).screenshot(label)
    }

    private fun tap(text: String) = runCatching { DriverSession.driver.findElement(By.xpath("//*[@text='$text']")).click() }.isSuccess

    private fun waitFor(text: String, seconds: Int): Boolean {
        repeat(seconds) {
            if (DriverSession.driver.findElements(By.xpath("//*[@text='$text']")).isNotEmpty()) return true
            Thread.sleep(1000)
        }
        return false
    }

    @Test
    @DisplayName("[EXPLORE] Drive a trip with a rider and record each screen")
    fun explore(route: PickMeConfig, rider: PickMeRiderClient) {
        val list = PickMeTestSupport.startTrip(PickMeTestSupport.logInToHome(creds), route, shuttleName)
        snap("01-trip-started")
        println("EXPLORE ridership screen opened at the origin by itself: ${waitFor("Arrived At", 30)}")
        snap("02-at-origin")
        tap("3"); snap("03-count-3")
        tap("GO TO NEXT STOP"); Thread.sleep(4000); snap("04-after-next-from-origin")

        val request = requestPickup(rider)
        acceptInTrip(list, route, rider, request)
        snap("05-accepted")
        val first = walker.stops[1]
        walker.driveTo(first.id)
        println("EXPLORE ridership opened by itself at ${first.name}: ${waitFor("Arrived At", 45)}")
        snap("06-at-${first.id}")
        tap("2"); snap("07-count-2")
        tap("GO TO NEXT STOP"); Thread.sleep(4000); snap("08-after-next")
        walker.driveTo(route.stopId)
        println("EXPLORE Pick Me Arrived opened by itself at ${route.stopName}: ${waitFor("PICK-UPS", 45)}")
        snap("09-at-pickme-stop")
    }
}
