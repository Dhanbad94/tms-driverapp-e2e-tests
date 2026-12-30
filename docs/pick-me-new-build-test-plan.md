# Driver app 16 Dec staging build: changes and test plan

Written 16 Dec 2026. Static analysis only: nothing was installed or run.

| | APK | SHA-256 (start) |
|---|---|---|
| Old (tested 14-15 Dec) | `apps/driver-staging-v2.0.8.apk` | `a3cd3cfd` |
| New | `apps/driver-staging-v2.0.8-16dec.apk` | `88138c3c` |

Both say v2.0.8 (139), so the version cannot tell them apart. Check the APK path or hash before a run.

**Method:** compared resources, XML, manifest (aapt2) and code (dexdump). **V** = seen in the binaries. **I** = inferred. The source on hand (newest 8 Dec) is older than the new build. V means the code is there, not that it works.

## 1. Changes

The builds differ meaningfully. Manifest, XML layouts and PNGs that existed before are unchanged apart from resource ids. 9 drawables, 4 strings and `eta_days` are new, a few strings are reworded, and the code changed almost entirely under Pick Me / Fixed Route.

### 1.1 Release notes checked against the APK

| # | Release note | Verdict | Evidence and limits |
|---|---|---|---|
| N1 | Popup + sound on operator Picked Up / No Show; stop list updates | V | New `PickupStatusDialog`, socket event `fr_pickup_status`, `applyPickupStatus`. Closes itself after **6 s** or by X. Only when the event's `driver_id` is this driver. Listeners only on route detail and Pick Me Arrived, **not Home or the ridership count screen** |
| N2 | Pickup sheet shows "Picked Up" / "No Show" instead of Move to Queue | V | `PickupStatusPill`, `PickMeRequest.pickup_status` |
| N3 | Sound when the operator assigns you a rider | V, partly | `isAssignedToMe` (action `assigned`, my driver id), called only on route detail and Pick Me Arrived. No such call for Home |
| N4 | Pick Me Arrived: banner + sheet; new riders appear, unsaved marks kept | V (banner, sheet, reload) / I (marks kept) | Fragment now hosts `PickupRequestSheets` and a banner; ViewModel has `refresh` |
| N5 | Pick Me Arrived: marked riders read-only, not sent again | V | `isLocked` blocks `markRider`; `sendPickupStatus` leaves locked riders out |
| F1 | Ridership off: Arrived opens by itself at on-demand stops with accepted riders | V | Old code skipped auto-arrival with ridership off; new code calls `checkIsArrived(true)`, limited to `hasAcceptedPickMe` (on-demand stop with an accepted rider). Matches bug 3 |
| F2 | Refused End Trip shows the server's message in a popup | V | Material dialog with OK. Not for codes 212, 220, 300, 401 (session handling) |
| F3 | Back on trip screen: reload without loader; failed reload stays | V | `silent` flag on `startTrip` |
| F4 | START TRIP disabled in trip list stays disabled on route detail | V | `canStartNextTrip` set by `TripListViewModel`, read by route detail |
| F5 | Home scrolls to top on pull-to-refresh and operator route update | V | `scrollToTopKey` |
| F6 | "2 hr 5 min" / "1 day 2 hr" | V | `eta_days`, `formatEta`; popups use "%2$s late/before", sheet uses "Requested %1$s ago" |
| F7 | Pickup sheet buttons clear of tablet taskbar | V (code) | Adds tappable-element bottom inset |

### 1.2 Per screen, including what the notes leave out

| Screen | Change |
|---|---|
| Route detail / trip | N1, N3, F2, F3, F4; on-demand arrival now also requires the stop to be on-demand (V) |
| Pick Me Arrived | N1, N3, N4, N5, F1 |
| Pickup sheet | N2, F6, F7; "Request n min ago" is now "Requested n min ago" (V) |
| Home | F5 |
| Reject / queue sheet | Toast "Request Moved Successfully." is now "Request moved to queue successfully." (V, not in notes) |
| Start-trip popups, chips, trip list | F6; layout code touched (V) |
| **All redesigned (Compose) screens on tablets** | At width >= 600 dp the UI density is scaled **1.25x** (V, not in notes) |
| Ridership count screens, Trip completed, trip list, help, video | Composables rebuilt around shared size constants (`AppSize`) (V); visual-only is I |
| Login, OTP, passcode, on-demand (ASAP) Home and requests, profile, side menu | No meaningful change found (V) |

