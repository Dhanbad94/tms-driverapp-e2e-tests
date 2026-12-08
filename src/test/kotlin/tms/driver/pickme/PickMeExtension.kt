package tms.driver.pickme

import org.junit.jupiter.api.extension.AfterEachCallback
import org.junit.jupiter.api.extension.ExtensionContext
import org.junit.jupiter.api.extension.ParameterContext
import org.junit.jupiter.api.extension.ParameterResolver
import org.slf4j.LoggerFactory
import tms.driver.backend.PickMeConfig
import tms.driver.backend.PickMeRiderClient
import tms.driver.core.config.EnvConfig

/**
 * Gives a test a [PickMeRiderClient] (a fresh guest rider with a unique name) and, after the test, cancels every Pick Me
 * request it created. A request left open fails the test, so leaks show up instead of piling up on the shared route
 * (an open request also blocks the next one from the same phone: "An active Pick Me request already exists for this
 * phone number").
 */
class PickMeExtension : ParameterResolver, AfterEachCallback {
    private val log = LoggerFactory.getLogger(PickMeExtension::class.java)
    private val namespace = ExtensionContext.Namespace.create(PickMeExtension::class.java)

    override fun supportsParameter(p: ParameterContext, e: ExtensionContext) =
        p.parameter.type in listOf(PickMeRiderClient::class.java, PickMeConfig::class.java, SecondPickMeRider::class.java)

    override fun resolveParameter(p: ParameterContext, e: ExtensionContext): Any {
        val config = config()
        val store = e.getStore(namespace)
        return when (p.parameter.type) {
            PickMeConfig::class.java -> config
            SecondPickMeRider::class.java -> store.getOrComputeIfAbsent(
                "second", { SecondPickMeRider(PickMeRiderClient(config.copy(riderPhone = SECOND_RIDER_PHONE))) }, SecondPickMeRider::class.java,
            )
            else -> store.getOrComputeIfAbsent("rider", { PickMeRiderClient(config) }, PickMeRiderClient::class.java)
        }
    }

    override fun afterEach(context: ExtensionContext) {
        val store = context.getStore(namespace)
        val riders = listOfNotNull(
            store.remove("rider", PickMeRiderClient::class.java),
            store.remove("second", SecondPickMeRider::class.java)?.client,
        )
        val leftOpen = riders.flatMap { it.cancelEverythingCreated() }
        if (leftOpen.isNotEmpty()) {
            log.error("Pick Me requests left open after cleanup: {}", leftOpen)
            throw AssertionError("Pick Me requests left open after cleanup: $leftOpen")
        }
    }

    companion object {
        /** The team's second test rider number (+91), allowed alongside the default one. */
        const val SECOND_RIDER_PHONE = "9205313831"

        fun config(): PickMeConfig = PickMeConfig.fromEnvironment(EnvConfig.resolveEnvName())
            ?: throw org.opentest4j.TestAbortedException(
                "No Pick Me route for '${EnvConfig.resolveEnvName()}': set TMS_PICKME_RIDE_URL, _API_URL, _ORG, _ROUTE_ID, _ROUTE_NAME, _STOP_ID, _STOP_NAME",
            )
    }
}

/**
 * A second guest rider on another phone (+91 [PickMeExtension.SECOND_RIDER_PHONE]): one phone can hold only one open
 * request, so tests with two riders at once use this one as well. Cleaned up like the first.
 */
class SecondPickMeRider(val client: PickMeRiderClient)
