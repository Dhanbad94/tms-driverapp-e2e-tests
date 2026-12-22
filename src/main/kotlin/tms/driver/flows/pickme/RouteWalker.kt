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

    private var path: List<Pair<Double, Double>> = emptyList()
    private var pathIndex = 0

    /** Called after every fix sent while following the route line, with the position just sent. */
    var onFix: ((Double, Double) -> Unit)? = null

    /**
     * From now on [driveTo] and [returnToOrigin] follow [routeLine] (the route's drawn line) with fixes at most
     * [MAX_FIX_METRES] apart, instead of straight lines between stops.
     */
    fun follow(routeLine: List<Pair<Double, Double>>): RouteWalker {
        require(routeLine.size > 1) { "the route line has no points" }
        path = routeLine
        return this
    }

    /** Sends fixes from where the shuttle is, through the route line up to [untilIndex], ending at [end]. */
    private fun driveAlong(start: Pair<Double, Double>, untilIndex: Int, end: Pair<Double, Double>) {
        val points = listOf(start) + (if (untilIndex > pathIndex) path.subList(pathIndex + 1, untilIndex + 1) else emptyList()) + end
        points.zipWithNext().forEach { (a, b) ->
            val pieces = kotlin.math.ceil(metres(a, b) / MAX_FIX_METRES).toInt()
            for (k in 1..pieces) {
                val f = k.toDouble() / pieces
                val lat = a.first + (b.first - a.first) * f
                val lng = a.second + (b.second - a.second) * f
                adb.setEmulatorLocation(lat, lng)
                Thread.sleep(stepMillis)
                onFix?.invoke(lat, lng)
            }
        }
        pathIndex = maxOf(pathIndex, untilIndex)
    }

    /** Where on the route line the leg to `stops[next]` ends; an on-demand stop is left from its nearest point. */
    private fun pathIndexFor(next: Int): Int {
        val stop = stops[next]
        if (!stop.isOnDemand) return stop.polylinePosition.coerceIn(pathIndex, path.lastIndex)
        val limit = stops.drop(next + 1).firstOrNull { !it.isOnDemand }?.polylinePosition?.coerceIn(pathIndex, path.lastIndex) ?: path.lastIndex
        return (pathIndex..limit).minBy { metres(path[it], stop.latitude to stop.longitude) }
    }

    /** Puts the emulator at the first stop (the origin), where a trip starts. */
    fun atOrigin(): RouteWalker {
        val origin = stops.first()
        adb.setEmulatorLocation(origin.latitude, origin.longitude)
        position = 0
        pathIndex = 0
        return this
    }

    fun indexOf(stopId: Long): Int = stops.indexOfFirst { it.id == stopId }.also {
        require(it >= 0) { "stop $stopId is not on the route: ${stops.map { s -> s.id }}" }
    }

    /**
     * After the last stop: drives back to the origin, which ends the loop. The server then marks the driver board
     * `last_segment`, and with ridership off the app ends the trip on its own (app 2.0.8).
     */
    fun returnToOrigin(dwellMillis: Long = 10_000) {
        val from = stops[position]
        val origin = stops.first()
        if (path.isNotEmpty()) {
            driveAlong(from.latitude to from.longitude, path.lastIndex, origin.latitude to origin.longitude)
            pathIndex = 0
        } else {
            for (k in 1..steps) {
                val f = k.toDouble() / steps
                adb.setEmulatorLocation(from.latitude + (origin.latitude - from.latitude) * f, from.longitude + (origin.longitude - from.longitude) * f)
                Thread.sleep(stepMillis)
            }
        }
        position = 0
        Thread.sleep(dwellMillis)
    }

    /**
     * The app opens a stop's screen only when the server's ETA is below 60 s (exactly 60 s does not count: intended). A
     * shuttle standing on a stop can be held at 60 s, so this backs off about 30 m and drives onto the stop again, which
     * makes the server recompute the ETA.
     */
    fun nudge() {
        val at = stops[position]
        for (offset in listOf(0.00030, 0.00015, 0.0)) {
            adb.setEmulatorLocation(at.latitude + offset, at.longitude)
            Thread.sleep(stepMillis)
        }
    }

    /** Drives from the current stop through every stop in between to [stopId], pausing [dwellMillis] at each. */
    fun driveTo(stopId: Long, dwellMillis: Long = 10_000) {
        val target = indexOf(stopId)
        require(target >= position) { "stop $stopId is behind the shuttle (at index $position)" }
        while (position < target) {
            val from = stops[position]
            val to = stops[position + 1]
            if (path.isNotEmpty()) {
                driveAlong(from.latitude to from.longitude, pathIndexFor(position + 1), to.latitude to to.longitude)
            } else {
                for (k in 1..steps) {
                    val f = k.toDouble() / steps
                    adb.setEmulatorLocation(from.latitude + (to.latitude - from.latitude) * f, from.longitude + (to.longitude - from.longitude) * f)
                    Thread.sleep(stepMillis)
                }
            }
            position++
            Thread.sleep(dwellMillis)
        }
    }

    /**
     * Drives along the route line to `stops[target]` without stopping at the stops in between (forward), or back along the
     * line (target behind the shuttle). Drivers may go to any stop at any time; this is the out-of-sequence move.
     */
    fun jumpTo(target: Int, dwellMillis: Long = 10_000) {
        require(path.isNotEmpty()) { "jumpTo needs the route line: call follow() first" }
        val from = stops[position]
        val to = stops[target]
        if (target > position) {
            driveAlong(from.latitude to from.longitude, pathIndexFor(target).coerceAtLeast(pathIndex), to.latitude to to.longitude)
        } else if (target < position) {
            val toIndex = to.polylinePosition.coerceIn(0, path.lastIndex)
            val back = path.subList(minOf(toIndex, pathIndex), pathIndex + 1).reversed()
            (listOf(from.latitude to from.longitude) + back + (to.latitude to to.longitude)).zipWithNext().forEach { (a, b) ->
                val pieces = kotlin.math.ceil(metres(a, b) / MAX_FIX_METRES).toInt().coerceAtLeast(1)
                for (k in 1..pieces) {
                    val f = k.toDouble() / pieces
                    val lat = a.first + (b.first - a.first) * f
                    val lng = a.second + (b.second - a.second) * f
                    adb.setEmulatorLocation(lat, lng); Thread.sleep(stepMillis); onFix?.invoke(lat, lng)
                }
            }
            pathIndex = toIndex
        }
        position = target
        Thread.sleep(dwellMillis)
    }

    /** Straight, slow fixes to a point (an excursion off the route line); [position] and the line index are unchanged. */
    fun driveToPoint(lat: Double, lng: Double, from: Pair<Double, Double>, stepMetres: Double = 40.0, pauseMillis: Long = 4_000) {
        val pieces = kotlin.math.ceil(metres(from, lat to lng) / stepMetres).toInt().coerceAtLeast(1)
        for (k in 1..pieces) {
            val f = k.toDouble() / pieces
            val la = from.first + (lat - from.first) * f
            val ln = from.second + (lng - from.second) * f
            adb.setEmulatorLocation(la, ln); Thread.sleep(pauseMillis); onFix?.invoke(la, ln)
        }
    }

    companion object {
        const val MAX_FIX_METRES = 80.0

        /** Distance between two (latitude, longitude) points; flat-earth, good enough over a route. */
        fun metres(a: Pair<Double, Double>, b: Pair<Double, Double>): Double =
            kotlin.math.hypot((a.first - b.first) * 111_000, (a.second - b.second) * 111_000 * kotlin.math.cos(Math.toRadians(a.first)))
    }
}
