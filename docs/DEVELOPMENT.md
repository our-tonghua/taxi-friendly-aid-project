# Development guide

## Prerequisites

| Tool | Version | Needed for |
| --- | --- | --- |
| JDK | 17 or newer (21 recommended) | Android build |
| Android Studio | A release that supports AGP 9.3 | Android development |
| Android SDK | Platform 36, Build Tools 36.0.0 | Android build |
| PostgreSQL + PostGIS | 15 or newer, PostGIS 3 | Local database harness |
| Node.js | 22 or newer | Database tests |
| Docker + Supabase CLI | Current | Optional: full local Supabase stack |

## External accounts and keys

Nothing below is needed to run the database tests. Each item is needed from the
phase shown. Names match `.env.example`; real values never go in the repository.

| Service | What to create | Used by | From phase |
| --- | --- | --- | --- |
| Supabase | A project. Copy the URL and anon key; enable the PostGIS and pg_cron extensions; enable the Email and Google auth providers | App, backend | 1 |
| Google Cloud | A project with billing. An **Android key** (Maps SDK for Android, restricted to package + SHA-1) and a **server key** (Routes, Places (New), Geocoding, restricted by API) | Maps, routing | 3 |
| Google OAuth | A consent screen and a **web** client ID; add it to Supabase Auth's Google provider | Google sign-in | 2 |
| Firebase | A project with the Android app registered; download `google-services.json`; create a service account for the FCM HTTP v1 API | Push notifications | 4 |
| Payment provider | A merchant account, API secret and webhook signing secret; register the `payments-webhook` function URL | Wallet top-ups | 6 |
| Google Play Console | Developer account and app signing | Release | 10 |

Where each value goes:

| Value | Location |
| --- | --- |
| `SUPABASE_URL`, `SUPABASE_ANON_KEY`, `MAPS_API_KEY`, `GOOGLE_WEB_CLIENT_ID` | `android/local.properties` (git-ignored), or environment variables in CI |
| `GOOGLE_MAPS_SERVER_KEY`, `FIREBASE_*`, `PAYMENT_*` | Supabase Edge Function secrets (`supabase secrets set`) |
| `SUPABASE_SERVICE_ROLE_KEY` | Injected into Edge Functions by Supabase. Never in the app |
| `google-services.json` | `android/app/` (git-ignored) |

Integrations that need credentials are written against an interface and tested
with fakes. Until someone supplies real keys, none of them has been exercised
against the live service, and `PROJECT_STATUS.md` says so per integration.

## Backend

### Local database

`scripts/db-local.sh` runs a private, throwaway PostgreSQL cluster on
`127.0.0.1:54329`. It never touches an existing PostgreSQL installation and
needs no Docker.

```bash
scripts/db-local.sh test     # rebuild from zero, then run every backend test
scripts/test-report.sh       # same, but print only the summary and failures
scripts/db-local.sh reset    # rebuild only: shim + all migrations
scripts/db-local.sh psql     # SQL shell on the test database
scripts/db-local.sh down     # stop the cluster
```

On Debian or Ubuntu the prerequisites are
`postgresql-16 postgresql-16-postgis-3`. PostGIS must be built for the exact
PostgreSQL minor version installed; if `create extension postgis` fails with an
undefined symbol, upgrade `postgresql-16` to the current minor release.

### Database tests

Tests live in `supabase/tests/*.test.mjs` and use Node's built-in test runner
with the `pg` driver. They run against real PostgreSQL through the same
database roles and JWT claims that PostgREST sets, so RLS and grants behave as
in production. `helpers/db.mjs` provides `asUser`, `asAnon`, `asService` and
the data factories.

`privileges.test.mjs` holds allowlists of everything clients may call or write.
When a migration adds a client-callable function or a writable column, add it
there in the same commit; otherwise the suite fails by design.

### Against a real Supabase stack

With Docker and the Supabase CLI installed:

```bash
supabase start                 # applies supabase/migrations
cd supabase/tests && npm ci
DATABASE_URL=postgresql://postgres:postgres@127.0.0.1:54322/postgres npm test
```