### 1.3 Earlier bugs

| Bug | Matching fix? |
|---|---|
| 1. New trip ends seconds after start / origin shows COMPLETE TRIP | **None found.** `last_segment` still calls `endTripAtOrigin` as before |
| 2. Trip ends before the last stop | **None found** (same path) |
| 3. Ridership off: Arrived does not open | Fixed in code (F1) |
| 4. Ridership on: no count screen at ETA exactly 60 s | **None found.** Still opens only when whole minutes < 1, i.e. under 60 s |
| 5. Ridership on: no "Trip completed" after COMPLETE TRIP | **None found** in ridership logic; only layout sizing changed |
| Suggestion: show shuttle capacity at Pick Me stop | Not added (I: no new text or field) |

Server-side changes could still affect bugs 1, 2, 4 and 5, so retest all. A rider count above capacity is intended.

## 2. Test cases

Staging only; drivers 3656 / 3657; rider phones +91 8676913831 / 9205313831; route 2499 unedited, 2500 only for temporary schedules. "Auto" = test exists; "Update" = its assertion no longer matches; "New" = to write.

### P0: retest the bugs (~2 h)

| ID | Case and expected result | Coverage | Ridership |
|---|---|---|---|
| T01 | Bug 1: new trip right after a loop keeps running at the origin for 2+ min | Auto PM-G04, PM-A04 | off |
| T02 | Bug 2: trip ends only after the last stop | Auto PM-G01, G02, G03 | off |
| T03 | Bug 3 / F1: reaching the on-demand stop with an accepted rider opens Pick Me Arrived by itself, no tap | Auto PM-B03, C01 (confirm they do not tap "Confirm arrival") | off |
| T04 | F1 negative: on-demand stop with no accepted rider, or only a pending one, opens nothing | New | off |
| T05 | Bug 4: hold the shuttle where ETA reads exactly 60 s; record whether the count screen opens (expected: still not) | New, extends PM-S05 | on |
| T06 | Bug 5: COMPLETE TRIP at the origin shows "Trip completed" | Auto PM-R06, R07, C18 | 1 and 2 |
| T07 | Stop order and geofence, previously blocked by bug 1 | Auto PM-S01 to S05 | on |

### P1: changed areas (~1.5 h)

| ID | Note | Case and expected result | Coverage |
|---|---|---|---|
| T10 | N2 | Mark one rider Picked Up and one No Show in the app; open the pickup sheet: labels shown, no Move to Queue | New (I: sheet still lists them after marking) |
| T11 | N4 | On Pick Me Arrived, mark rider A (do not leave); rider B requests: banner; VIEW opens sheet; ASSIGN TO SELF; B appears, A's mark kept | New (both rider phones) |
| T12 | N4 | Same, B cancels while the sheet is open: row goes, A's mark kept; close sheet returns to Arrived | New |
| T13 | N5 | Mark A, leave; revisit the stop with B unmarked: A read-only; only B changes on the server | New. How to revisit a stop is unconfirmed; explore first |
| T14 | N5 | All riders already marked: GO TO NEXT STOP is enabled and returns with no error | New (same revisit) |
| T15 | F2 | COMPLETE TRIP with an unmarked accepted rider (ridership off): popup with the server's message and OK; trip still running | **Update** PM-B07 (expects a toast; will fail) |
| T16 | F3 | Return from Arrived: stop list refreshes without full-screen loader; repeat with network off: stays on the trip screen | New |
| T17 | F4 | A trip with START TRIP disabled in trip list, then VIEW DETAILS: still disabled. An allowed one stays enabled | New, extends PM-D01 |
| T18 | F5 | Scroll Home down, pull to refresh: list at top | New (needs enough route cards to scroll) |
| T19 | F6 | Schedule on 2500 more than 1 h out: popups read "n hr n min"; a request left 60+ min reads "Requested 1 hr n min ago" | Auto PM-D03, D04 + New. "1 day n hr" cannot be produced today: unit test in `ScheduleTextTest` only |
| T20 | F6 | Sheet age reads "Just now" / "Requested n min ago" | **Update** PM-F07 and `PickMeReviewSheet` (will fail) |
| T21 | - | Queue toast new wording | **Update** PM-DRV-006 (will fail) |
| T22 | F7 | Tablet emulator: open the pickup sheet with the taskbar showing, both orientations: REJECT / ASSIGN / CONFIRM fully visible and tappable | New, needs a tablet AVD (only the phone AVD `tms_api34` exists) |
| T23 | 1.25x | Tablet: Home, trip list, route detail, Arrived, count screens, popups: nothing clipped or overlapping | New, screenshot review |

