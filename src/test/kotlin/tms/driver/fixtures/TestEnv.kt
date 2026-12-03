package tms.driver.fixtures

import tms.driver.core.config.EnvConfig

/** Names of test data that differ between servers. Staging names are the default. */
object TestEnv {
    val preProduction: Boolean = EnvConfig.resolveEnvName() == "pre_production"

    /** A stop away from the terminal doors, used as the second destination. Pre-prod has no "Mannheim Rd". */
    val MIDDLE_STOP: String = if (preProduction) "Chicago 1" else "Mannheim Rd"
    /** What a driver types to find [MIDDLE_STOP]. */
    val MIDDLE_STOP_SEARCH: String = if (preProduction) "Chicago 1" else "Mannheim"
    /** Another stop distinct from the doors. Pre-prod has no "Terminal 3 10000". */
    val FAR_STOP: String = if (preProduction) "Chicago 2" else "Terminal 3 10000"
    val ORGANISATION: String = if (preProduction) "Automated OD ASAP" else "Automated OD ASAP QA"
}
