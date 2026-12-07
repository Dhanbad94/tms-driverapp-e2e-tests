package tms.driver.backend

import org.openqa.selenium.json.Json
import java.net.URI
import java.net.URLEncoder
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.charset.StandardCharsets
import java.time.Duration
import java.util.UUID

/**
 * Test-side client for the rider's Fixed Route Pick Me API, used to put a Pick Me request in front of the driver app.
 * It calls the API the way the rider web app does (same contract as the Playwright rider suite's utils/api/pick-me-client.ts):
 *
 *  - `POST <ride host>/api/auth/guest` mints a guest rider JWT (public route of the rider web app);
 *  - `POST <api host>/rider/api/v3/pick-me-request/` creates the request;
 *  - `GET  .../pick-me-request/<uid>` reads it (the creating session, or `x-pickme-key: <owner key>`);
 *  - `POST .../pick-me-request/<uid>/cancel` cancels it.
 *
 * Every call sends `Authorization: Bearer <guest JWT>` and `token-id: <org, lower case>`. The API answers HTTP 200 for most
 * outcomes and puts the result in the body's `code` (200 ok, 204 not found, 400 invalid, 401 no auth).
 * Confirmed against staging on 2026-12-07 (create, read, cancel; a driver reject reads back as "rejected", an accept as
 * "accepted" with pickup_state "waiting", a move to the queue as "pending" again).
 */
class PickMeApiException(val code: Int, message: String) : RuntimeException("Pick Me API error $code: $message")

/** Where the requests go and what they contain. Nothing secret: the guest JWT is minted per client. */
data class PickMeConfig(
    val rideUrl: String,
    val apiUrl: String,
    val org: String,
    val routeId: Long,
    val routeName: String,
    val stopId: Long,
    val stopName: String,
    val riderCountryCode: String,
    val riderPhone: String,
) {
    init {
        DriverApiConfig.requireNonProductionHost(rideUrl)
        DriverApiConfig.requireNonProductionHost(apiUrl)
    }

    companion object {
        /**
         * Staging defaults: org AUTOFR, route 2499 "E Block Sector 55 Market" (its schedule is never edited), on-demand stop
         * 18607 "Sector 57/58 Chowk", and the team's rider phone +91 8676913831. Each value can be overridden with
         * TMS_PICKME_RIDE_URL, _API_URL, _ORG, _ROUTE_ID, _ROUTE_NAME, _STOP_ID, _STOP_NAME, _RIDER_ISD, _RIDER_PHONE.
         * Other environments have no defaults: they need at least the URLs, route and stop set, or this returns null.
         */
        fun fromEnvironment(envName: String): PickMeConfig? {
            fun env(name: String) = System.getenv("TMS_PICKME_$name")?.takeIf { it.isNotBlank() }
            val staging = envName == "staging"
            fun value(name: String, stagingDefault: String) = env(name) ?: stagingDefault.takeIf { staging }
            return PickMeConfig(
                rideUrl = value("RIDE_URL", "https://rider-staging.trackmyshuttle.com") ?: return null,
                apiUrl = value("API_URL", "https://riderapi-staging.trackmyshuttle.com") ?: return null,
                org = value("ORG", "AUTOFR") ?: return null,
                routeId = (value("ROUTE_ID", "2499") ?: return null).toLong(),
                routeName = value("ROUTE_NAME", "E Block Sector 55 Market") ?: return null,
                stopId = (value("STOP_ID", "18607") ?: return null).toLong(),
                stopName = value("STOP_NAME", "Sector 57/58 Chowk") ?: return null,
                riderCountryCode = env("RIDER_ISD") ?: "+91",
                riderPhone = env("RIDER_PHONE") ?: "8676913831",
            )
        }
    }
}

/** One request as the API reads it back. */
data class PickMeRequestState(val code: Int, val status: String?, val pickupState: String?, val message: String) {
    /** Cancelled, rejected or expired by the server, or served by a driver: nothing left to clean up. */
    val closed: Boolean get() = status in CLOSED || pickupState in SERVED

    companion object {
        val CLOSED = setOf("cancelled", "rejected", "expired")
        val SERVED = setOf("picked_up", "no_show", "skipped", "trip_ended")
    }
}

data class CreatedPickMe(val uid: String, val ownerKey: String?)

/**
 * A guest rider for [config]'s org. Remembers every request it creates so [cancelEverythingCreated] can close them.
 * The rider name is unique per client, so a test can find its own request among others on the same route.
 */
