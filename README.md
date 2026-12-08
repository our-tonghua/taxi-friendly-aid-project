# Taxi Friendly Aid

A taxi-booking and ride-hailing platform: an Android app for passengers and
drivers, a Supabase (PostgreSQL) backend that owns every correctness-critical
rule, and a web dashboard for administrators and support staff.

> **Status:** early development. The backend core (accounts, driver
> verification, wallet ledger, rewards, fares, dispatch, ride lifecycle) is
> implemented and covered by integration tests. The Android app is a foundation
> only: it builds and passes its unit tests and lint in CI, but has no feature
> screens yet. Edge functions and the admin dashboard do not exist. See [PROJECT_STATUS.md](PROJECT_STATUS.md) for what
> has actually been tested. Nothing here has been security-audited or
> load-tested; do not deploy it to real users.

## What it does

| Passengers | Drivers | Admins and support |
| --- | --- | --- |
| Discover nearby taxis and request a ride | Register and pass document verification | Verify drivers and their documents |
| See route options and a fare breakdown before booking | Go available or unavailable | Monitor rides, wallets and refunds |
| Propose a fare | Receive, accept or decline nearby requests | Configure pricing and reward campaigns |
| Track the assigned driver live | Navigate to pickup and destination | Handle support tickets and disputes |
| Pay from a wallet and earn reward credits | Review earnings and ratings | Suspend abusive accounts, with an audit trail |

## Repository layout

```
android/     Android app (Kotlin, Jetpack Compose, Hilt) — multi-module Gradle build
supabase/    Database migrations, edge functions and backend tests
docs/        Architecture, database, API, development and deployment guides
scripts/     Local tooling (throwaway database, linting)
```

The admin dashboard (`admin/`, Next.js and TypeScript) arrives in Phase 9.

## Design in one paragraph

The Android client is treated as untrusted. Dispatch, fares, wallet balances
and rewards are decided in PostgreSQL: clients call a small set of
`SECURITY DEFINER` functions, every table has row-level security, and money
moves only through a double-entry ledger. Two drivers cannot win the same ride
because acceptance takes a row lock on the booking inside one transaction.
[docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) explains the reasoning.

## Getting started

| I want to… | Read |
| --- | --- |
| Set up the project and run the tests | [docs/DEVELOPMENT.md](docs/DEVELOPMENT.md) |
| Understand the architecture and module map | [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) |
| Understand the schema, RLS and ledger | [docs/DATABASE.md](docs/DATABASE.md) |
| Call the backend | [docs/API.md](docs/API.md) |
| Deploy | [docs/DEPLOYMENT.md](docs/DEPLOYMENT.md) |
| Report a vulnerability or review the threat model | [SECURITY.md](SECURITY.md) |
| Contribute | [CONTRIBUTING.md](CONTRIBUTING.md) |

Quick check that the backend works on your machine (needs PostgreSQL 15+ with
PostGIS, and Node 22+):

```bash
scripts/db-local.sh test
```

## Roadmap

| Phase | Scope |
| --- | --- |
| 1 | Foundation: project setup, architecture, design system, Supabase connection, database foundation |
| 2 | Authentication and profiles: registration, login, roles, driver verification |
| 3 | Maps and location: permissions, Google Maps, address search, nearby drivers, route alternatives |
| 4 | Booking and dispatch: fare calculation, booking creation, atomic acceptance, decline cooldown |
| 5 | Ride management: navigation, tracking, start, completion, cancellation, receipts |
| 6 | Wallet and payments: ledger, top-ups, payment provider integration, refunds |
| 7 | Rewards: activity tracking, daily streaks, referrals, campaigns, anti-abuse |
| 8 | History and support: booking history, contracts, reviews, tickets, FAQ |
| 9 | Administration: dashboard, verification queue, financial monitoring, analytics, permissions |
| 10 | Quality and release: coverage of critical logic, security review, performance, accessibility |

Backend work for a phase may land before its Android screens, because the
database rules can be tested independently. `PROJECT_STATUS.md` tracks both.

## Before any commercial launch

Holding customer funds in a stored-value wallet, issuing promotional credits,
processing card payments, tracking location and onboarding drivers are all
regulated activities in most jurisdictions. The legal and licensing questions
that must be answered first are listed in
[SECURITY.md](SECURITY.md#legal-and-regulatory-review-required-before-launch).

## License

No license has been chosen yet. Until one is added, all rights are reserved.
