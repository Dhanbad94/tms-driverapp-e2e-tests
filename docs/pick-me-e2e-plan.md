# Driver app E2E plan: Fixed Route and Pick Me (v2.0.7)

Status: **plan only, updated 2026-12-08.** PM-DRV-001 to 007 (Pick Me on Home) are done and pass on staging
(`src/test/kotlin/tms/driver/pickme/`). Everything else below is proposed. The ASAP suite is on hold and not part of this plan.

Sources, all read-only:
- **Android source**, GitLab `tms-trackmyshuttle/tms-android`, branch **`feature/pick_me_functionality`** (v2.0.7,
  versionCode 135, 18 commits by harleen.kaur on top of `master`, newest 2026-12-08). `master` is v2.0.8 and has no Pick Me.
  The tested build `TMS_Driver_Stag_04_12_26.apk` matches the branch as of about 2026-12-04 (commit `dfe607a3`); the
  2026-12-08 commit (`15246116`) is not in it yet.
- **The v2.0.7 APK** and live UI dumps on staging (2026-12-07).
- **Backend** `tms-driver` (`controllers/driver/fixroute_action.js`, `global/fr_pickme.js`, `global/pickme_expire.js`,
  `controllers/driver/pickme_operator.js`).
- **Earlier plans** `~/tms-android-master/automation-planning/` (October; sections 11-13 cover the old FR screens) and the
  Figma "Driver App (FR) 1.5" With Route Schedule designs.

Statements that only the live app can settle are marked **CONFIRM**. File names below are under
`app/src/main/java/com/trackmyshuttle/driver/` on the branch.

## 1. What the read settled

