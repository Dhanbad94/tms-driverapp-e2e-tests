package tms.driver.backend

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * A scheduled Fixed Route trip as the driver API sends it (`route-list` `next_trip`, `route-trips/<route>` `trips`).
 * Times are unix seconds. Two different buffer times (AppMapper, 4 Dec build):
 *  - [bufferOpensSec] = start − `buffer_min`: from then on START TRIP starts the scheduled trip; before it the app offers a
 *    separate trip;
 *  - [lateUntilSec] = the server's `buffer_until_unix` / `buffer_time_unix` (start + buffer): until then a late trip can
 *    still be started from the trip list.
 */
data class ScheduledTrip(
    val tripId: Long,
    val startTime: String,
    val startSec: Long?,
    val bufferMin: Long?,
    val lateUntilSec: Long?,
    val driverId: Long,
    val driverName: String,
    val isMine: Boolean,
    val isNext: Boolean,
) {
    val isUnassigned: Boolean get() = driverId == 0L
    val isOtherDriver: Boolean get() = driverId != 0L && !isMine
    val bufferOpensSec: Long? get() = startSec?.let { s -> bufferMin?.let { s - it * 60 } ?: s }

    companion object {
        internal fun from(m: Map<*, *>): ScheduledTrip? {
            val id = (m["trip_id"] as? Number)?.toLong() ?: return null
            return ScheduledTrip(
            tripId = id,
            startTime = m["start_time"]?.toString().orEmpty(),
            startSec = (m["start_time_unix"] as? Number)?.toLong(),
            bufferMin = (m["buffer_min"] as? Number)?.toLong(),
            lateUntilSec = ((m["buffer_until_unix"] ?: m["buffer_time_unix"]) as? Number)?.toLong(),
            driverId = (m["driver_id"] as? Number)?.toLong() ?: 0L,
            driverName = m["driver_name"]?.toString().orEmpty(),
            isMine = m["is_mine"] == true,
            isNext = m["is_next"] == true,
            )
        }
    }
}

/** `route-trips/<route>`: the service day and its trips. */
data class RouteTrips(val serviceDate: String?, val trips: List<ScheduledTrip>)

/**
 * What the app should show for a schedule, mirrored from its source (v2.0.7, 4 Dec build) so the tests can compute the
 * expected text from the API's times: TripStartsInChip.kt, BindingAdapters.formatEta, StartTripPopup.kt and
 * AppMapper.toTripListContent. The start-trip popups format times in the device's zone;
 * the trip list shows the server's text, which is in the organisation's zone.
 */
object ScheduleText {
    /** The placeholder trip duration the start-trip popups use until the API sends one. */
    const val PLACEHOLDER_TRIP_DURATION_SEC = 45 * 60L

    /** formatEta: "Arrived" under a minute, "24 min", "2 hr", "7 hr 39 min" (seconds rounded up to the minute). */
    fun formatEta(seconds: Long): String {
        val minutes = ((seconds + 59) / 60).toInt()
        return when {
            minutes < 1 -> "Arrived"
            minutes < 60 -> "$minutes min"
            minutes % 60 == 0 -> "${minutes / 60} hr"
            else -> "${minutes / 60} hr ${minutes % 60} min"
        }
    }

    /** The chip on a route card or trip row, upper-cased like the app: STARTS IN …, STARTS NOW, TRIP DELAYED BY …. */
    fun chip(startSec: Long, nowSec: Long): String {
        val left = startSec - nowSec
        val delayedMin = -left / 60
        val text = when {
            left > 0 -> "Starts in " + formatEta(((left + 59) / 60) * 60)
            left < 0 && delayedMin > 0 -> "Trip delayed by " + formatEta(delayedMin * 60)
            else -> "Starts now"
        }
        return text.uppercase()
    }

    /** The chip texts possible within [slackSec] either side of [nowSec] (the clock moves while a test reads the screen). */
    fun chipsAround(startSec: Long, nowSec: Long, slackSec: Long = 90): Set<String> =
        (-slackSec..slackSec step 30).map { chip(startSec, nowSec + it) }.toSet()

    /** "02:00 PM" in [zone]. */
    fun clock(sec: Long, zone: ZoneId): String =
        DateTimeFormatter.ofPattern("hh:mm a", Locale.US).format(Instant.ofEpochSecond(sec).atZone(zone))

    /** "Today, Dec 9 2026" header of the trip list (or the bare date when the service day is not today). */
    fun tripListHeader(serviceDate: String, today: LocalDate): String {
        val date = LocalDate.parse(serviceDate)
        val text = date.format(DateTimeFormatter.ofPattern("MMM d yyyy", Locale.US))
        return if (date == today) "Today, $text" else text
    }

    /** Which start-trip popup START TRIP should show for [trip] at [nowSec]: null means none (start straight away). */
    fun expectedPopup(trip: ScheduledTrip?, nowSec: Long): ExpectedPopup? {
        if (trip == null || trip.tripId == 0L) return null
        if (trip.isOtherDriver) return ExpectedPopup.TakeOver(trip.driverName)
        val start = trip.startSec ?: return null
        if (nowSec >= (trip.bufferOpensSec ?: start)) return null
        val end = nowSec + PLACEHOLDER_TRIP_DURATION_SEC
        return ExpectedPopup.SeparateTrip(conflict = end > start, gapMinutes = Math.abs(start - end) / 60)
    }

    /**
     * Whether a trip-list row can be started at [nowSec] (AppMapper.canStartAt): an upcoming trip only if it is the earliest
     * upcoming one; a trip whose start has passed until its buffer ends.
     */
    fun canStart(trip: ScheduledTrip, all: List<ScheduledTrip>, nowSec: Long): Boolean {
        val start = trip.startSec ?: return true
        if (start > nowSec) {
            val next = all.filter { (it.startSec ?: 0) > nowSec }.minByOrNull { it.startSec!! }
            return next?.tripId == trip.tripId
        }
        return trip.lateUntilSec?.let { nowSec < it } ?: true
    }
}

sealed interface ExpectedPopup {
    data class TakeOver(val driverName: String) : ExpectedPopup
    /** "Start a separate trip now?": [conflict] shows the red "Conflict: …" line; [gapMinutes] is the minutes in that line. */
    data class SeparateTrip(val conflict: Boolean, val gapMinutes: Long) : ExpectedPopup
}