Sign-up and password-reset emails from the local stack are not delivered;
they appear in the local mail catcher (port 54324 by default), where the
8-digit code can be copied into the app. The templates are in
`supabase/templates/` and are wired up in `supabase/config.toml`.

The shim in `supabase/tests/shim/` is only for the Docker-free harness and must
not be applied to a Supabase project. Running the suite against `supabase
start` has not been done yet; the harness is the verified path so far.

### Writing a migration

```bash
supabase migration new <description>      # or create <UTC timestamp>_<description>.sql by hand
scripts/db-local.sh test
```

Rules are in [CONTRIBUTING.md](../CONTRIBUTING.md#database-changes).

## Android

```bash
cd android
./gradlew :app:assembleDebug   # build
./gradlew test                 # JVM unit tests
../scripts/lint-kotlin.sh      # ktlint (add --format to fix)
```

Create `android/local.properties` (git-ignored). Android Studio adds `sdk.dir`;
add the backend coordinates yourself:

```properties
SUPABASE_URL=https://your-project-ref.supabase.co
SUPABASE_ANON_KEY=your-anon-or-publishable-key
# Optional: the OAuth *web* client ID used for Sign in with Google
GOOGLE_WEB_CLIENT_ID=1234567890-abc.apps.googleusercontent.com
```

The app builds without these and shows a "not connected to the service"
screen. It refuses to run against a service-role or `sb_secret_` key. Without
`GOOGLE_WEB_CLIENT_ID` the Google button is hidden and email sign-in works as
usual.

**Build status.** The project builds in CI with the pinned toolchain: unit
tests, a debug APK and Android lint all pass (first run on 2026-12-08). It was
written in an environment that could not download Gradle plugins, so CI was
its first real build. Nobody has built it in Android Studio or run the app on a
device or emulator yet.

The wrapper scripts and `gradle-wrapper.jar` were generated by Gradle 8.14.3
and point at the 9.7.1 distribution, with the distribution checksum pinned. Run
`./gradlew wrapper --gradle-version 9.7.1` once to regenerate them from 9.7.1.

Module layout and dependency rules are in
[ARCHITECTURE.md](ARCHITECTURE.md#32-modules). Detekt is not configured yet;
it needs a real run to tune and is tracked in `PROJECT_STATUS.md`.

## Continuous integration

| Workflow | Runs | Needs secrets |
| --- | --- | --- |
| `.github/workflows/backend.yml` | Rebuilds the database from every migration and runs `supabase/tests` | No |
| `.github/workflows/android.yml` | ktlint; unit tests, debug build and Android lint | No |

Both run on pushes to `main` and on pull requests that touch their files, and
either can be started by hand from the repository's Actions tab (Run workflow).
Both passed on their first run on 2026-12-08. The backend workflow runs the
same script used locally, pinned to PostgreSQL 16 to match PostGIS.

## Toolchain versions

Android versions are declared once in `android/gradle/libs.versions.toml`.

| Component | Version |
| --- | --- |
| Gradle | 9.7.1 |
| Android Gradle plugin | 9.3.2 |
| Kotlin | 2.3.0 |
| KSP | 2.3.4 |
| Hilt | 2.59 |
| Compose BOM | 2025.09.01 |
| compileSdk / targetSdk / minSdk | 36 / 36 / 26 |

**Why these and not the newest of each.** The environment this foundation was
written in could not reach Maven Central or Google's Maven repository, so no
Gradle build could be executed there. Rather than combine the latest release of
every library and hope, the core toolchain mirrors the combination that
Google's *Now in Android* sample was building in CI in November 2026, and it
has since built cleanly in this project's CI. Newer releases exist (AGP 9.5,
Kotlin 2.5, Compose BOM 2026.11). Upgrade through pull requests, so CI proves
each bump with a real build.
`minSdk 26` (Android 8.0) keeps `java.time` available without desugaring.

Android Gradle plugin 9 compiles Kotlin itself, so modules do not apply
`org.jetbrains.kotlin.android`.

## Commit conventions

See [CONTRIBUTING.md](../CONTRIBUTING.md).