| Topic | Finding (source) | Consequence for the tests |
|---|---|---|
| FR Home | Compose: `compose/screens/fixedRoute/homeScreen/FRHomeScreen.kt`, `PickupRequestsSheet.kt`, `PickMeCancellationSheet.kt` (the reason sheet), `TripStartsInChip.kt`, start-trip popups, `TripListScreen`. The XML home survives as `FRHomeFragmentOld` (fallback). | The October FR-001 to FR-003 ids no longer apply to Home. Locate by text (done in `screens/pickme/`). |
| Test tags | No `testTag` anywhere in the branch. | Text locators plus XPath 1. Ask for `testTagsAsResourceId` and tags on the Pick Me controls (decision 4). |
| ASSIGN TO SELF vs ACCEPT | The sheet shows ASSIGN TO SELF or ACCEPT from the server's `assign_to_self` flag (`PickupRequestsUiState.kt`). The in-trip stop list (`RouteStopListScreen.kt`) has its own ACCEPT on rider chips. | During a trip, expect ACCEPT when the server says so; check the flag with the driver API. |
| Reject | The reason sheet calls `pick-me-action` directly, with a spinner and retry (commit `7c41ab6a`); there is no confirmation step in the code. | The missing "Reject Request?" popup is a design gap, not a bug in the build. The roadmap card should say so. |
| Move to queue | Hidden once the trip has started (commit `4c32f67a`). | Test it on Home only; in a trip assert it is absent. |
| Add Stop | The ADD STOP button in the stop list is commented out (`RouteStopListScreen.kt:439`, commit `815bbb41` "hide Add Stop UI"). The `add-stop` API exists. | Not testable in the UI; out of scope until it comes back. |
| Arrival | "Confirm Arrival" opens the Pick Me Arrived screen for on-demand stops, ridership for others. The button and "Current Stop" / "Arrived" show when the upcoming stop's ETA is under 60 s; the ETA comes only from the `driver_board` socket. Auto-arrival takes the same path and opens each stop once. `run-stop-progress` is no longer called. | Drive the emulator to the stop with `adb emu geo fix` so the server's ETA drops under a minute, then tap Confirm Arrival. **CONFIRM** that the board ETA follows the emulator's GPS. |
| Pick Me Arrived | `OnDemandStopArrivalScreen.kt`: per rider PICKED UP (sent as 1) or NO SHOW / "No Pickup" (sent as 0); data from `pickup-stop-details`; bottom bar BACK / GO TO NEXT STOP; BACK and system back ask to confirm and drop the marks. | Server check through `pickup-status` / the rider read: `picked_up` / `no_show`. |
| Rider cancels | A cancelled pick-me event reloads the open sheet silently (debounced 300 ms); a reason sheet for a removed request closes itself. | PM-B10 checks the row disappears, nothing more. |
| Start-trip popups | "Take over this trip?" (another driver's trip) and "Start a separate trip now?" (my or an unassigned trip before its buffer opens), with a conflict line when it would make my next trip late. Confirm starts the trip: take over sends the trip's `trip_id`, a separate trip sends 0 (commit `5ff14376`). Trip duration for the conflict maths is a **45 min placeholder**. | PM-D03 to D06 are testable; expected times use 45 min. |
| Delayed chip | `TripStartsInChip`: blue "Starts in", grey for later trips, "STARTS NOW", then red "TRIP DELAYED BY X MIN" for a scheduled trip past its start. Only the earliest upcoming trip can be started; a late trip can be started until `buffer_time_unix`. | The delayed tag belongs to scheduled trips, not to accepted Pick Me requests (the Figma "delayed by" on accepted requests is not built). |
| End Trip | Non-2xx answers show the server's `message` (commit `d928ddf7`). Backend: End Trip is refused while an accepted Pick Me rider is unmarked; that rider also keeps the driver off other routes; the operator can mark pickup / no-show. | PM-B07 asserts the server's message; teardown must mark riders before ending. |
| Next build (2026-12-08 commit) | Trip ends by itself at the origin when ridership is off; with ridership on the origin CTA reads COMPLETE TRIP (saves counts, then End Trip, retry on failure); new "Trip completed. Great Job!" popup with an 8 s countdown and "Back To Home". | Add PM-A07 / A08 once a build with this commit is shared. |
| Expiry | Pending requests expire when no trip is left, the service day ends, or the maximum wait passes; an accepted request on a run never expires. Route 2499 answered `availability: any` on 2026-12-07. | Requests can be created at any time of day for now. |

## 2. Already automated

| ID | Scenario | Result |
|---|---|---|
| PM-DRV-001 | New request: banner, "New On-Demand Request" box, review sheet (stop, rider, phone, Call Now, REJECT, ASSIGN TO SELF) | Pass |
| PM-DRV-002 | REJECT lists four reasons; "Shuttle is Full" rejects; box clears | Pass |
| PM-DRV-003 | Reject with "Other" and typed reason | Pass |
| PM-DRV-004 | ASSIGN TO SELF then CANCEL: sheet closes, still pending | Pass |
| PM-DRV-005 | ASSIGN TO SELF + CONFIRM: accepted / waiting; card says Accepted | Pass |
| PM-DRV-006 | Move Request to Queue: toast, pending again, row offers ASSIGN TO SELF | Pass |
| PM-DRV-007 | Rider cancels: request leaves Home | Pass |

### Phase 1 (in progress, 2026-12-08)

`PickMeTripStartTest` (PM-A01, A03, A04, A05), `PickMeTripExtension` (trip teardown before and after each test),
`backend/PickMeDriverApi.kt` (driver API client) and `screens/pickme/PickMeTripScreens.kt` (start-trip popups, no-shuttle
and Confirm Shuttle dialogs, Fixed Route trip screen, COMPLETE TRIP confirmation).

The UI path was walked on staging with driver 3656 (`ExplorePickMeTripTest`): START TRIP 19 min before the 10:00 PM trip
showed "Start a separate trip now?" with a conflict (START ANYWAY / WAIT UNTIL 10:00 PM); with no shuttle, "Please pick
shuttle to start trip." then Select Shuttle, whose START TRIP starts the trip directly; with a shuttle, "Confirm Shuttle /
You are in <shuttle>."; the trip screen shows COMPLETE TRIP, which asks "Are you sure want to complete trip on <route>."
and returns to Home. Dialog buttons are `btn_positive_vert`. The Select Shuttle rows show tracker state and route, not a
driver. All three AUTOFR shuttles read RUNNING, so "free" is taken from `shuttle-list` `assigned`.

All four pass on staging (2026-12-08, with the 7 PM-DRV tests: 11 / 11), leaving no trip and no shuttle held. The gateway
credential is the app's staging `STAG_AUTH_ID` / `STAG_AUTH_PASSWORD` (tms-android `environment.properties`), passed as
`TMS_PICKME_DRIVER_GATEWAY_USER` / `_PASS`. Found while running them: `trip-details` keeps the last `route_id` after a trip
ends and `end-trip` answers 200 with no trip, so "trip running" comes from `dashboard` `trip_start` / `route_id`; and only one
route card is open at a time, so START TRIP is matched to the route's own card.


### Phase 2 (in progress, 2026-12-08)

`PickMeInTripTest` (PM-B01 to B08), `flows/pickme/RouteWalker.kt` (moves the emulator stop to stop with `adb emu geo fix`;
stops and coordinates from `new-route-details`), `screens/pickme/PickMeInTripScreens.kt` (stop list with the pending box,
ACCEPT and rider chips; Pick Me Arrived; "Go back?").

Read from the installed build (4 Dec, commit `dfe607a3`), which differs from the plan's wording:
- In a trip, ACCEPT in the stop's "1 On-Demand Request" box opens the same review sheet, which still offers REJECT /
  ASSIGN TO SELF then CONFIRM; no ACCEPT label in the sheet (also on the newest branch). Move Request to Queue is hidden.
- With ridership off (AUTOFR), the list tab has no arrival button; the MAP VIEW upcoming-stop card offers "I've Arrived"
  / "Confirm Arrival" for an on-demand stop. The upcoming stop comes from the server's driver board (GPS).
- Pick Me Arrived: PICK-UPS / NO SHOW / PICKED UP; BACK / GO TO NEXT STOP (on once every rider is marked).
- Route 2499's stops are in Noida (origin "Automated FR Org" 28.6021, 77.3472; on-demand "Sector 57/58 Chowk" is the
  third stop), not Gurugram.

