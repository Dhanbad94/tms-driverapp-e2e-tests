package tms.driver.flows.pickme

import tms.driver.backend.RouteStop
import tms.driver.core.device.Adb

/**
 * Moves the emulator along a Fixed Route, stop by stop, with `adb emu geo fix`. The app sends these fixes to the server,
 * whose `driver_board` socket then decides the upcoming stop and its ETA; that is what makes a stop "upcoming" and offers
 * arrival in the app.
 *
 * Moves are straight lines between stops in [steps] fixes, [stepMillis] apart, so the speed looks like driving rather than
 * a jump. [stops] come from the driver API (`new-route-details`), in run order.
 */
class RouteWalker(
    private val adb: Adb,
    val stops: List<RouteStop>,
    private val steps: Int = 6,
    private val stepMillis: Long = 4_000,
) {
    init { require(stops.isNotEmpty()) { "the route has no stops" } }

    var position: Int = 0
        private set

    /** Puts the emulator at the first stop (the origin), where a trip starts. */
    fun atOrigin(): RouteWalker {
        val origin = stops.first()
        adb.setEmulatorLocation(origin.latitude, origin.longitude)
        position = 0
        return this
    }

    fun indexOf(stopId: Long): Int = stops.indexOfFirst { it.id == stopId }.also {
        require(it >= 0) { "stop $stopId is not on the route: ${stops.map { s -> s.id }}" }
    }

    /** Drives from the current stop through every stop in between to [stopId], pausing [dwellMillis] at each. */
    fun driveTo(stopId: Long, dwellMillis: Long = 10_000) {
        val target = indexOf(stopId)
        require(target >= position) { "stop $stopId is behind the shuttle (at index $position)" }
        while (position < target) {
            val from = stops[position]
            val to = stops[position + 1]
            for (k in 1..steps) {
                val f = k.toDouble() / steps
                adb.setEmulatorLocation(from.latitude + (to.latitude - from.latitude) * f, from.longitude + (to.longitude - from.longitude) * f)
                Thread.sleep(stepMillis)
            }
            position++
            Thread.sleep(dwellMillis)
        }
    }
}
