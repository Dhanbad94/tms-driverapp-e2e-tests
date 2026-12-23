package tms.driver.backend

import org.openqa.selenium.json.Json
import tms.driver.core.config.Credentials
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.net.http.HttpTimeoutException
import java.time.Duration
import java.util.Base64

/**
 * Test-side client for the Fixed Route driver API, logged in as the Pick Me driver. It is used to check what the app sent
 * (shuttle held, trip running) and to put the driver back in a clean state after a test (trip ended, shuttle released).
 * Same contract as the Playwright rider suite's utils/api/pick-me-driver-client.ts:
 *
 *  - `POST /login` with the gateway's Basic auth returns a bearer token. Logging in here signs the app out on the device, so
 *    only call it when the app session is over (after the test) or when the test expects it;
 *  - `GET dashboard` (`trip_start`, `route_id` of the running trip), `GET route-list`, `GET shuttle-list` (`response.shuttles[{id, name, vin, serial, assigned}]`), `GET trip-details`
 *    (`response.shuttle_id`, 0 when no shuttle is held);
 *  - `POST pick-shuttle {shuttle_update: vin, previous_driver: 0}`; an empty vin releases the shuttle (the answer can hang,
 *    so the release is confirmed through trip-details);
 *  - `POST end-trip {route_id}`: refused while a Pick Me rider is unmarked, listing them in `response.pending_pick_me`;
 *  - `POST pickup-status {request_id, pickup_status}` (1 picked up, 0 no show).
 *
 * Answers are HTTP 200 for most outcomes with the result in the body's `code`.
 */
class PickMeDriverConfig(
    val baseUrl: String,
    private val gatewayUser: String,
    private val gatewayPass: String,
    private val driver: Credentials,
) {
    init { DriverApiConfig.requireNonProductionHost(baseUrl) }

    internal fun gatewayAuth(): String =
        "Basic " + Base64.getEncoder().encodeToString("$gatewayUser:$gatewayPass".toByteArray())

    internal fun phone(): String = driver.phoneDigits()
    internal fun isd(): String = driver.isdCode.filter { it.isDigit() }
    internal fun passcode(): String = driver.passcode

    override fun toString() = "PickMeDriverConfig(baseUrl=$baseUrl, driver=***, gateway=***)"

    companion object {
        const val STAGING_URL = "https://driverapi-staging.trackmyshuttle.com/driver/api/v1"

        /**
         * TMS_PICKME_DRIVER_API_URL (staging default [STAGING_URL]), the gateway's TMS_PICKME_DRIVER_GATEWAY_USER / _PASS, and
         * the Pick Me driver's TMS_PICKME_DRIVER_PHONE / _PASSCODE. Null when any of them is missing, so callers can skip.
         */
        fun fromEnvironment(envName: String, driverPrefix: String = "TMS_PICKME_DRIVER"): PickMeDriverConfig? {
            fun env(name: String) = System.getenv(name)?.takeIf { it.isNotBlank() }
            val url = env("TMS_PICKME_DRIVER_API_URL") ?: STAGING_URL.takeIf { envName == "staging" } ?: return null
            return PickMeDriverConfig(
                baseUrl = url,
                gatewayUser = env("TMS_PICKME_DRIVER_GATEWAY_USER") ?: return null,
                gatewayPass = env("TMS_PICKME_DRIVER_GATEWAY_PASS") ?: return null,
                driver = Credentials.fromEnvironment(driverPrefix) ?: return null,
            )
        }
    }
}

/** One answer of the driver API: the body's `code`, `message` and `response` object. */
data class DriverAnswer(val code: Int, val message: String, val response: Map<*, *>) {
    val ok: Boolean get() = code == 200
}

/** A row of `shuttle-list`. */
data class ApiShuttle(val id: Long, val name: String, val vin: String, val serial: String, val assigned: Boolean)

