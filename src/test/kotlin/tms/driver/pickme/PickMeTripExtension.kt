package tms.driver.pickme

import org.junit.jupiter.api.extension.AfterEachCallback
import org.junit.jupiter.api.extension.BeforeEachCallback
import org.junit.jupiter.api.extension.ExtensionContext
import org.junit.jupiter.api.extension.ParameterContext
import org.junit.jupiter.api.extension.ParameterResolver
import org.slf4j.LoggerFactory
import tms.driver.backend.PickMeDriverClient
import tms.driver.backend.PickMeDriverConfig
import tms.driver.core.config.EnvConfig

/**
 * Keeps the Pick Me driver's trip state clean around tests that start trips or pick shuttles:
 *
 *  - before the test (and before the app session starts, so list this extension before DriverExtension in @ExtendWith): logs the driver in
 *    through the driver API, ends any open trip and releases any held shuttle, so every test starts with no trip and no
 *    shuttle;
 *  - after the test (after the app session has ended): the same again. PickMeExtension is listed before this one, so riders cancel only
 *    after the trip has ended: the server refuses a rider's cancel while the trip is running.
 *
 * Logging the driver in through the API signs the app out, so a test must not call [PickMeDriverBackend.login] while it
 * still needs the app: do the server-side checks at the end of the test.
 *
 * Needs TMS_PICKME_DRIVER_GATEWAY_USER / _PASS (the driver API gateway) as well as the driver's phone and passcode; the
 * test is skipped without them, since a trip it starts could not be ended.
 */
class PickMeTripExtension : BeforeEachCallback, AfterEachCallback, ParameterResolver {
    private val log = LoggerFactory.getLogger(PickMeTripExtension::class.java)

    override fun beforeEach(context: ExtensionContext) {
        val backend = backend()
        reset(backend, "before")
    }

    override fun afterEach(context: ExtensionContext) {
        val config = PickMeDriverConfig.fromEnvironment(EnvConfig.resolveEnvName()) ?: return
        val backend = PickMeDriverBackend(config)
        runCatching { reset(backend, "after") }.onFailure { first ->
            // An accepted request that never went on a trip keeps the shuttle held until its rider cancels, which
            // PickMeExtension does after this callback. The store closes once every callback has run, so try again then.
            log.info("Pick Me trip reset (after) to be repeated once the riders have cancelled: {}", first.message)
            context.getStore(ExtensionContext.Namespace.create(PickMeTripExtension::class.java)).put(
                "release", ExtensionContext.Store.CloseableResource { reset(backend, "after riders") },
            )
        }
    }

    override fun supportsParameter(p: ParameterContext, e: ExtensionContext) = p.parameter.type == PickMeDriverBackend::class.java

    override fun resolveParameter(p: ParameterContext, e: ExtensionContext): Any = backend()

    private fun backend(): PickMeDriverBackend {
        val config = PickMeDriverConfig.fromEnvironment(EnvConfig.resolveEnvName())
            ?: throw org.opentest4j.TestAbortedException(
                "TMS_PICKME_DRIVER_GATEWAY_USER / _PASS (and the Pick Me driver's phone and passcode) are not set: " +
                    "a trip this test starts could not be ended, so it is skipped",
            )
        return PickMeDriverBackend(config)
    }

    private fun reset(backend: PickMeDriverBackend, phase: String) {
        val api = backend.login()
        val running = api.runningRouteId()
        if (running != 0L) {
            val ended = api.finishOpenTrip(running)
            log.info("Pick Me trip reset ({}): end-trip on route {} answered {} {}", phase, running, ended.code, ended.message)
        }
        api.releaseShuttle()
    }
}

/** Gives a test a fresh driver API login. Each call logs in again, which signs the app out: call it after the UI part. */
class PickMeDriverBackend(private val config: PickMeDriverConfig) {
    fun login(): PickMeDriverClient = PickMeDriverClient.login(config)
}
