# Running the suite on production (TEST organisation only)

Status: PLAN + guards in place. Nothing has been run against production yet.

## Scope
Production has the same test organisation and QA driver account as staging. It is a testing org, not a customer org.
The whole suite is in scope, with the extra safety checks below.

## How production is allowed (explicit opt-in)
| Guard | Default | Opt-in for the production TEST org |
|---|---|---|
| `EnvConfig` flavor `production` | refused | `TMS_ALLOW_PRODUCTION=yes` + `-Penv=production` |
| Driver/Rider API host check | staging/dev/local only | also needs `TMS_PROD_API_HOSTS=<exact host>[,<host>]` |
| Pre-production (own database) | refused | same opt-in, `-Penv=pre_production`, host `driverapi-preprod.trackmyshuttle.com` |

## What is needed from the owner (not in the repo, same way as the staging secrets)
1. Release APK (`com.trackmyshuttle.driver`) -> `TMS_APK_PATH`.
2. Prod QA driver phone/passcode, Driver 2, rider phone, dispatcher or API gateway values -> a separate `~/.tms-qa-prod.env`.
3. Prod API host(s) -> `TMS_PROD_API_HOSTS`.
4. Confirmation of the test org's service area. The tests set the emulator to downtown Chicago; prod's region may differ.
5. Whether the prod test org may be changed by the tests (passcode change, profile edits, rides created and cancelled).

## Run order
1. Config + no-device tests (no staging/prod contact).
2. Prod smoke (84 tests), one run at a time (same lock as staging; prod QA driver is also a single account).
3. Prod regression (full), then Slack report.
4. Only after a clean smoke: nightly or manual CI job, approval-gated, never on every push.

## Known differences to check on the first prod run
- Release build may hide debug-only UI and use different timeouts.
- Real maps, push and GPS services (not the staging stubs): location and map tests may need tolerance changes.
- Production data in the test org (existing rides, shuttles) may differ from staging; fixtures clear active rides at start.
