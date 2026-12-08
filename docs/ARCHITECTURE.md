# Architecture

This document explains how the platform is put together and why. Sections 5–7
(dispatch, wallet, fares) describe the backend rules that the rest of the system
depends on. [PROJECT_STATUS.md](../PROJECT_STATUS.md) says which parts exist
today.

## 1. Principles

1. **The client is untrusted.** Anything that affects money, ride assignment,
   roles or rewards is decided in PostgreSQL. The Android app renders state and
   submits intents; it never computes a fare that the backend then believes.
2. **One place per rule.** A business rule lives in exactly one database
   function. Clients, edge functions and the admin dashboard all call that
   function instead of re-implementing it.
3. **Correctness by construction where possible.** State transitions,
   ledger balance and one-driver-per-ride are enforced by constraints and
   triggers, so a bug in a function fails loudly instead of corrupting data.
4. **Honest scope.** A feature is "done" when its behavior is tested, not when
   a screen exists.

## 2. System overview

```mermaid
flowchart LR
  subgraph Client["Untrusted clients"]
    A[Android app<br/>passenger + driver]
    W[Admin dashboard<br/>Next.js]
  end
  subgraph Supabase
    AUTH[Auth]
    API[PostgREST<br/>RPC + RLS]
    RT[Realtime]
    ST[Storage]
    EF[Edge Functions]
    DB[(PostgreSQL + PostGIS)]
  end
  A & W --> AUTH
  A & W --> API --> DB
  A --> RT --> DB
  A --> ST
  A & W --> EF
  EF --> DB
  EF --> G[Google Routes API]
  EF --> P[Payment provider]
  EF --> F[Firebase Cloud Messaging]
  P -- signed webhooks --> EF
```

| Concern | Where it lives | Why |
| --- | --- | --- |
| Identity | Supabase Auth | Email/password, verification, recovery and Google sign-in without custom crypto |
| Authorization | RLS policies and permission checks inside functions | Enforced for every access path, including Realtime |
| Business rules | `SECURITY DEFINER` functions in PostgreSQL | Atomic with the data they change; testable without a device |
| Anything needing a secret | Edge Functions | Google and payment keys never ship in the APK |
| Live updates | Realtime (row changes filtered by RLS) | Booking status, offers, driver position |
| Background delivery | FCM, fed by a `notifications` outbox table | Realtime does not reach a backgrounded app |

## 3. Android application

### 3.1 Layers

```
Presentation   Compose screens  →  ViewModel (StateFlow<UiState>)  →  events
Domain         Use cases, models, repository interfaces   (pure Kotlin, no Android)
Data           Repository implementations: Supabase, Room cache, DataStore, location
```

- **Unidirectional data flow.** A screen observes one immutable `UiState` and
  sends events to its ViewModel. Composables hold no business logic.
- **Use cases only where they earn their keep:** operations that combine
  repositories or carry rules (`RequestBooking`, `ObserveActiveRide`). Simple
  reads go from ViewModel to repository directly; a pass-through use case is
  the "unnecessary abstraction" the brief warns against.
- **Errors are values.** Repositories return `AppResult<T>`; exceptions are
  mapped once, at the data boundary, into a closed `AppError` hierarchy that the
  UI can render and tests can assert on.
- **Server is the source of truth.** Room caches history and reference data for
  offline reading. It never holds an authoritative balance or booking status.

### 3.2 Modules

Dependencies point downward only: `app → feature → core`. Features never depend
on each other; they meet through navigation routes owned by `app`.

| Module | Type | Responsibility | Phase |
| --- | --- | --- | --- |
| `app` | application | Entry point, Hilt graph, session-based routing between the auth flow, password recovery and the signed-in graph | 1 |
| `core:common` | Kotlin/JVM | `AppResult`, `AppError`, dispatcher provider, pure helpers | 1 |
| `core:designsystem` | Android library | Theme, colors, type, shapes, shared components | 1 |
| `core:datastore` | Android library | User preferences (theme mode) | 1 |
| `core:network` | Android library | Supabase client, configuration, Keystore-encrypted session storage, Supabase error mapping | 1 |
| `core:model` | Kotlin/JVM | Domain models shared by features | 1 |
| `core:domain` | Kotlin/JVM | Validation rules mirroring database constraints, repository contracts | 2 |
| `core:database` | Android library | Room cache | 5 |
| `core:location` | Android library | Fused location, permission state | 3 |
| `core:ui` | Android library | Feature-agnostic composables built on the design system | 2 |
| `core:data` | Android library | Supabase implementations of the repository contracts; the only module besides `core:network` that sees Supabase types | 2 |
| `core:testing` | Android library | Repository fakes, test data and a main-dispatcher rule, used by unit tests only | 2 |
| `feature:auth` | feature | Welcome, sign-in (email and Google), registration as passenger or driver, email confirmation and password reset by code | 2 |
| `feature:profile` | feature | Profile, name and phone, theme, sign-out, becoming a driver, driver verification (license, vehicle, documents, submission) | 2 |
| `feature:maps` | feature | Map, place search, route options | 3 |
| `feature:booking` | feature | Fare estimate, request, tracking (passenger) | 4 |
| `feature:dispatch` | feature | Incoming offers, accept/decline (driver) | 4 |
| `feature:driver` | feature | Dashboard, availability, active ride | 4–5 |
| `feature:wallet` | feature | Balances, top-up, transaction history | 6 |
| `feature:rewards` | feature | Check-in, streaks, reward history | 7 |
| `feature:history` | feature | Bookings, receipts, PDF export | 8 |
| `feature:support` | feature | Tickets, FAQ, reviews | 8 |
| `feature:notifications` | feature | Inbox, FCM handling | 4 |

