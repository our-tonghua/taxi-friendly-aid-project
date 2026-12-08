# Security

Security is treated as a feature of this platform, but **no claim is made that
it is production-secure.** This document is the security design.
[PROJECT_STATUS.md](PROJECT_STATUS.md) records which controls are implemented
and which automated tests exercise them. There has been no penetration test, no
external audit and no load test.

## Reporting a vulnerability

Please do not open a public issue. Email the maintainer at the address on the
repository owner's GitHub profile with steps to reproduce. You should get an
acknowledgement within five working days.

## Threat model

The attacker we design for is a signed-in user with a modified app, or a script
holding a valid session token, who calls the API directly.

| Threat | Control |
| --- | --- |
| Changing one's own wallet balance | Clients have no write privilege on wallet tables. Balances change only through ledger functions; `CHECK` constraints forbid overdraft |
| Spending the same funds twice | Holds and postings lock the account row; `held <= balance` is a constraint |
| Replaying a payment webhook | Signature verification in the edge function; `(provider, event_id)` stored once; idempotency keys on transactions |
| Two drivers taking one ride | Row lock on the booking during acceptance; one-active-booking-per-driver unique index |
| Accepting a ride that was not offered | Acceptance requires an offer row owned by `auth.uid()`; offers are created only by dispatch |
| Impersonating a driver | Dispatch considers only drivers approved by staff; changing licence, plate or VIN returns the driver to review |
| Granting oneself a role | Sign-up accepts only `passenger` or `driver`; staff roles require `permissions.manage` and are audited |
| Skipping ride states or forging a fare | Transition trigger on `bookings`; distance and price come from a server-created estimate |
| Reading other users' bookings or money | RLS on every table; random UUID keys; tests assert cross-user reads return nothing |
| Harvesting driver positions | No direct read of `driver_locations`; the nearby query returns coarse points without identities; exact position only to the passenger of an active ride |
| Farming reward credits | Unique `dedupe_key` per event; per-user and budget caps; verified email required; referral pays only after a real completed ride |
| Unauthorized admin actions | Named permission checked inside each admin function; append-only audit log |
| Leaking keys | Service-role, Google server and payment keys exist only in edge function secrets; `.gitignore` blocks local secret files |

## Security-sensitive operations

These are the operations that get extra scrutiny in review and dedicated tests.

| Operation | Why it is sensitive |
| --- | --- |
| `request_booking` | Reserves funds; must be idempotent and must not double-reserve |
| `accept_booking_offer` | Assignment race; must have exactly one winner |
| `complete_ride`, `cancel_booking` | Move money between passenger, driver and platform |
| `service_record_payment_event` | The only entry point for external money |
| Reward grants and daily check-in | Create value; must not be repeatable |
| `driver_update_location`, `nearby_drivers` | Personal location data |
| Driver document upload and review | Identity documents; private bucket, staff-only review |
| `admin_*` functions | Role, permission, suspension, refund, pricing and settings changes |
| Account sign-up trigger | Assigns the initial role from user-supplied metadata |

## Controls by layer

**Database**

- RLS enabled on every table in `public`; `anon` has no table privileges.
- Column-level grants limit what an owner can change on their own rows.
- `SECURITY DEFINER` functions pin `search_path = ''`.
- `EXECUTE` is revoked by default and granted from an allowlist that a test
  enforces.
- Financial, event and audit tables are append-only.

**Edge Functions**

- Webhook signatures are verified against the raw request body with a
  constant-time comparison before anything is parsed or stored.
- Functions that act for a user validate the caller's JWT; only then do they
  use the service-role key for the specific function they need.

**Android**

- No service-role key, payment secret or unrestricted Google key in the app.
  The Maps SDK key is restricted to the app's package name and signing
  certificate; Routes and Places web-service calls go through edge functions.
- The stored session (access and refresh tokens) is encrypted with
  AES-256-GCM under a non-exportable Android Keystore key, in a private
  preferences file, instead of the SDK's plain SharedPreferences default
  (`core/network/.../session`). App backups are disabled, so the ciphertext
  never leaves the device; if the key is lost, the stored value is deleted
  and the person signs in again. This has unit tests with a fake cipher; the
  Keystore path itself has not yet run on a device.
- Location permission is requested in context, and collection stops when it is
  not needed (see [ARCHITECTURE.md](docs/ARCHITECTURE.md#34-location)).
- Release builds are minified, and no HTTP body logging is installed.

**Operations**

- Secrets are provided through environment configuration, never committed.
  `.env.example` documents names only.
- CI runs on pull requests without access to production secrets.

## Not yet implemented

Tracked in `PROJECT_STATUS.md`; listed here so nobody assumes otherwise.

- API rate limiting beyond Supabase's defaults (per-user limits on booking
  requests, check-ins and support messages).
- Play Integrity / device attestation.
- Automated retention jobs.
- Dependency vulnerability scanning in CI.
- An incident response runbook.

## Privacy

| Data | Purpose | Minimization |
| --- | --- | --- |
| Passenger pickup and destination | Providing the ride, receipts, disputes | Visible to the assigned driver and permitted staff only |
| Driver position | Dispatch and live tracking | Latest point only; deleted when unavailable; trail only during a ride |
| Driver documents | Verification | Private bucket; readable by the driver and verification staff |
| Phone numbers | Contact between matched driver and passenger | Shared only while a booking is active |
| Payment data | Top-ups | Provider tokens only; no card numbers or CVV are stored |

Retention periods are in [docs/DATABASE.md](docs/DATABASE.md#retention).

## Legal and regulatory review required before launch

This project implements mechanisms. It does not establish that operating them
is lawful in any given market. Before real users or real money are involved,
get qualified advice on at least:

1. **Stored-value wallet.** Holding customer funds may require an e-money or
   money-transmitter licence, safeguarding of funds, or a licensed partner.
   Whether wallet balances must be refundable on request also varies.
2. **Promotional credits.** Expiry, disclosure and unfair-terms rules for
   credits and loyalty schemes; tax treatment of credits and referral rewards.
3. **Payments.** PCI DSS scope (kept minimal by using provider-hosted card
   entry), strong customer authentication, chargeback handling and
   record-keeping duties.
4. **Driver payouts.** Know-your-customer checks, tax reporting, and whether
   drivers are contractors or employees under local law.
5. **Transport regulation.** Taxi and private-hire licensing, fare regulation
   (metered-fare rules may restrict upfront or negotiated fares), insurance and
   vehicle requirements.
6. **Data protection.** Lawful basis and notices for location tracking and
   identity documents, retention limits, data-subject rights, cross-border
   transfers, and a data-protection impact assessment.
7. **Consumer protection.** Price transparency, cancellation fees, receipts,
   complaint handling and accessibility obligations.
8. **Reviews.** Rules against incentivized or fabricated reviews. The reward
   for feedback here never depends on the rating given.