Also update `ScheduleText.formatEta` if it lacks days.

### P2: regression (~3-4 h)

| Area | Existing tests | Ridership |
|---|---|---|
| Requests on Home, corner cases | PM-DRV-001 to 007, F01 to F11, C02, F30 | off |
| Requests and Arrived during a trip | PM-B01 to B12, F20 to F26 | off |
| Shuttle and trip start, schedule | PM-A01 to A05, D01 to D06 | off |
| Ridership count only | PM-R01 to R07 | 1 |
| Pickups and drop-offs | PM-C10 to C20 | 2 |
| Non-Pick Me smoke | `smokeTest`, `authTest` | - |

On-demand trip suites can be skipped unless wanted: no meaningful change found.

**Order:** ridership off (T01-T04, T10-T21, off regression), then 1 (R), then 2 (T05-T07, C), then tablet. Total is roughly **7 to 9 h** of running plus 2 to 3 h to write and update tests. These are estimates; full-loop tests dominate.

**Timing:** route 2499 takes no requests after about 22:00 IST. Rider CI uses driver 3656 and the same phone and route (Mon/Wed/Fri smoke, Sun regression, India daytime); this repo's scheduled `pickMeTest` runs Tue/Thu in India daytime (README timetable).

## 3. Manual (user)

These need operator actions. No automation or operator access is planned. Use a driver 3656 trip on route 2499 with accepted riders.

| ID | Steps | Expected |
|---|---|---|
| M1 (N1) | Stay on the trip screen. Operator marks rider A Picked Up | Sound and popup: "Picked-up", "Operator marked guest as ...", rider and stop name. Closes by itself in about 6 s; X also closes. Stop list updates without pull or loader |
| M2 (N1) | Operator marks rider B No Show | Same with "No Show" |
| M3 (N1) | Repeat while on Pick Me Arrived with an unsaved mark on another rider | Popup; marked rider becomes read-only; other mark kept |
| M4 (N1) | Repeat on Home and on the ridership count screen | From the code, **no popup** there. Confirm whether that is intended |
| M5 (N1) | Operator marks a rider of driver 3657 | No popup or sound for 3656 |
| M6 (N2) | After M1/M2 open the pickup sheet | "Picked Up" / "No Show" label, no Move to Queue |
| M7 (N5) | After M1, open the stop's Arrived screen, mark the rest, GO TO NEXT STOP | A read-only; server keeps the operator's status |
| M8 (N3) | Operator assigns a rider to 3656 while on trip screen, then on Arrived, then on Home | Sound on the first two. Home: the code shows no assign sound |
| M9 (F5) | Scroll Home down (no trip); operator updates a route | List returns to top |

## 4. Needed from the user