Only modules with real content are in the Gradle build; the rest are added in
the phase shown. `feature:passenger` from the brief is covered by
`feature:booking` plus `feature:maps`, and `feature:admin` is the web dashboard,
not an Android module: administrators need tables, filters and bulk actions that
suit a browser.

Shared build configuration lives in `android/build-logic` as convention plugins
so that SDK levels, Kotlin options, Compose and Hilt setup are declared once.
Feature modules apply `tfa.android.feature`, which adds Compose, Hilt,
type-safe navigation and `core:ui`, plus `core:testing` for unit tests. A
feature depends on core modules only, never on another feature; the app
module connects features through navigation callbacks.

### 3.3 Networking choice

The brief suggests Retrofit or Ktor. The app uses **supabase-kt**, which is
built on Ktor: it handles session refresh, PostgREST, Realtime channels,
Storage and Functions with one authenticated client. Hand-written Retrofit
interfaces for the same endpoints would duplicate that and still need a
separate WebSocket stack for Realtime.

### 3.4 Location

Location is collected only while a driver is available or on an active ride,
and only while a passenger has the map open or a ride in progress. The backend
enforces the driver half independently: `driver_update_location` rejects
updates from a driver who is neither available nor on a ride, and going
unavailable deletes the stored position.

## 4. Backend

### 4.1 Schemas and API surface

| Schema | Contents | Exposed over the API |
| --- | --- | --- |
| `public` | Tables (all with RLS), client RPCs, admin RPCs, `service_*` RPCs | Yes |
| `private` | Internal functions, settings, permission predicates | No |
| `auth`, `storage` | Managed by Supabase | Via Supabase services |

Function naming tells you who may call it:

| Prefix | Caller | Authorization |
| --- | --- | --- |
| none (`request_booking`) | Signed-in user | `auth.uid()`, role and account status checked inside |
| `driver_` | Signed-in driver | As above, plus driver eligibility |
| `admin_` | Staff | Named permission required; every call audited |
| `service_` | Edge Functions using the service-role key | `EXECUTE` granted to `service_role` only |

Rules that every function follows:

- `SECURITY DEFINER` with `SET search_path = ''` and schema-qualified names.
- The acting user always comes from `auth.uid()`, never from a parameter.
- `EXECUTE` is revoked from `PUBLIC` by default and granted explicitly. A test
  compares the granted set to an allowlist, so a new function cannot become
  callable by accident.
- Expected business failures raise `P0001` with a stable snake_case message
  (`insufficient_funds`). Permission failures raise `42501`. Outcomes of an
  expected race (two drivers accepting) are returned as a value, not an error.

### 4.2 Roles and permissions

`passenger` and `driver` are chosen at registration. `support` and `admin` can
only be granted by an administrator. Roles are stored in `user_roles` and
looked up server-side; no JWT claim supplied by the client is trusted.

Administrators hold every permission. Support staff hold only the permissions
mapped to the `support` role (read users, bookings and payments; work tickets;
escalate), and an administrator can grant an individual extra permissions such
as `payments.refund`. Sensitive operations check a named permission, not a role.

### 4.3 Edge Functions

| Function | Purpose | Secret it protects |
| --- | --- | --- |
| `estimate-fare` | Calls Google Routes for route alternatives, then stores priced estimates | Routes API key |
| `payments-create-intent` | Creates a top-up with the payment provider | Provider secret key |
| `payments-webhook` | Verifies the signature, then records the event idempotently | Webhook signing secret |
| `send-push` | Delivers rows from the `notifications` outbox through FCM | Firebase service account |

Payment providers sit behind one TypeScript interface (`createIntent`,
`verifyWebhook`, `refund`), so the provider is a configuration choice.

## 5. Dispatch

### 5.1 Booking state machine

