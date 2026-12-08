# Changelog

All notable changes to this project are recorded here. The format follows
[Keep a Changelog](https://keepachangelog.com/en/1.1.0/). The project has not
had a versioned release yet.

## [Unreleased]

### Added

- Project brief translated into design documents: architecture, database
  design, security model, development guide and contribution rules.
- Backend foundation: local database harness, deny-by-default privileges,
  profiles, roles and permissions, append-only audit log, audited access
  management, and a privilege allowlist test suite.
- Android foundation: multi-module Gradle project with convention plugins,
  Material 3 design system with light, dark and system themes, persisted theme
  choice, backend configuration guard and connection check, application shell.
- CI workflows for backend tests and the Android build.
- Driver onboarding: profiles, vehicles, documents in a private bucket, staff
  verification, re-verification when identifying details change.
- Driver availability and location with server-enforced collection rules, and
  an anonymous nearby-drivers query.
- Notifications inbox and push outbox.
- Wallet: double-entry ledger, fund reservation, idempotent payment-provider
  events (top-up, refund, chargeback), audited manual adjustments.
- Rewards: campaigns, idempotent grants, sign-up and daily check-in streak
  rewards, ride and referral rewards, FIFO redemption and expiry.
- Fares: configurable rules and surcharges, server-created estimates with a
  full breakdown and honest route labels.
- Bookings and dispatch: enforced state machine, immutable event log,
  idempotent requests, ranked offers, atomic acceptance, decline cooldown,
  expiry and re-dispatch.
- Ride lifecycle: arrival check, start, completion with settlement,
  cancellation fees, destination change, ride trail, receipts.
- API and deployment documentation.
- Manual "Run workflow" trigger for both CI workflows.
