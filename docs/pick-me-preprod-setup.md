# Pick Me on Pre-production: what the GitHub environment `pre_production` needs

Same data as staging (org, route, on-demand stop, two QA drivers, two free shuttles, two rider phones), created on the
pre-production server. Test organisation only. Never put values in the repo or in logs: set them in
Settings > Environments > pre_production (or `gh secret set NAME --env pre_production`, `gh variable set NAME --env pre_production`).

## Secrets
| Name | What |
|---|---|
| TMS_PICKME_DRIVER_PHONE / TMS_PICKME_DRIVER_PASSCODE | Pick Me driver 1 (the app login) |
| TMS_PICKME_DRIVER2_PHONE / TMS_PICKME_DRIVER2_PASSCODE | Pick Me driver 2 (API cleanups only, never on the device) |
| TMS_PICKME_DRIVER_GATEWAY_USER / TMS_PICKME_DRIVER_GATEWAY_PASS | Driver API gateway (Basic auth) |
| TMS_PICKME_APK_URL (or TMS_APK_URL) | Pre-production APK download |
| TMS_APK_AUTH_HEADER | If the APK link needs it |
| TMS_PROD_API_HOSTS | Exact hosts allowed, comma separated: driver API, rider API, rider web |

## Variables
| Name | Staging value to copy |
|---|---|
| TMS_ALLOW_PRODUCTION | `yes` (the opt-in for a test org on pre-production) |
| TMS_PICKME_DRIVER_API_URL | the pre-production driver API base (.../driver/api/v1) |
| TMS_PICKME_RIDE_URL / TMS_PICKME_API_URL | pre-production rider web and rider API |
| TMS_PICKME_ORG | org code (staging: AUTOFR) |
| TMS_PICKME_ROUTE_ID / _ROUTE_NAME | 2499 / E Block Sector 55 Market (use the pre-production ids) |
| TMS_PICKME_STOP_ID / _STOP_NAME | 18607 / Sector 57/58 Chowk (use the pre-production id) |
| TMS_PICKME_RIDER_ISD / _RIDER_PHONE | +91 / the rider phone |
| TMS_PICKME_SHUTTLE_EXCLUDE | shuttles kept for manual testing |
| TMS_PICKME_ALLOW_DRIVER2 | as on staging |

Run: Actions > "Driver App - Pick Me (Pre-production)" > Run workflow. The ridership setting of the org is changed by hand.
