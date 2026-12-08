# Deployment

> Nothing here has been executed against a real Supabase project, Google Cloud
> project or Play Console yet. The database steps mirror what the local harness
> does and are the best-verified part; treat the rest as a checklist to
> validate on a staging project first. Read
> [SECURITY.md](../SECURITY.md#legal-and-regulatory-review-required-before-launch)
> before taking real users or real money.

## Environments

Use separate Supabase projects for staging and production. Never point a debug
build at production. Each environment has its own keys; none are shared.

## 1. Backend

### Create and link the project

```bash
supabase login
supabase link --project-ref <project-ref>
```

In the dashboard:

1. **Database → Extensions:** enable `postgis` and `pg_cron`. The migrations
   create both if they are available, but enabling them first surfaces plan or
   permission problems early.
2. **Authentication → Providers:** enable Email with *Confirm email* on, and
   Google with the web client ID and secret. In Google Cloud, create two OAuth
   clients: a *Web application* client (its ID goes into Supabase and into the
   app as `GOOGLE_WEB_CLIENT_ID`) and an *Android* client for the package
   `com.taxifriendlyaid.app` with the SHA-1 of each signing certificate
   (debug, upload, and Play app signing). Without the Android client the
   account picker returns no token. Leave Supabase's nonce check on; the app
   sends a nonce. The button is text-only until the official Google "G" mark
   from Google's branding guidelines is added.
3. **Authentication → URL configuration:** add the app's redirect
   `taxifriendlyaid://auth-callback`.
4. **Authentication → Emails → SMTP settings:** connect a custom SMTP
   provider before anyone outside the team signs up. Supabase's built-in
   sender is for testing: it delivers only to members of the organization
   that owns the project, at a low hourly rate.
5. **Email codes:** the app confirms addresses and resets passwords with
   emailed codes, so it cannot complete either flow with Supabase's default
   templates, which contain only links. `supabase config push` applies the
   `[auth.email]` settings from `supabase/config.toml`: 8-digit codes valid for
   15 minutes, one email per address per minute, and the templates in
   `supabase/templates/`. Review the diff it prints before confirming. To set
   them by hand instead, paste the two templates into **Authentication →
   Email Templates** (*Confirm signup* and *Reset password*) and set the code
   length and expiry under the Email provider.

### Apply migrations

```bash
supabase db push            # applies supabase/migrations in order
```

Migrations are forward-only. Take a backup (or confirm point-in-time recovery)
before applying to production, and apply to staging first.

After the first push, confirm:

```sql
select jobname, schedule from cron.job;           -- tfa-dispatch-tick, tfa-reward-expiry
select count(*) from private.ledger_discrepancies();   -- must be 0, now and always
```

If `cron.job` is empty, pg_cron was not available when the scheduled-jobs
migration ran: enable it and run the two `cron.schedule` calls from that
migration by hand. Without the dispatch tick, offers and searches never time
out.

### First administrator

There is no admin to appoint the first admin. After that person has signed up
and confirmed their email, run once in the SQL editor:

```sql
select public.service_bootstrap_admin('<their auth user id>');
```

It refuses to run again once any administrator exists.

### Required configuration before the first ride

Nothing is seeded that would be a business decision. An administrator must:

| What | How | Without it |
| --- | --- | --- |
| Currency and time zone | `admin_update_setting('platform.currency' / 'platform.timezone', …)` **before any wallet exists** | Wallets are created in USD; time-of-day pricing and daily streaks use UTC |
| Pricing | Insert a `fare_rules` row per vehicle category (and optional `fare_surcharges`) | Estimates fail with `no_fare_rule` |
| Commission, buffers, timeouts | Review `admin_list_settings()` | Defaults apply (15% commission, 20% reservation buffer, 20 s offers, 10 min decline cooldown) |
| Reward campaigns | Insert `reward_campaigns` rows | No credits are issued |

Changing `platform.currency` after wallets exist is not supported.

### Edge Functions

Not implemented yet (see `PROJECT_STATUS.md`). When they are:

```bash
supabase secrets set GOOGLE_MAPS_SERVER_KEY=… PAYMENT_PROVIDER=… PAYMENT_SECRET_KEY=… \
  PAYMENT_WEBHOOK_SECRET=… FIREBASE_PROJECT_ID=… FIREBASE_SERVICE_ACCOUNT_JSON=…
supabase functions deploy
```

Register the `payments-webhook` URL with the payment provider and send a test
event; `payment_events` should gain one row with outcome `rejected:unknown_payment`.

## 2. Android

1. Provide `SUPABASE_URL`, `SUPABASE_ANON_KEY`, `MAPS_API_KEY` and
   `GOOGLE_WEB_CLIENT_ID` to the release build as environment variables or
   CI secrets. The build refuses a service-role key.
2. Confirm `applicationId` (`com.taxifriendlyaid.app`) before the first upload;
   it cannot change afterwards.
3. Create an upload keystore outside the repository and configure signing from
   CI secrets. Enrol in Play App Signing.
4. `./gradlew :app:bundleRelease`, then test the minified bundle on a device
   before uploading.
5. Complete the Play Console data-safety form: location (precise, while in
   use; background for drivers on a ride), personal info, financial info,
   photos and files (driver documents).

Release signing configuration and the release workflow are not in the
repository yet.

## 3. After every deployment

- Run the backend suite against staging: `cd supabase/tests && DATABASE_URL=… npm test`.
  The tests create their own users and never delete, so use staging only.
- Check `private.ledger_discrepancies()` returns no rows.
- Request, accept and complete one ride end to end on a device.

## Rollback

- **Database:** fix forward with a new migration. Restore from backup only for
  data loss; a restore also rolls back the ledger.
- **Android:** halt the staged rollout in Play Console and ship a fixed build.
- **Edge Functions:** redeploy the previous revision.