class PickMeDriverClient private constructor(
    private val config: PickMeDriverConfig,
    private val http: HttpClient,
    private val token: String,
) {
    companion object {
        private val json = Json()
        private val defaultHttp: HttpClient = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build()

        /** Logs the Pick Me driver in. This signs the app out on the device. */
        fun login(config: PickMeDriverConfig, http: HttpClient = defaultHttp): PickMeDriverClient {
            val body = mapOf(
                "phone_no" to config.phone(),
                "isd_code" to config.isd(),
                "passcode" to config.passcode(),
                "device_id" to "tms-appium-e2e-pickme",
                "device_type" to "1",
                "platform" to "1",
                "model" to "Appium-Automation",
                "version" to "1.0",
                "device_token" to "tms-appium-e2e-token",
                "device_mac" to "00:00:00:00:00:00",
                "device_ip_address" to "127.0.0.1",
            )
            // The staging/pre-production gateway sometimes answers 5xx or an HTML page; retry those, and say the HTTP status when it stays.
            var lastError: DriverApiException? = null
            for (attempt in 1..3) {
                if (attempt > 1) Thread.sleep(attempt * 3000L)
                val reply = sendRaw(http, config.baseUrl, "POST", "login", body, config.gatewayAuth(), Duration.ofSeconds(30))
                val token = reply.json["token"]?.toString()
                if (!token.isNullOrBlank()) return PickMeDriverClient(config, http, token)
                val code = (reply.json["code"] as? Number)?.toInt() ?: 0
                if (reply.json.isEmpty() || reply.status >= 500) {
                    val snippet = reply.body.take(80).replace(Regex("\\s+"), " ")
                    lastError = DriverApiException(code, "login failed: HTTP ${reply.status}, " + (if (reply.json.isEmpty()) "non-JSON body '$snippet'" else reply.json["message"]?.toString().orEmpty()) + " (attempt $attempt of 3)")
                    continue
                }
                throw DriverApiException(code, reply.json["message"]?.toString().orEmpty().ifBlank { "login failed: HTTP ${reply.status}" })
            }
            throw lastError!!
        }

        private class Reply(val status: Int, val body: String, val json: Map<*, *>)

        private fun send(
            http: HttpClient,
            baseUrl: String,
            method: String,
            path: String,
            body: Map<String, Any?>?,
            authorization: String,
            timeout: Duration,
        ): Map<*, *> = sendRaw(http, baseUrl, method, path, body, authorization, timeout).json

        private fun sendRaw(
            http: HttpClient,
            baseUrl: String,
            method: String,
            path: String,
            body: Map<String, Any?>?,
            authorization: String,
            timeout: Duration,
        ): Reply {
            val builder = HttpRequest.newBuilder(URI.create(baseUrl.trimEnd('/') + "/" + path))
                .timeout(timeout)
                .header("Accept", "application/json")
                .header("Authorization", authorization)
                .method(method, if (body == null) HttpRequest.BodyPublishers.noBody() else HttpRequest.BodyPublishers.ofString(SimpleJson.write(body)))
            if (body != null) builder.header("Content-Type", "application/json")
            val res = http.send(builder.build(), HttpResponse.BodyHandlers.ofString())
            val parsed = runCatching<Map<*, *>> { json.toType(res.body(), Map::class.java) }.getOrElse { emptyMap<String, Any?>() }
            return Reply(res.statusCode(), res.body().orEmpty(), parsed)
        }
    }

    private fun call(method: String, path: String, body: Map<String, Any?>? = null, timeout: Duration = Duration.ofSeconds(30)): DriverAnswer {
        val raw = send(http, config.baseUrl, method, path, body, "Bearer $token", timeout)
        return DriverAnswer(
            code = (raw["code"] as? Number)?.toInt() ?: 0,
            message = raw["message"]?.toString().orEmpty(),
            response = raw["response"] as? Map<*, *> ?: emptyMap<String, Any?>(),
        )
    }

    fun routeList(): DriverAnswer = call("GET", "route-list")

    fun tripDetails(): DriverAnswer = call("GET", "trip-details")

    fun shuttles(): List<ApiShuttle> = (call("GET", "shuttle-list").response["shuttles"] as? List<*>).orEmpty().mapNotNull { row ->
        val m = row as? Map<*, *> ?: return@mapNotNull null
        ApiShuttle(
            id = (m["id"] as? Number)?.toLong() ?: return@mapNotNull null,
            name = m["name"]?.toString().orEmpty(),
            vin = m["vin"]?.toString().orEmpty(),
            serial = m["serial"]?.toString().orEmpty(),
            assigned = m["assigned"] == true,
        )
    }

    /** Id of the shuttle the driver holds, 0 when none. */
    fun heldShuttleId(): Long = (tripDetails().response["shuttle_id"] as? Number)?.toLong() ?: 0L

    /**
     * The route of the trip the server has running for this driver, 0 when none: `dashboard` `trip_start` / `route_id`
     * (what the app reads on launch). trip-details keeps the last route id after a trip ends, and end-trip answers 200
     * with no trip running, so neither can tell (staging, 2026-12-08).
     */
    fun runningRouteId(): Long {
        val d = call("GET", "dashboard").response
        if (d["trip_start"] != true) return 0L
        return (d["route_id"] as? Number)?.toLong() ?: 0L
    }

    /** Whether the organisation counts riders at stops (`dashboard` `ridership_count`); true on the "Arrived At" count screens. */
    fun ridershipOn(): Boolean = call("GET", "dashboard").response["ridership_count"] == true

    /** The route's next scheduled trip (`route-list` `next_trip`), or null when it has none today. */
    fun nextTrip(routeId: Long): ScheduledTrip? {
        // route-list's response is a list, which call() does not keep
        val raw = send(http, config.baseUrl, "GET", "route-list", null, "Bearer $token", Duration.ofSeconds(30))
        return (raw["response"] as? List<*>).orEmpty().firstRoute(routeId)
    }

    private fun List<*>.firstRoute(routeId: Long): ScheduledTrip? {
        val route = mapNotNull { it as? Map<*, *> }.firstOrNull { ((it["id"] ?: it["route_id"]) as? Number)?.toLong() == routeId } ?: return null
        if (route["has_next_trip"] == false) return null
        return (route["next_trip"] as? Map<*, *>)?.let { ScheduledTrip.from(it) }
    }

    /** Today's trips of the route (`route-trips/<route>`). */
    fun routeTrips(routeId: Long): RouteTrips {
        val r = call("GET", "route-trips/$routeId").response
        return RouteTrips(
            serviceDate = r["service_date"]?.toString(),
            trips = (r["trips"] as? List<*>).orEmpty().mapNotNull { (it as? Map<*, *>)?.let { m -> ScheduledTrip.from(m) } },
        )
    }

    /** The route's stops in run order with coordinates (`new-route-details` `stop_list`). */
    fun routeStops(routeId: Long): List<RouteStop> =
        (call("POST", "new-route-details", mapOf("route_id" to routeId)).response["stop_list"] as? List<*>).orEmpty().mapNotNull { row ->
            val m = row as? Map<*, *> ?: return@mapNotNull null
            RouteStop(
                id = (m["stop_id"] as? Number)?.toLong() ?: return@mapNotNull null,
                name = m["name"]?.toString().orEmpty(),
                latitude = m["latitude"]?.toString()?.toDoubleOrNull() ?: return@mapNotNull null,
                longitude = m["longitude"]?.toString()?.toDoubleOrNull() ?: return@mapNotNull null,
                isOrigin = m["is_origin"] == true,
                isOnDemand = m["is_on_demand"] == true,
                polylinePosition = (m["polyline_position"] as? Number)?.toInt() ?: 0,
            )
        }

    /** The route's geofence polygon as (latitude, longitude) points (`route_details.route_geofence`). */
    fun routeGeofence(routeId: Long): List<Pair<Double, Double>> {
        val details = call("POST", "new-route-details", mapOf("route_id" to routeId)).response["route_details"] as? Map<*, *>
        val raw = details?.get("route_geofence") // a JSON text: [{"lat":..,"lng":..},..]
        if (raw is List<*>) return raw.mapNotNull { row -> (row as? Map<*, *>)?.let { m -> ((m["lat"] as? Number)?.toDouble() ?: return@mapNotNull null) to ((m["lng"] as? Number)?.toDouble() ?: return@mapNotNull null) } }
        return Regex("\"lat\"\\s*:\\s*(-?[0-9.]+)\\s*,\\s*\"lng\"\\s*:\\s*(-?[0-9.]+)").findAll(raw?.toString().orEmpty()).map { it.groupValues[1].toDouble() to it.groupValues[2].toDouble() }.toList()
    }

    /** The route's drawn line, as (latitude, longitude) points (`route_details.route_polyline`, "lat,lng*lat,lng*..."). */
    fun routePath(routeId: Long): List<Pair<Double, Double>> {
        val details = call("POST", "new-route-details", mapOf("route_id" to routeId)).response["route_details"] as? Map<*, *>
        return details?.get("route_polyline")?.toString().orEmpty().split("*").mapNotNull { point ->
            val (lat, lng) = point.split(",").takeIf { it.size == 2 } ?: return@mapNotNull null
            (lat.toDoubleOrNull() ?: return@mapNotNull null) to (lng.toDoubleOrNull() ?: return@mapNotNull null)
        }
    }

    fun pickShuttle(vin: String): DriverAnswer = call("POST", "pick-shuttle", mapOf("shuttle_update" to vin, "previous_driver" to 0))

    /** `pick-me-action`: 1 accept, 2 reject, 3 back to the queue; a reason for 2 and 3. */
    fun pickMeAction(requestId: String, action: Int, reason: String? = null): DriverAnswer =
        call("POST", "pick-me-action", buildMap {
            put("request_id", requestId); put("action", action); if (reason != null) put("reason", reason)
        })

    fun endTrip(routeId: Long): DriverAnswer = call("POST", "end-trip", mapOf("route_id" to routeId))

    fun markPickup(requestId: String, pickedUp: Boolean): DriverAnswer =
        call("POST", "pickup-status", mapOf("request_id" to requestId, "pickup_status" to if (pickedUp) 1 else 0))

    /**
     * Ends the driver's open trip on [routeId], if any. A Pick Me rider still unmarked blocks the end, so those are marked
     * no-show first. Returns the final answer (code 200 when a trip was ended; another code when there was none to end).
     */
    fun finishOpenTrip(routeId: Long): DriverAnswer {
        var ended = endTrip(routeId)
        val pending = (ended.response["pending_pick_me"] as? List<*>).orEmpty()
            .mapNotNull { (it as? Map<*, *>)?.get("request_id")?.toString() }
        if (!ended.ok && pending.isNotEmpty()) {
            pending.forEach { markPickup(it, pickedUp = false) }
            ended = endTrip(routeId)
            if (!ended.ok) throw DriverApiException(ended.code, "could not end the trip on route $routeId: ${ended.message}")
        }
        return ended
    }

    /** Lets go of the held shuttle and waits (30 s at most) until trip-details shows none. */
    fun releaseShuttle() {
        if (heldShuttleId() == 0L) return
        try {
            call("POST", "pick-shuttle", mapOf("shuttle_update" to "", "previous_driver" to 0), Duration.ofSeconds(15))
        } catch (e: HttpTimeoutException) {
            // The release answer can hang; trip-details below tells whether it took effect.
        }
        val end = System.nanoTime() + Duration.ofSeconds(30).toNanos()
        while (heldShuttleId() != 0L) {
            if (System.nanoTime() > end) throw DriverApiException(0, "the Pick Me driver still holds a shuttle after release")
            Thread.sleep(2_000)
        }
    }
}

/** A stop of a Fixed Route, in run order (`new-route-details`). */
data class RouteStop(
    val id: Long,
    val name: String,
    val latitude: Double,
    val longitude: Double,
    val isOrigin: Boolean,
    val isOnDemand: Boolean,
    /** Index of the stop on the route line; 0 for on-demand stops, which are off it. */
    val polylinePosition: Int = 0,
)