1. Set organisation ridership to off, then 1, then 2 (it was 2 at last check), or say who can.
2. OK to install the new APK on the emulator and create a tablet AVD (or use a real tablet).
3. Run window that avoids the CI times above and 22:00 IST.
4. Operator actions M1 to M9.
5. Ask the developer: are bugs 1, 2, 4, 5 meant to be fixed here; should the operator popup/sound also show on Home and the count screen; is the 1.25x tablet scaling intended? A build number bump would also help.

## 5. Build of 21 Dec

Written 21 Dec 2026. Static analysis only: nothing was installed or run. New APK `apps/driver-staging-v2.0.8-21dec.apk` (SHA-256 start `69c5f5e7`) against `apps/driver-staging-v2.0.8-16dec.apk` (`88138c3c`). Both say v2.0.8 (139), so check the path or hash before a run. **V** = seen in the binaries, **I** = inferred. V means the code is there, not that it works. Manifest and permissions, assets, native libs and layout XML are unchanged. Dex files 2-16 and 33-36 are byte-identical.

### 5.1 The six reported bugs

| # | Bug | Verdict | Evidence |
|---|---|---|---|
| 1 | New trip ends by itself / origin shows COMPLETE TRIP | **Code change found (V)**, effect I | `RouteDetailViewModel.handleMyTrackerData`: on `last_segment` it used to call `endTripAtOrigin` at once. Now it first calls the new `reachedUpcomingStop()` and ends the trip only if that stop has `seq == 0` (the origin). `reachedUpcomingStop` is the old arrival check moved out of `checkIsArrived`: stop is the upcoming one, is in the stop list, ETA under 1 min, no loader. Only the ridership-off branch calls it; the ridership-on branch never called `endTripAtOrigin` |
| 2 | Trip ends before the last stop | Same change (V) | Same code. Whether it holds depends on the server's `last_segment` flag and on the origin being `seq 0` (I). Risk: if the upcoming stop is null or not seq 0, the trip is no longer ended automatically at the origin |
| 3 | Arrived does not open (ridership off) | Fixed in the 16 Dec build | Unchanged here |
| 4 | Count screen missing at ETA exactly 60 s | **No change (V)** | The check is still `TimeUnit.SECONDS.toMinutes(duration) < 1`, so exactly 60 s is still excluded. Only the method it lives in moved |
| 5 | No "Trip completed" popup after COMPLETE TRIP (ridership on) | **No change (V)** | `PassengerCountViewModel.tripCompleted` and the popup logic are as before. The only edits are layout size flags in `FRTripCompletedDialogUi` |
| 6 | Arrived: no banner when the new request is for another stop | **No change (V)** | `PickMeArrivedFragment.handleSocketEvent` is byte-identical. It still shows the banner and sound only if `route_id` and `stop_id` both equal the Arrived stop; `PickupRequestUpdate` refresh needs the same stop too |
| - | Show shuttle capacity at the Pick Me stop | Not added (V) | No new string or field. The one new string `write_reason` ("Write reason") is not referenced by any code |

### 5.2 Other changes

