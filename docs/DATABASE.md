# Database

PostgreSQL (Supabase) with PostGIS. The schema is defined only by the
version-controlled SQL files in `supabase/migrations/`; nothing is created by
hand in a dashboard.

## Conventions

| Topic | Rule |
| --- | --- |
| Keys | `uuid` primary keys from `gen_random_uuid()`; IDs are never guessable or sequential |
| Time | `timestamptz`, stored in UTC; `updated_at` maintained by trigger |
| Money | `bigint` in minor units (cents) with a `char(3)` currency; never floating point |
| Geography | `geography(Point, 4326)` with GiST indexes; distances in metres |
| Deletion | Accounts are deactivated, not deleted; financial and booking rows use `ON DELETE RESTRICT` |
| Immutability | Ledger, payment events, booking events and audit logs reject `UPDATE`, `DELETE` and `TRUNCATE` |
| Enums | PostgreSQL enum types for closed sets (statuses, roles, permissions) |
| Access | RLS enabled on every `public` table; no privileges for `anon`; explicit column-level grants for `authenticated` |
| Functions | `SECURITY DEFINER`, `search_path = ''`, `EXECUTE` granted explicitly (see [ARCHITECTURE.md](ARCHITECTURE.md#41-schemas-and-api-surface)) |

## Tables by domain

### Identity and access

| Table | Purpose |
| --- | --- |
| `profiles` | One row per `auth.users` row: name, phone, locale, account status |
| `user_roles` | Roles held by a user (`passenger`, `driver`, `support`, `admin`) |
| `role_permissions` | Permissions that come with a role (used for `support`) |
| `user_permissions` | Extra permissions granted to one staff member |
| `audit_logs` | Append-only record of administrative actions with before/after data |
| `private.settings` | Tunable platform parameters (not exposed over the API) |

### Drivers

| Table | Purpose |
| --- | --- |
| `driver_profiles` | Licence details, verification status, rating aggregates |
| `vehicles` | Registration, make, model, colour, VIN, category; one active vehicle per driver |
| `driver_documents` | Uploaded verification documents and their review status; files live in the private `driver-documents` bucket |
| `driver_status` | Availability, current booking, last-seen time |
| `driver_locations` | Latest position only, one row per driver; deleted when the driver goes unavailable |
| `ride_tracking` | Position trail recorded during an active ride only |

### Pricing

| Table | Purpose |
| --- | --- |
| `fare_rules` | Per vehicle category: base, per-km, per-minute, minimum, booking fee, waiting and cancellation terms |
| `fare_surcharges` | Peak and time-of-day surcharges with weekday and local-time windows |
| `fare_estimates` | Server-computed quotes per route option, with the full breakdown; a booking must reference one |

### Bookings and dispatch

| Table | Purpose |
| --- | --- |
| `bookings` | The ride: parties, places, route, estimated/proposed/agreed/final fare, status and timestamps |
| `booking_events` | Append-only lifecycle log (status changes, offers, destination changes) |
| `booking_offers` | One row per driver offered a booking in a dispatch round |
| `declined_drivers` | Passenger–driver exclusions with an expiry (decline cooldown) |
| `notifications` | In-app inbox and push outbox |
| `device_tokens` | FCM registration tokens per user device |

### Wallet and payments

| Table | Purpose |
| --- | --- |
| `wallet_accounts` | Cash, reward, earnings and platform accounts with cached `balance` and `held` |
| `wallet_transactions` | One row per movement of value, with a unique idempotency key |
| `wallet_ledger_entries` | Signed entries; each transaction's entries sum to zero |
| `wallet_holds` | Funds reserved for a booking until capture or release |
| `payment_intents` | Top-ups requested from a payment provider |
| `payment_events` | Provider webhook events, stored once per `(provider, event_id)` |
| `payment_methods` | Provider tokens and display data only (brand, last four digits); never card numbers or CVV |

### Rewards

| Table | Purpose |
| --- | --- |
| `reward_campaigns` | Trigger, amount or streak schedule, window, caps, credit lifetime |
| `reward_grants` | Credits issued, with a unique `dedupe_key`, expiry and remaining amount |
| `user_streaks` | Consecutive daily check-in counters |
| `referral_codes`, `referrals` | Referral attribution; paid when the referred user completes a first ride |

Wallet tables refer to a booking by id without a foreign key: the ledger is a
general-purpose record, bookings are never deleted, and holds are created only
by the booking functions.

Reward balances themselves are `user_reward` wallet accounts, so reward
movements appear in the same ledger as money. `reward_accounts` and
`reward_transactions` from the brief's suggested list are therefore not
separate tables.

### Feedback, support and content

_Planned for Phase 8; these tables do not exist yet._

| Table | Purpose |
| --- | --- |
| `reviews` | One review per participant per completed booking |
| `support_tickets`, `support_messages` | Customer support threads, with internal notes hidden from customers |
| `faq_articles`, `announcements` | Staff-managed content with audience and publication window |

## Row-level security model

| Data | Who can read | Who can write |
| --- | --- | --- |
| Own profile | Owner; staff with `users.read` | Owner (name, phone, avatar, locale only) |
| Roles and permissions | Owner (own rows); staff with `permissions.manage` | Admin functions only |
| Driver profile, vehicle, documents | Owner; staff with `drivers.read` | Owner (descriptive fields); review through admin functions |
| Driver position | The passenger of that driver's active booking; nobody else | `driver_update_location` only |
| Bookings | The passenger; the assigned driver; staff with `bookings.read` | Functions only |
| Offers | The offered driver | Functions only |
| Wallet accounts, entries, holds | The account owner; staff with `payments.read` | Ledger functions only |
| Audit logs | Staff with `audit.read` | Triggers and admin functions only |
| Pricing, reward campaigns | Any signed-in user (active rows) | Staff with `pricing.manage` / `rewards.manage`, audited by trigger |

Policies call `private.has_permission(uid, permission)`, a `SECURITY DEFINER`
predicate, so they do not recurse into the tables they protect. `auth.uid()` is
wrapped as `(select auth.uid())` so it is evaluated once per statement.

## Integrity rules worth knowing

- **One active booking per passenger and per driver:** partial unique indexes.
- **One pending offer per driver, one offer per driver per booking:** unique
  indexes on `booking_offers`.
- **Legal transitions only:** trigger on `bookings.status`
  ([state machine](ARCHITECTURE.md#51-booking-state-machine)).
- **Balanced ledger:** deferred constraint trigger on `wallet_ledger_entries`.
- **No overdraft, no double-spend:** `CHECK (balance >= 0)` and
  `CHECK (held <= balance)` on user accounts; postings and holds lock the
  account row.
- **No duplicate rewards or payments:** unique `dedupe_key`, unique
  `(provider, event_id)`, unique `idempotency_key`.
- **Re-verification:** changing a licence number, plate or VIN on an approved
  driver sends the driver back to review.

## Migrations

- Files are named `<UTC timestamp>_<description>.sql` and applied in order.
- A merged migration is never edited; fix forward with a new one.
- Each migration ends by granting exactly the privileges it intends.
- `scripts/db-local.sh reset` rebuilds a database from zero, which is how every
  test run starts, so migrations are proven to apply cleanly each time.

## Testing

`supabase/tests/` holds integration tests that run against a real PostgreSQL
with real concurrent connections. They cover RLS per role, privilege
allowlists, state-machine violations, simultaneous acceptance, double-spend
attempts, duplicate rewards and ledger reconciliation. See
[DEVELOPMENT.md](DEVELOPMENT.md#database-tests).

The local harness loads `supabase/tests/shim/supabase-shim.sql` first. It
recreates what the Supabase platform provides (the `anon`, `authenticated` and
`service_role` roles, `auth.users`, `auth.uid()`, `storage.objects`, the
Realtime publication) so the same migrations run on plain PostgreSQL. The shim
is never applied to a Supabase project.

## Retention

| Data | Kept |
| --- | --- |
| Latest driver position | Until the driver goes unavailable |
| Ride position trail | 90 days after the ride (setting `privacy.ride_tracking_retention_days`), for dispute handling |
| Ledger, payment events, bookings, audit logs | Indefinitely; required for accounting and disputes — confirm the legally required period per market |
| Notifications | 90 days |
| Verification documents | While the driver is active, then per local law |

Retention jobs are part of Phase 10; until they exist the periods above are
policy, not yet enforced by code.