```mermaid
stateDiagram-v2
  [*] --> searching: request_booking (funds reserved)
  searching --> accepted: first valid acceptance
  searching --> cancelled: passenger cancels
  searching --> expired: no driver in time
  accepted --> driver_arrived
  accepted --> searching: driver cancels or disconnects
  accepted --> cancelled
  driver_arrived --> in_progress: ride started
  driver_arrived --> searching: driver cancels
  driver_arrived --> cancelled
  in_progress --> completed: settlement
  in_progress --> cancelled: staff only
  completed --> [*]
  cancelled --> [*]
  expired --> [*]
```

A `BEFORE UPDATE` trigger rejects any transition not in this diagram, and
clients have no `UPDATE` privilege on `bookings` at all. Every change appends a
row to `booking_events`. Terminal bookings are frozen.

### 5.2 Algorithm

`request_booking(fare_estimate_id, client_request_id, proposed_fare, use_reward_credits)`
runs in one transaction:

1. Check the caller: signed in, active, verified email, passenger role.
2. Return the existing booking if `client_request_id` was already used
   (retries after a network failure are safe).
3. Load the caller's unexpired fare estimate. Pickup, destination, distance and
   price come from that server-created row, not from the request.
4. Reserve funds (section 6.3). Insufficient funds abort the request.
5. Insert the booking as `searching`. A partial unique index allows one active
   booking per passenger, which also stops duplicate requests.
6. Run a dispatch round.

A **dispatch round** (`private.dispatch_booking`):

1. Lock the booking row. Stop unless it is still `searching`.
2. Expire offers whose time ran out. If any offer is still pending, wait.
3. Select candidate drivers who are, all at once: approved, account active,
   licence not expired, available, not on a ride, without another pending
   offer, with a position newer than the staleness limit, driving the requested
   vehicle category, within the search radius (which grows each round), not
   the passenger, not already offered this booking, and not inside a decline
   cooldown for this passenger.
4. Rank by distance to pickup, adjusted by rating and by time spent waiting
   (weights are settings). Send offers to the best *N*.
5. Write a notification per offered driver. Realtime delivers the offer row to
   a foregrounded app; FCM wakes a backgrounded one.

Rounds are triggered by booking creation, by a decline, by a driver
cancellation, and by a periodic `dispatch_tick` (pg_cron) that also expires
overdue bookings and releases their reserved funds.

### 5.3 Atomic acceptance

```
accept_booking_offer(offer_id):
  read offer (must belong to auth.uid())
  SELECT … FROM bookings WHERE id = offer.booking_id FOR UPDATE   -- serialization point
  booking no longer searching?        → return 'already_taken' / 'booking_cancelled' / 'booking_expired'
  offer not pending or past deadline? → return 'offer_expired'
  driver no longer eligible?          → return 'driver_not_eligible'
  assign driver, mark offer accepted, supersede other offers, notify passenger
  return 'accepted'
```

Every competing acceptance blocks on the same row lock. The first to commit
wins; the others wake up, see the booking is no longer `searching`, and get a
definite answer. A partial unique index (one active booking per driver) is a
second line of defense, and a concurrency test fires many acceptances at once
to prove exactly one succeeds.

### 5.4 Declines and cooldown

A decline (or a driver cancelling after accepting) writes
`declined_drivers(passenger_id, driver_id, excluded_until)`. The exclusion is
keyed on the passenger, so it covers both later rounds of the same booking and
a fresh request from that passenger. Its duration is the
`dispatch.decline_cooldown_seconds` setting.

### 5.5 Failure handling

| Situation | Behavior |
| --- | --- |
| No eligible drivers | Stay `searching`; widen the radius next round; `expired` at the deadline, funds released |
| Offer ignored | Offer expires; next round goes to other drivers |
| Driver cancels | Back to `searching`, driver excluded, deadline extended |
| Driver disconnects before pickup | `dispatch_tick` unassigns after a configurable silence |
| Driver goes unavailable | Their pending offers are closed without penalty |
| Passenger cancels | Free while searching or inside the grace period; otherwise the cancellation fee is charged |
| Network retry | Same `client_request_id` returns the same booking; re-accepting your own ride returns `accepted` |
| Destination change | Allowed until the ride starts: new server estimate, reservation replaced in the same transaction or the change is refused |

## 6. Wallet and rewards

### 6.1 Double-entry ledger

Every movement of value is a `wallet_transaction` with two or more
`wallet_ledger_entries` that sum to zero. An account's balance is the sum of
its entries; the `balance` column is a cache that only the ledger trigger
writes.

| Account | Owner | Meaning |
| --- | --- | --- |
| `user_cash` | Passenger | Money added through a payment provider |
| `user_reward` | Passenger | Promotional credits: not withdrawable, expiring |
| `driver_earnings` | Driver | Earned fares awaiting payout |
| `platform_clearing` | System | Mirror of money held at the payment provider |
| `platform_revenue` | System | Commission |
| `platform_promo` | System | Source of reward credits (the promotion budget) |
| `platform_loss` | System | Chargeback shortfalls |

