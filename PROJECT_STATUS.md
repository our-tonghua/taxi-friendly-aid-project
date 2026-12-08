# Project status

_Last updated: 2026-12-08 (UTC)_

## Current milestone

**Backend core complete and tested; Android at foundation stage.**

Phase 1 is done. The database side of Phases 2–7 (accounts, driver
verification, location, fares, dispatch, ride lifecycle, wallet, rewards) is
implemented and covered by integration tests. No Android feature screens, edge
functions or admin dashboard exist yet, so the platform cannot be used end to
end.

## Phase overview

| Phase | Database and business rules | Edge functions | Android |
| --- | --- | --- | --- |
| 1 Foundation | Done, tested | — | Written; **Gradle build not yet run** |
| 2 Authentication and profiles | Done, tested | — | Not started |
| 3 Maps and location | Done, tested (availability, positions, nearby query) | `estimate-fare` not started | Not started |
| 4 Booking and dispatch | Done, tested | `send-push` not started | Not started |
| 5 Ride management | Done, tested | — | Not started |
| 6 Wallet and payments | Done, tested (ledger, holds, provider events) | `payments-*` not started | Not started |
| 7 Rewards | Done, tested (reviews-based feedback reward pending) | — | Not started |
| 8 History and support | Receipts done; reviews, tickets, FAQ not started | — | Not started |
| 9 Administration | Staff functions and permissions done | — | Dashboard not started |
| 10 Quality and release | Not started | | |

## Implemented

**Design:** architecture, module map, database design, security model, API
reference, deployment checklist, development and contribution guides.

**Backend (14 migrations)**

- Deny-by-default privileges, private schema, audited settings.
- Profiles, roles, permission model; append-only audit log; audited access,
  suspension and settings management.
- Driver onboarding, document storage, staff verification, re-verification.
- Availability and location with server-enforced collection rules.
- Notification inbox and push outbox.
- Double-entry wallet ledger, fund reservation, payment-provider events,
  manual adjustments, reconciliation function.
- Reward campaigns, idempotent grants, streaks, referrals, FIFO expiry.
- Fare engine with surcharges and server-created estimates.
- Bookings with an enforced state machine and immutable event log.
- Dispatch: idempotent requests, ranked offers, atomic acceptance, decline
  cooldown, expiry, re-dispatch, silent-driver handling.
- Ride lifecycle: arrival check, start, completion with settlement,
  cancellation fees, destination change, ride trail, receipts.

**Android:** multi-module project with convention plugins; `core:common`,
`core:model`, `core:designsystem`, `core:datastore`, `core:network`, `app`;
Material 3 theme with light, dark and system modes; start screen with theme
choice and backend connection status; guard against shipping a secret key.

**Tooling:** local database harness, ktlint script, two CI workflows.

## Pending

- **Android:** first real build; every feature screen (auth, maps, booking,
  driver, wallet, rewards, history, support); ViewModel and UI tests; detekt.
- **Edge functions:** `estimate-fare` (Google Routes), `payments-create-intent`,
  `payments-webhook` (signature verification), `send-push` (FCM).
- **Backend:** reviews and driver ratings (dispatch ranking uses a neutral
  default until then); support tickets, FAQ, announcements; driver payouts;
  refunds of ride fares; per-user rate limits; retention jobs; analytics views.
- **Admin dashboard** (Next.js).
- **Phase 10:** security review, load and performance testing, accessibility
  audit, release signing.

## Known issues and limits

- **Android build unverified.** No `./gradlew` task has run: Maven Central and
  Google Maven were unreachable where this was written. See
  [docs/DEVELOPMENT.md](docs/DEVELOPMENT.md#android).
- **Not run on Supabase.** Migrations and tests ran on PostgreSQL 16.16 +
  PostGIS 3.4 with a shim for Supabase's roles, `auth` and `storage` schemas.
  `supabase start`, a hosted project, Realtime delivery, Storage uploads and
  pg_cron scheduling have not been exercised.
- **CI has never run.** The repository has not been pushed.
- **No live integration.** No Supabase, Google, Firebase or payment-provider
  credentials were available, and the code that would call them does not exist.
- **Destination change** is supported until the ride starts, not during it.
- **Waiting charges** are capped by the amount reserved at request time.
- **One commit ordering flaw:** `chore(android): initialize Gradle project…`
  references `build-logic`, which arrives in the next commit, so that single
  commit does not configure on its own.
- Android toolchain versions are deliberately behind the newest releases; see
  [docs/DEVELOPMENT.md](docs/DEVELOPMENT.md#toolchain-versions).
- No performance testing: dispatch locks one campaign row per budgeted reward
  grant and one booking row per acceptance; behaviour under load is unmeasured.

## Test results

Run on 2026-12-08 at the commit below, from a database rebuilt from zero.

| Suite | How it was run | Result |
| --- | --- | --- |
| Backend integration, 8 files (`supabase/tests`) | `scripts/db-local.sh test` | **161 passed, 0 failed** |
| Pure-Kotlin unit tests (`core:common`, `core:model`, `core:network`) | Standalone Kotlin 2.0.21 compiler + JUnit 4, **not Gradle** | 27 passed, 0 failed |
| ktlint 1.8.0 | `scripts/lint-kotlin.sh` | Clean |
| Android Gradle build, Android lint, instrumented and UI tests | — | **Not run** |
| Edge function tests, admin dashboard tests | — | Nothing to test yet |

What the backend suite demonstrates, each with a dedicated test:

| Requirement from the brief | Test |
| --- | --- |
| Two or more drivers accepting the same booking simultaneously | `dispatch.test.mjs` — eight concurrent acceptances, exactly one winner |
| Declined drivers excluded during their cooldown | `dispatch.test.mjs` — excluded on later rounds and on a new request, eligible after expiry |
| Wallet funds cannot be spent twice | `wallet.test.mjs` — concurrent debits and concurrent reservations |
| Reward credits cannot be duplicated | `rewards.test.mjs` — concurrent grants and check-ins; `wallet.test.mjs` — webhook redelivery |
| No access to another user's bookings or financial records | `dispatch.test.mjs`, `wallet.test.mjs`, `privileges.test.mjs` |
| Ride status transitions cannot be skipped or manipulated | `rides.test.mjs`, `dispatch.test.mjs` |

Two of the concurrency tests were checked by temporarily removing the
safeguard they protect (the booking row lock in acceptance, the balance guard
in reservations) and confirming the test then fails.

## Latest commit

The commit before this status update:
`docs: align the database guide with what is implemented`. See `git log`.

## Next recommended task

1. On a machine with the Android SDK, run
   `cd android && ./gradlew test :app:assembleDebug` and fix what the first
   real build reports. Then push and confirm both CI workflows pass.
2. Run the migrations and the test suite against `supabase start`.
3. Build the `estimate-fare` and `payments-webhook` edge functions with tests
   against fakes; they unblock booking and top-ups from a device.
4. Phase 2 on Android: `feature:auth` (welcome, registration, login,
   recovery) against the implemented backend.