| Screen | Change |
|---|---|
| Ridership count screen (`PassengerPickDropFragment`) | **The new-request banner and sound are gone (V).** `setUpView` no longer calls `ActionActivity.showPickMeBanner`, `onNewPickMeRequest` only reloads trip details when the route matches, and `PassengerCountViewModel.pickMeBanner` is removed. Intended or a regression: ask the developer |
| Route stop list | The orange request box always uses the plural "n **New** On-Demand Request(s)"; the plural without "New" is no longer used there (V). The chip-click callback (`onClickChip`) is removed (V). `toStopRows` rewritten: the pending box now depends on `OnDemandStopUi.isAdded` (V; exact rule I) |
| Pickup sheet | `PickupStatusPill` is replaced by an inline `PickupStatusLabel` inside `RequestRow`, for accepted riders only (V). Picked-up wording changes from "Picked Up" to **"Picked"** (string `picked`; `pickup_status_picked_up` is deleted). "No Show" is unchanged. Row buttons rebuilt (`RequestButtons` colours `PickedUpGreen`/`NoShowRed` removed, now Green/Red) |
| Pickup and reject sheets (Home and stop list) | Sending REJECT / ASSIGN / queue now shows a full-screen action loader and the sheet closes itself afterwards (`showActionLoader`, `closeAfterRequestHandled`); `PickupRequestsViewModel.refresh` is removed; the reject sheet's own sending state and DONE bar are gone (V) |
| Pick Me Arrived | Locked (already marked) rider rows are dimmed (`LockedAlpha`, `isLocked`); `StatusBox` rebuilt (V). Header texts "Picked" and "no show" unchanged |
| End Trip refused (F2) | Still a popup with the server message and OK, but now a `CommonAlertDialog` (OK only) instead of a Material dialog (V) |
| Select shuttle | New server error code on selecting a Fixed Route shuttle raises tracker status 8, `PICKME_REQUEST_RUNNING`, shown as a plain alert with the server message (V). Code number and server text not decoded; likely "a Pick Me request is running" (I) |
| Status icons / theme | `ic_status_no_show` redrawn (14 dp, new red), `ic_status_picked_up` deleted, bold instead of semi-bold in one text style (V) |
| Trip list, start-trip popups, help, video, count dialogs, Trip completed, banner, shuttle info | Layout size flags and `TripCardUi` signature only (V); visual change is I |
| Home, login, OTP, passcode, profile, side menu, ASAP screens | No change found |

Resources: removed drawable `ic_status_picked_up`, removed string `pickup_status_picked_up` ("Picked Up"), added string `write_reason` (unused). No plurals added or changed. Layout XML: no differences.

### 5.3 Existing tests that this build can break

| Test | Why | Confidence |
|---|---|---|
| PM-B01 (`PickMeInTripTest`, `assertEquals("1 On-Demand Request", box)`) | The box now reads "1 **New** On-Demand Request" | I, likely |
| PM-B07 | Needs the 16 Dec update (popup, not toast). The popup is now a `CommonAlertDialog`, so a locator for the Material dialog may miss it | I |
| Any pickup-sheet check for "Picked Up" or a pill (T10, M6) | Text is now "Picked" | V |
| Tests that close the sheet by tapping after ASSIGN / REJECT | The sheet may already be closed; the loader may hide buttons for a moment | I |
| `PickMeArrivedNewRequestTest` N02 (request at another stop) | Still expected to fail: bug 6 is not fixed | V |
| Any test expecting the banner or sound on the ridership count screen (PM-R / PM-C, if any) | Banner removed | V |
| `ArrivedScreen`, `PickMeArrivedScreen` boxes (`aiv_pick_up`, "picked up" / "no show") | Rows rebuilt; ids and descriptions not checked | I |

### 5.4 Prioritise

1. **P0, bugs 1 and 2 (changed code):** T01, T02 (PM-G01 to G04, PM-A04), ridership off. Also add: hold the shuttle at the last stop before the origin and confirm the trip ends only once at the origin; a new trip started right after a loop; a trip where the origin is not reached (expect no end).
2. **P0, bugs that should still fail:** T05 (bug 4), T06 (bug 5), N02 (bug 6). One run each to confirm; log as still open.
3. **P0, new behaviour:** count screen with a new request arriving (ridership 1 and 2): confirm no banner. Then ridership off: sheet actions (ACCEPT, REJECT, ASSIGN, queue) with the loader and auto-close.
4. **P1:** PM-B01 wording fix, PM-B07 and PM-F07 and PM-DRV-006 updates (still open from 16 Dec), T10 and M6 for "Picked" / "No Show", T11 to T14 on Pick Me Arrived with locked rows, select-shuttle error while a request is running (needs a server setup to cause it).
5. **P2:** P2 regression of section 2 unchanged; tablet checks T22 and T23 still apply.

Ask the developer: is bug 6 meant to be in this build; was removing the count-screen banner intended; is bug 4's exact-60 s case being left as is; what is the server code behind `PICKME_REQUEST_RUNNING`.
