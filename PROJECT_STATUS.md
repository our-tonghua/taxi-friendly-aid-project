# Project status

_Last updated: 2026-12-08 (UTC)_

## Current milestone

**Backend core complete and tested; Android foundation builds in CI.**

Phase 1 is done. The database side of Phases 2–7 (accounts, driver
verification, location, fares, dispatch, ride lifecycle, wallet, rewards) is
implemented and covered by integration tests. No Android feature screens, edge
functions or admin dashboard exist yet, so the platform cannot be used end to
end.

## Phase overview

| Phase | Database and business rules | Edge functions | Android |
| --- | --- | --- | --- |
| 1 Foundation | Done, tested | — | Done; build, unit tests and lint pass in CI |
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
Material 3 theme with light, dark and system modes; guard against shipping a
secret key. The Phase 1 start screen was replaced in Phase 2 by session-based
routing (see the Phase 2 entry); its connection check, `BackendHealthChecker`,
is kept with its tests but nothing calls it yet.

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

- **App never run on a device.** The Android project builds and passes its unit
  tests and lint in CI, but nobody has launched it on a device or emulator, and
  there are no instrumented or UI tests yet.
- **Not run on Supabase.** Migrations and tests ran on PostgreSQL 16.16 +
  PostGIS 3.4 with a shim for Supabase's roles, `auth` and `storage` schemas.
  `supabase start`, a hosted project, Realtime delivery, Storage uploads and
  pg_cron scheduling have not been exercised.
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

Run on 2026-12-08. The CI runs are on GitHub Actions at commit `8cebd7c`
([Android](https://github.com/nashiddev/taxi-friendly-aid-app/actions/runs/48023111167),
[Backend](https://github.com/nashiddev/taxi-friendly-aid-app/actions/runs/48023111165));
every backend run starts from a database rebuilt from zero.

| Suite | How it was run | Result |
| --- | --- | --- |
| Backend integration, 8 files (`supabase/tests`) | `scripts/db-local.sh test`, locally and in CI | **161 passed, 0 failed** in both |
| Android unit tests (`core:common`, `core:model`, `core:network`) | `./gradlew test` in CI | Passed |
| Android debug build | `./gradlew :app:assembleDebug` in CI | Passed |
| Android lint | `./gradlew :app:lintDebug` in CI | Passed (no errors; warnings not reviewed) |
| ktlint 1.8.0 | `scripts/lint-kotlin.sh`, locally and in CI | Clean |
| Instrumented and UI tests | — | None written yet |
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
`ci: allow manual runs and pin the backend job to PostgreSQL 16`. See `git log`.

Repository: `nashiddev/taxi-friendly-aid-app` on GitHub (private).

## Next recommended task

1. Run the migrations and the test suite against `supabase start` or a
   staging Supabase project.
2. Build the `estimate-fare` and `payments-webhook` edge functions with tests
   against fakes; they unblock booking and top-ups from a device.
3. Phase 2 on Android: `feature:auth` (welcome, registration, login,
   recovery) against the implemented backend, with ViewModel tests.
4. Configure detekt now that a real build runs, and review the Android lint
   warnings.