Guarantees, each enforced by the database:

- **Balanced:** a deferred constraint trigger rejects a transaction whose
  entries do not sum to zero.
- **No overdraft:** `CHECK (balance >= 0)` on user accounts. Postings lock the
  account row, so concurrent spends serialize.
- **Immutable:** transactions and entries cannot be updated, deleted or
  truncated. Corrections are new, opposite transactions.
- **Idempotent:** every transaction has a unique idempotency key. Replaying a
  webhook or a retry returns the original transaction.
- **Reconcilable:** `private.ledger_discrepancies()` compares cached balances
  with entry sums; a test asserts it returns nothing.

### 6.2 Money and reward credits stay separate

Cash and reward credits are different accounts. Reward credits can pay for at
most a configurable share of a fare, can never be refunded to a card or paid
out, and expire. Each grant records how much of it remains, so redemption
consumes the oldest-expiring credits first and expiry removes only what is
left.

### 6.3 Paying for a ride

1. **Reserve** at request time: `wallet_holds` rows raise `held` on the reward
   and cash accounts for the fare plus a buffer for waiting charges. The update
   only succeeds while `balance - held` covers it, so the same money cannot back
   two bookings.
2. **Capture** at completion: the final fare (never more than was reserved) is
   posted as one transaction — passenger cash and reward debited, driver
   earnings and platform commission credited — and the unused reservation is
   released.
3. **Release** on cancellation or expiry, minus any cancellation fee.

### 6.4 Payment provider events

`service_record_payment_event` is the only way provider money enters the
ledger. It stores each `(provider, event_id)` once. A successful top-up credits
`user_cash` against `platform_clearing`; a refund reverses it; a chargeback
debits what the user still has, books the shortfall to `platform_loss`, freezes
the wallet and suspends the account pending review.

### 6.5 Rewards

A campaign defines a trigger (sign-up, first ride, completed ride, daily
check-in, referral, feedback), an amount or streak schedule, a validity window,
per-user and total caps, and a credit lifetime. A grant carries a unique
`dedupe_key` such as `checkin:<user>:<date>` or `ride:<booking>`, so the same
event can never pay twice, even under concurrent calls.

Daily check-in is an explicit action by the user, not background tracking.
Feedback rewards depend only on a review being submitted, never on its rating.
Referral rewards pay when the referred user completes a first ride, which makes
fake sign-ups worthless.

## 7. Fares

`private.compute_fare(category, distance_m, duration_s, at)` is the single
pricing function:

```
subtotal = base_fare + per_km × distance + per_minute × duration
total    = max(minimum_fare, subtotal + surcharges + booking_fee)
```

- Amounts are integers in minor currency units; no floating-point money.
- Traffic enters through the duration: `estimate-fare` passes Google's
  traffic-aware duration when it has one.
- Surcharges are rows (`peak`, `night`) with a weekday and local-time window,
  either a multiplier or a flat amount.
- The stored estimate keeps the full breakdown shown to the passenger. The
  booking stores `estimated_fare`, `proposed_fare`, `agreed_fare` and
  `final_fare` separately. Drivers see both the estimate and any proposal
  before accepting.
- Route options are labelled by what was measured: "fastest" and "shortest"
  are assigned only by comparing the returned alternatives.

## 8. Cross-cutting

- **Configuration:** tunables (offer timeout, radius, cooldown, commission,
  buffers) are rows in `private.settings`, changed through an audited admin
  function. Secrets are environment variables; see `.env.example`.
- **Audit:** `audit_logs` is append-only and written by every `admin_` function
  and by triggers on admin-managed tables.
- **Observability:** booking and ledger tables are their own event log.
  Client-side crash and performance reporting is added in Phase 10.
- **Accessibility and localization:** all user-facing strings are resources;
  components carry content descriptions and respect font scaling.

## 9. Decisions and deviations

| Decision | Reason |
| --- | --- |
| Monorepo with `android/`, `supabase/`, later `admin/` | Schema, functions and clients change together |
| Business rules in SQL functions rather than edge functions | Atomicity with the data, real concurrency tests, one implementation for all clients |
| supabase-kt instead of Retrofit | See 3.3 |
| Admin as a web dashboard, not an Android module | The brief recommends it; staff workflows suit a browser |
| Wallet ledger built before bookings (brief orders it Phase 6) | A booking must reserve funds atomically when it is created |
| Fare is an upfront price; waiting charges capped by the reserved buffer | The passenger is never charged more than was reserved |
| One currency per deployment (`platform.currency`) | Accounts already carry a currency; multi-currency is an extension, not a rewrite |
| Toolchain pinned to a publicly CI-verified combination | See [DEVELOPMENT.md](DEVELOPMENT.md#toolchain-versions) |