class PickMeRiderClient(
    private val config: PickMeConfig,
    val riderName: String = "Automation Rider " + UUID.randomUUID().toString().take(4).uppercase(),
    private val http: HttpClient = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(15)).build(),
) {
    private val json = Json()
    private val org = config.org.lowercase()
    private val deviceId = "driverapp-e2e-" + UUID.randomUUID().toString().take(8)
    private val token: String by lazy { mintGuestToken() }
    private val created = mutableListOf<CreatedPickMe>()

    private data class Answer(val http: Int, val map: Map<*, *>) {
        val code: Int get() = (map["code"] as? Number)?.toInt() ?: http
        val message: String get() = map["message"]?.toString().orEmpty()
        val response: Map<*, *> get() = map["response"] as? Map<*, *> ?: emptyMap<String, Any?>()
    }

    private fun send(url: String, body: Map<String, Any?>?, headers: Map<String, String>): Answer {
        val builder = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(60))
            .header("Accept", "application/json").header("Content-Type", "application/json")
        headers.forEach { (k, v) -> builder.header(k, v) }
        if (body == null) builder.GET() else builder.POST(HttpRequest.BodyPublishers.ofString(SimpleJson.write(body)))
        val res = http.send(builder.build(), HttpResponse.BodyHandlers.ofString())
        val map: Map<*, *> = runCatching<Map<*, *>> { json.toType(res.body(), Map::class.java) }.getOrElse { emptyMap<String, Any?>() }
        return Answer(res.statusCode(), map)
    }

    private fun mintGuestToken(): String {
        val res = send(
            config.rideUrl.trimEnd('/') + "/api/auth/guest",
            mapOf("device_id" to deviceId, "orgId" to org, "forceRemint" to false, "device_name" to "DriverApp-E2E", "device_model" to ""),
            emptyMap(),
        )
        return res.response["token"]?.toString()?.takeIf { it.isNotBlank() }
            ?: throw PickMeApiException(res.code, "guest token mint failed: ${res.message}")
    }

    private fun headers(ownerKey: String? = null) = buildMap {
        put("token-id", org)
        put("Authorization", "Bearer $token")
        if (ownerKey != null) put("x-pickme-key", ownerKey)
    }

    private fun api(path: String) = config.apiUrl.trimEnd('/') + "/rider/api/v3" + path
    private fun enc(s: String) = URLEncoder.encode(s, StandardCharsets.UTF_8)

    /** Creates a request for [riders] riders at the configured stop. Throws with the server's message when refused. */
    fun create(riders: Int = 1, note: String = "Driver app E2E"): CreatedPickMe {
        val res = send(
            api("/pick-me-request/"),
            mapOf(
                "route_id" to config.routeId, "stop_id" to config.stopId, "requested_capacity" to riders,
                "rider_name" to riderName, "country_code" to config.riderCountryCode, "rider_phone" to config.riderPhone, "note" to note,
            ),
            headers(),
        )
        val uid = res.response["uid"]?.toString()
        if (res.code != 200 || uid.isNullOrBlank()) throw PickMeApiException(res.code, res.message.ifBlank { "create failed" })
        return CreatedPickMe(uid, res.response["owner_key"]?.toString()).also { created += it }
    }

    /** Reads a request back, by the creating session first and then by the owner key. */
    fun read(request: CreatedPickMe): PickMeRequestState {
        var res = send(api("/pick-me-request/" + enc(request.uid)), null, headers())
        if (res.code != 200 && request.ownerKey != null) res = send(api("/pick-me-request/" + enc(request.uid)), null, headers(request.ownerKey))
        return PickMeRequestState(res.code, res.response["status"]?.toString(), res.response["pickup_state"]?.toString(), res.message)
    }

    /** Waits until the request reads back with [status] (and [pickupState], if given); returns the last state read. */
    fun waitForStatus(request: CreatedPickMe, status: String, pickupState: String? = null, timeout: Duration = Duration.ofSeconds(30)): PickMeRequestState {
        val end = System.nanoTime() + timeout.toNanos()
        var state = read(request)
        while ((state.status != status || (pickupState != null && state.pickupState != pickupState)) && System.nanoTime() < end) {
            Thread.sleep(1000)
            state = read(request)
        }
        return state
    }

    fun cancel(request: CreatedPickMe, reason: String = "Automation cleanup"): PickMeRequestState {
        val path = api("/pick-me-request/" + enc(request.uid) + "/cancel")
        val own = send(path, mapOf("reason" to reason), headers())
        if (own.code != 200 && request.ownerKey != null) send(path, mapOf("reason" to reason), headers(request.ownerKey))
        return read(request)
    }

    /** Cancels every request this client created that is still open; returns the uids still open afterwards. */
    fun cancelEverythingCreated(): List<String> {
        val leftOpen = mutableListOf<String>()
        for (request in created) {
            val before = runCatching { read(request) }.getOrNull()
            if (before?.closed == true) continue
            val after = runCatching { cancel(request) }.getOrNull()
            if (after?.closed != true) leftOpen += "${request.uid} (${after?.status ?: after?.message ?: "unreadable"})"
        }
        created.clear()
        return leftOpen
    }
}
