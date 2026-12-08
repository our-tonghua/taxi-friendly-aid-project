# Project status

_Last updated: 2026-12-08 (UTC)_

## Current milestone

**Phase 1 — Foundation: complete**, with one open verification item (the
Android project has not been built with Gradle; see Known issues).

Next: the backend for Phases 2–4 (driver onboarding, location, wallet, fares,
dispatch), which can be fully tested without a device.

## Completed phases

| Phase | Backend | Android |
| --- | --- | --- |
| 1 Foundation | Done and tested | Written; lint and pure-Kotlin tests pass; Gradle build not yet run |

## Implemented

**Design (brief section 22)**

- Architecture, module map, database design, security model, dispatch
  algorithm, wallet and reward accounting, roadmap, external configuration.

**Backend**

- Local test harness: throwaway PostgreSQL with a Supabase shim; no Docker.
- Foundation: PostGIS, private schema, deny-by-default privileges, settings.
- Identity: profiles, roles, permissions; sign-up accepts only passenger or
  driver; staff roles cannot be self-assigned.
- Audit: append-only log; audited role, permission, account-status and
  settings management with guards against self-escalation.

**Android**

- Gradle multi-module project, version catalog, convention plugins.
- `core:common`, `core:model`, `core:designsystem`, `core:datastore`,
  `core:network`, `app`.
- Material 3 theme (light, dark, system) with a user-controlled, persisted
  choice; start screen showing backend connection status.
- Backend configuration guard that refuses a service-role key in the app.

**Tooling**

- ktlint script; GitHub Actions workflows for backend tests and Android build.

## Pending

- Phases 2–10 of the roadmap (see [README.md](README.md#roadmap)).
- Detekt configuration (needs a real build to tune).
- ViewModel and Compose UI tests (need a Gradle build to run).
- Admin dashboard, edge functions.

## Known issues and limits

- **Android build unverified.** No `./gradlew` task has been run: Maven Central
  and Google Maven were unreachable where this was written. Build scripts,
  convention plugins, Hilt wiring and Compose code are untested by a compiler
  for the real toolchain. Details in
  [docs/DEVELOPMENT.md](docs/DEVELOPMENT.md#android).
- **CI has never run.** The repository has not been pushed.
- **Supabase stack not exercised.** Migrations were applied to plain
  PostgreSQL 16 with a shim, not to `supabase start` or a hosted project.
- **No live integration tested.** No Supabase project, Google, Firebase or
  payment credentials were available.
- Toolchain versions are deliberately behind the newest releases; see
  [docs/DEVELOPMENT.md](docs/DEVELOPMENT.md#toolchain-versions).

## Test results

Run on 2026-12-08, from a database rebuilt from zero.

| Suite | How it was run | Result |
| --- | --- | --- |
| Backend integration (`supabase/tests`) | `scripts/db-local.sh test`, PostgreSQL 16.16 + PostGIS 3.4 | 40 passed, 0 failed |
| Pure-Kotlin unit tests (`core:common`, `core:model`, `core:network`) | Standalone Kotlin 2.0.21 compiler + JUnit 4, **not Gradle** | 27 passed, 0 failed |
| ktlint | `scripts/lint-kotlin.sh`, ktlint 1.8.0 | Clean |
| Android Gradle build, Android lint, instrumented tests | — | Not run |

## Latest commit

`docs: document the Android workflow, build status and CI` — see `git log`.

## Next recommended task

1. On a machine with the Android SDK: `cd android && ./gradlew test :app:assembleDebug`
   and fix whatever the first real build reports.
2. Push to GitHub and confirm both workflows pass.
3. Continue with the Phase 2 backend: driver profiles, vehicles, documents and
   the verification workflow.