Not run yet: the rider API refuses requests after the route's last trip of the day ("No more trips on this route today";
last trip 10:00 PM IST, first 06:00 AM IST). Starting a trip at the origin worked and showed the origin as "Arrived".


### Phase 3 (in progress, 2026-12-08)

- `PickMeInTripMoreTest`: PM-B09 (reject in a trip), B10 (rider cancels an accepted request), B12 (banner and VIEW on the
  trip screen), and corner cases PM-F20 to F26.
- `PickMeAcceptedFromHomeTest`: PM-C01 (accepted on Home, then started), C02 (driver 3657 accepts by API; runs only with
  `TMS_PICKME_ALLOW_DRIVER2=yes`, decision 3), F30.
- `PickMeHomeCornerTest`: corner cases PM-F01 to F11.
- `SecondPickMeRider` (second phone +91 9205313831) for two riders at once; `PickMeTestSupport` shares the trip steps.
- PM-E (passenger counts) is **blocked**: ridership is off for AUTOFR (`dashboard` `ridership_count: false`), so the
  ridership screen never opens. It needs ridership switched on for AUTOFR or another org (decision 6).

Not run yet, for the same reason as phase 2 (no requests after the route's last trip of the day).

### Phase 4 (in progress, 2026-12-08)

- `PickMeScheduleTest`: PM-D01 to D06 on **route 2499's live schedule** (never edited). Before the app logs in, each test
  reads `route-list` `next_trip` and `route-trips/2499` and works out what the app should show. The rules for that live in
  `ScheduleText` (`backend/PickMeSchedule.kt`), mirrored from TripStartsInChip, formatEta, StartTripPopup and
  AppMapper.canStartAt in the 4 Dec build. The test then checks the screen against them.
- `ScheduleTextTest` (tag `config`, no device) pins those rules. Two buffer times are kept apart:
  - the buffer opens at start − `buffer_min`, which decides whether there is a popup;
  - a late trip can be started until the server's `buffer_until_unix`.
- When the time of a run doesn't give a test its case, that test is skipped and says why:
  - D03 needs the next own or unassigned trip more than 45 min away;
  - D04 needs it 15 to 45 min away (the conflict window, with the 45 min placeholder duration);
  - D06 needs another driver's trip next.
- D06 checks the take-over popup, then presses CANCEL. It takes the trip over only with `TMS_PICKME_ALLOW_TAKEOVER=yes`,
  because a take-over notifies the other driver and the operator.
- Page objects:
  - `PickMeTripListScreen`;
  - Home `chipText`, `viewAllTripsText` and `openTripList`;
  - `StartTripPopup` detail readers: scheduled time, UNCHANGED, the "Ends about" / "Conflict:" line, and "… will be notified."
- Framework 5 (a client for temporary schedules on route 2500) is still **blocked on decision 1** (operator credentials).
  Until then, D03–D06 run only when 2499's schedule happens to fit.

Not run on a device yet.

## 3. Scenarios to automate

Types: P positive, N negative, C boundary. Pri: P0 must have, P1 should, P2 nice, P3 later.

### PM-A: shuttle and trip start on FR (prerequisite for everything in a trip)

| ID | Type | Scenario | Expected | Pri |
|---|---|---|---|---|
| PM-A01 | P | Select Shuttle from Home lists the org's shuttles; choosing one shows it on Home | `shuttle-list`, `pick-shuttle`; Home row shows the shuttle | P0 |
| PM-A02 | P | Shuttle Info dialog | Shuttle, Shuttle Vin; closes | P2 |
| PM-A03 | N | START TRIP with no shuttle opens the shuttle step | No trip starts | P1 |
| PM-A04 | P | START TRIP inside the trip's buffer starts the scheduled trip | Trip view; `new-start-trip` with the trip's id; server run started (`trip-details`) | P0 |
| PM-A05 | P | End Trip with no Pick Me rider returns to Home | `end-trip` ok; Home shows the next trip | P0 |
| PM-A06 | P | Route with no schedule today (compact card) can be started | Separate trip | P2 |
| PM-A07 | P | *Next build:* Complete Trip at the origin with ridership on | Counts saved, trip ends, "Trip completed. Great Job!" popup, Back To Home | P1 |
| PM-A08 | P | *Next build:* with ridership off the trip ends by itself at the origin | Popup once per trip | P2 |

### PM-B: Pick Me during a trip (the core of the feature)

| ID | Type | Scenario | Expected | Pri |
|---|---|---|---|---|
| PM-B01 | P | A request on the route of the running trip: the sheet row shows ACCEPT when the server sends `assign_to_self: false` | ACCEPT / REJECT; no Move to Queue | P0 |
| PM-B02 | P | ACCEPT puts the rider on the On-Demand stop in the trip's stop list | Stop listed with the accepted rider chip; server accepted | P0 |
| PM-B03 | P | Reaching the On-Demand stop: "Current Stop" / "Confirm Arrival", which opens Pick Me Arrived | Rider rows with PICKED UP / NO SHOW; BACK / GO TO NEXT STOP | P0 |
| PM-B04 | P | PICKED UP, then GO TO NEXT STOP | Rider reads `picked_up`; trip continues | P0 |
| PM-B05 | P | NO SHOW | Rider reads `no_show` | P0 |
| PM-B06 | N | BACK on Pick Me Arrived asks to confirm and drops the marks | Rider still unmarked | P1 |
| PM-B07 | N | End Trip while an accepted rider is unmarked | Server message shown; trip stays open | P0 |
| PM-B08 | P | End Trip after marking | Ends; request closed | P0 |
| PM-B09 | P | Reject during a trip (DONE, same reasons) | Rejected | P1 |
| PM-B10 | P | Rider cancels an accepted request during the trip | The row leaves the open sheet and the stop list | P1 |
| PM-B11 | C | Two riders at one stop; two stops; two routes | Grouping by stop, rider chips, separate boxes per route | P2 |
| PM-B12 | P | Pick Me banner on the trip screens, VIEW opens the sheet | Banner names route and stop | P2 |

### PM-C: accepted from Home, then started

| ID | Type | Scenario | Expected | Pri |
|---|---|---|---|---|
| PM-C01 | P | Accept on Home, then START TRIP | The trip includes the On-Demand stop with the rider | P1 |
| PM-C02 | P | Second driver (3657, by API) accepts a request | It leaves driver 3656's Home | P1 |

### PM-D: schedule features (need trips at known times)

| ID | Type | Scenario | Expected | Pri |
|---|---|---|---|---|
| PM-D01 | P | VIEW ALL n TRIPS opens "Today, <date>"; "No Trips for the day" when empty | Trips match the schedule; only the earliest upcoming one can start | P1 |
| PM-D02 | P | Chips: "Starts in …", "STARTS NOW", "TRIP DELAYED BY …" | Text per time to start | P2 |
| PM-D03 | P | START TRIP before the buffer: "Start a separate trip now?" with "Ends about …" | Starts a trip with `trip_id` 0; scheduled trip Unchanged | P1 |
| PM-D04 | C | Separate trip that would overlap: "Conflict: …", Start anyway | Same, with the conflict line (45 min placeholder) | P2 |
| PM-D05 | P | "Wait until <time>" closes the popup without starting | No trip | P2 |
| PM-D06 | P | Another driver's trip: "Take over this trip?", "<driver> and your operator will be notified." | Take over and start sends that trip's id; trip reassigned to 3656 | P1 |

Route 2499's schedule is never edited; temporary schedules go on **route 2500 only**, through the operator API (decision 1).

### PM-E: passenger count on FR stops

Re-run the October PX-001 to PX-017 against the v2.0.7 ridership screen, plus the new limits "Maximum onboard limit reached.",
"Total passenger count cannot exceed %d." and "Max %d riders per drop-off." (`passengerPickDrop/RidershipCountUtils`).
Keep only what a dump confirms. P1 as a group.

### PM-F: corner cases (positive, negative, edge)

Type: P positive, N negative, C edge. Status: **auto** = test written (class in brackets), **blocked** = needs a decision or a
build, **manual** = not automatable on the emulator. Rules are from the 4 Dec build's source unless marked "server".

**Home: reason sheet and request lifecycle** (`PickMeHomeCornerTest`)

| ID | Type | Scenario | Expected | Status |
|---|---|---|---|---|
| PM-F01 | N | REJECT, no reason chosen | DONE off; on once a reason is picked; request still pending | auto |
| PM-F02 | N | "Other" with empty / spaces-only text | DONE off (text is trimmed); on with real text | auto |
| PM-F03 | N | Rider cancels while the reason sheet is open | Sheet closes by itself; request cancelled, not rejected | auto |
| PM-F04 | N | Rider cancels while the review sheet is open | Row leaves the sheet; box leaves Home | auto |
| PM-F05 | C | Two riders at one stop (second phone +91 9205313831) | "2 New On-Demand Requests"; one stop header, both riders | auto |
| PM-F06 | C | Two requests, one accepted | "1 New Request" • "1 Accepted"; the other still pending | auto |
| PM-F07 | C | Party of three | Sheet shows 3; age "just now" / "Request n min ago" | auto |
| PM-F08 | P | Banner closed, then a new request | Banner comes back | auto |
| PM-F09 | C | App restarted with a pending request | Box reloaded from the server | auto |
| PM-F10 | N | Reject while offline | Sheet stays open (retry); request pending; back online DONE rejects | auto |
| PM-F11 | N | Review sheet closed with no action | Request stays pending | auto |
| PM-F12 | N | Double tap DONE | One action sent (the VM ignores taps while sending) | manual (timing) |
| PM-F13 | C | Request expires on Home (max wait / end of service day) | Box leaves Home | blocked: max wait unknown (server) |
| PM-F14 | N | Rider asks again from the same phone while one is open | Refused by the server ("An active Pick Me request already exists…"); nothing new for the driver | covered by the rider suite |
| PM-F15 | N | Request after the route's last trip | Refused ("No more trips on this route today", server); no banner | observed 2026-12-08; tests skip then |

**During a trip** (`PickMeInTripMoreTest`, `PickMeInTripTest`)

| ID | Type | Scenario | Expected | Status |
|---|---|---|---|---|
| PM-F20 | N | Rider cancels a pending request during the trip | Pending box and chip leave the stop | auto |
| PM-F21 | P | Pick Me Arrived: BACK, then STAY ON PAGE | Mark kept; GO TO NEXT STOP sends it | auto |
| PM-F22 | C | PICKED UP changed to NO SHOW before leaving | Radio: one mark per rider; server gets no_show | auto |
| PM-F23 | C | Two riders at the stop, one marked | GO TO NEXT STOP off until both marked; each rider's own state | auto |
| PM-F24 | N | System back on Pick Me Arrived | "Go back?"; GO BACK drops the marks | auto |
| PM-F25 | N | GO TO NEXT STOP with nobody marked | Off; nothing sent | auto |
| PM-F26 | C | Party of three during the trip | Sheet shows 3; picked_up | auto |
| PM-F27 | N | pickup-status refused (400) | Error text above the bottom bar; marks kept | manual (needs a server fault) |
| PM-F28 | C | App restarted mid-trip with an accepted rider | Trip screen restored with the rider on the stop | to add (phase 5) |
| PM-F29 | C | Request on another route during the trip | No banner on the trip screen (own route only) | blocked: needs Pick Me on a second route (decision 1) |
| PM-F31 | C | Auto-arrival at the on-demand stop (ETA < 60 s) | Pick Me Arrived opens once, not again on refresh | blocked: 8 Dec build |
| PM-F32 | C | Ridership on: COMPLETE TRIP at the origin | Counts saved, trip ends, "Trip completed" popup | blocked: 8 Dec build + ridership on |

**Accepted before the trip** (`PickMeAcceptedFromHomeTest`)

| ID | Type | Scenario | Expected | Status |
|---|---|---|---|---|
| PM-F30 | N | Rider accepted on route 2499, trip started on another route (2500) | No trip runs on 2500 (server: an accepted rider keeps the driver on its route) | auto; expectation to confirm on first run |

### Out of scope or manual

ADD STOP (hidden in the code), RFID reader (hardware), Call Now (opens the dialler), push notification type 3 (needs FCM to the
emulator), production, the reserved driver 9205313838, and anything that edits route 2499's schedule.

## 4. Test data

| Item | Value | Notes |
|---|---|---|
| Org | AUTOFR "Automated FR Org" | |
| Route with schedule | 2499 "E Block Sector 55 Market", stops incl. 18606 (regular), 18607 and 18610 (On-Demand) | Two trips seen on 2026-12-07; schedule never edited |
| Route for temporary schedules | 2500 (code Eh3P1Q) | The only route that may get test schedules |
| Drivers | 3656 (9205313836) in the app; 3657 (9205313837) by API only | Shared with other suites; a login ends that driver's open trip |
| Rider phone | +91 8676913831 | One open request per phone at a time |
| Shuttles | From `shuttle-list` for AUTOFR | Decision 2 |

## 5. Framework work

1. **Pick Me driver API client (Kotlin)**, modelled on `utils/api/pick-me-driver-client.ts` in the rider repo: login,
   `trip-details`, `pick-me-list`, `pickup-status`, `end-trip`, release shuttle. Server assertions and teardown, used **after**
   the app session ends (an API login signs the app out).
2. **Trip teardown extension**: after a test that started a trip, mark open riders (driver API, or the operator's pickup /
   no-show if refused), end the trip, release the shuttle, cancel requests; fail loudly if anything stays open.
3. **Route walker**: stop coordinates of route 2499 and an `adb emu geo fix` helper that moves the emulator from stop to stop.
4. **Page objects**: trip view (list / map tabs, End Trip), Compose stop list, Pick Me Arrived, ridership count, shuttle step and
   Shuttle Info, trip list, start-trip popups.
5. **Operator client for schedules** (PM-D only): create and delete a temporary schedule on route 2500.

## 6. Order and size

| Phase | Scenarios | Depends on | Size |
|---|---|---|---|
| 1 | PM-A01, A03, A04, A05 + framework 1, 2, 4 | decision 2 | 2-3 days |
| 2 | PM-B01 to B08 + framework 3 | phase 1 | 3-4 days |
| 3 | PM-B09, B10, B12, PM-C01, C02, PM-E | phase 2; decision 3 | 2-3 days |
| 4 | PM-D01 to D06 + framework 5 | decision 1 | 3 days |
| 5 | PM-A02, A06, A07, A08, PM-B11, PM-D02, D04, D05 | a build with the 2026-12-08 commit for A07 / A08 | 2 days |

Each phase runs through `pickMeTest` and the Tue/Thu schedule.

## 7. Decisions needed

1. **Schedules on route 2500.** May the tests create and delete temporary schedules there through the operator API, and with
   which operator credentials? Without this, PM-D uses whatever trips route 2499 has at run time.
2. **Shuttle.** Which AUTOFR shuttle may the tests hold during a trip?
3. **Second driver.** May the tests log driver 3657 in by API for PM-C02? (Its passcode is in the rider repo's `.env`.)
4. **Test tags.** Ask Harleen to add Compose test tags (`testTagsAsResourceId`) to the Pick Me screens?
5. **Builds.** Ask for a new staging build from `feature/pick_me_functionality` after each merge, so the tests follow the branch.
6. **Ridership.** May ridership be switched on for AUTOFR (or another org be used) so PM-E and PM-F32 can run?
