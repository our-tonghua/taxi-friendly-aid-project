# Backend API

Clients talk to Supabase: Auth for sessions, PostgREST for tables and functions
(`POST /rest/v1/rpc/<function>`), Realtime for live rows, Storage for files.
This document lists what exists today. Edge Functions are not implemented yet;
the `service_*` functions they will call are.

## Conventions

- **Identity** comes from the session JWT. No function accepts "act as this
  user" as a parameter, except `service_*` functions, which only the
  service-role key can call.
- **Money** is an integer in minor units (cents) with a currency code.
- **Errors** arrive as PostgREST error objects. Switch on `message`:

| SQLSTATE (`code`) | Meaning | `message` |
| --- | --- | --- |
| `P0001` | A business rule refused the request | A stable snake_case code, listed per function below; `details` may add context |
| `42501` | Not signed in, or not permitted | `not_authenticated`, `permission_denied`, or PostgreSQL's own privilege message |
| `23xxx` | A constraint rejected the data (direct table writes) | PostgreSQL's message |

- **Retries.** `request_booking` takes a `client_request_id`; staff money
  functions take an idempotency key. Other state-changing functions are safe to
  repeat: a second call either returns the same result or fails with
  `invalid_booking_state`.

## Tables clients read directly

Row-level security limits every query to the caller's own rows (staff see more
according to their permissions).

| Table | A user sees | Realtime |
| --- | --- | --- |
| `profiles`, `user_roles` | Own row(s) | |
| `driver_profiles`, `vehicles`, `driver_documents`, `driver_status` | Own | |
| `driver_locations` | Own; the assigned driver's row while the caller's booking is active | Yes |
| `fare_rules`, `fare_surcharges` | Active pricing | |
| `fare_estimates` | Own | |
| `bookings`, `booking_events`, `ride_tracking` | Bookings where the caller is passenger or assigned driver | `bookings` |
| `booking_offers` | Offers made to the caller | Yes |
| `wallet_accounts`, `wallet_ledger_entries`, `wallet_transactions`, `wallet_holds` | Own accounts and their entries | |
| `payment_intents`, `payment_methods` | Own | |
| `reward_campaigns` | Active campaigns | |
| `reward_grants`, `user_streaks`, `referral_codes`, `referrals` | Own | |
| `notifications` | Own | Yes |

## Tables clients write directly

| Table | Operation | Columns |
| --- | --- | --- |
| `profiles` | update own | `full_name`, `phone`, `avatar_path`, `locale` |
| `driver_profiles` | update own | `license_number`, `license_country`, `license_expires_on` |
| `vehicles` | insert, update own | descriptive fields, `is_active` |
| `driver_documents` | insert own (path must start with the caller's id), delete own unapproved | `document_type`, `storage_path`, `expires_on` |
| `notifications` | update own | `read_at` |
| `payment_methods` | delete own | |

Staff with the named permission also write `fare_rules` and `fare_surcharges`
(`pricing.manage`) and `reward_campaigns` (`rewards.manage`); every change is
audited by trigger.

## Functions

### Account and notifications

| Function | Returns | Errors |
| --- | --- | --- |
| `become_driver()` | — | `account_not_active` |
| `register_device_token(p_token)` | — | `account_not_active` |
| `unregister_device_token(p_token)` | — | |

### Driver onboarding and availability

| Function | Returns | Errors |
| --- | --- | --- |
| `driver_onboarding_status()` | `verification_status`, `missing[]`, `review_note` | |
| `driver_submit_for_review()` | — | `not_a_driver`, `invalid_verification_status`, `requirements_missing` (details list what) |
| `driver_set_availability(p_available)` | — | `not_a_driver`, `account_not_active`, `driver_not_verified`, `license_expired`, `no_active_vehicle`, `ride_in_progress` |
| `driver_update_location(p_latitude, p_longitude, p_heading_deg?, p_speed_mps?, p_accuracy_m?)` | `true` if stored, `false` if throttled | `invalid_coordinates`, `location_not_expected`, `account_not_active` |
| `nearby_drivers(p_latitude, p_longitude, p_radius_m?)` | Coarse `latitude`, `longitude`, `heading_deg`, `category`; no identities | `invalid_coordinates`, `account_not_active` |

### Booking (passenger)

| Function | Returns | Errors |
| --- | --- | --- |
| `request_booking(p_fare_estimate_id, p_client_request_id, p_proposed_fare?, p_use_reward_credits?)` | The booking row | `not_a_passenger`, `email_not_verified`, `estimate_not_found`, `estimate_expired`, `estimate_already_used`, `active_booking_exists`, `proposed_fare_out_of_range`, `insufficient_funds`, `wallet_frozen` |
| `cancel_booking(p_booking_id, p_reason?)` | The booking row (with any `cancellation_fee`) | `booking_not_found`, `invalid_booking_state` |
| `change_destination(p_booking_id, p_fare_estimate_id)` | The booking row | `booking_not_found`, `invalid_booking_state`, `estimate_*`, `estimate_mismatch`, `insufficient_funds` |
| `booking_parties(p_booking_id)` | JSON contact cards for passenger and driver; phone only while active | `booking_not_found` |
| `booking_receipt(p_booking_id)` | JSON receipt with fare and payment breakdown | `booking_not_found`, `receipt_not_available` |

Fare estimates are created by the `estimate-fare` edge function (pending),
which calls `service_create_fare_estimates`.

### Dispatch and ride (driver)

| Function | Returns | Errors |
| --- | --- | --- |
| `my_pending_offers()` | Trip details per open offer, including `estimated_fare`, `proposed_fare`, `agreed_fare` | |
| `accept_booking_offer(p_offer_id)` | One of `accepted`, `booking_already_taken`, `booking_cancelled`, `booking_expired`, `offer_expired`, `driver_not_eligible` | `offer_not_found` |
| `decline_booking_offer(p_offer_id)` | — | `offer_not_found` |
| `driver_arrived(p_booking_id)` | — | `booking_not_found`, `invalid_booking_state`, `too_far_from_pickup` |
| `start_ride(p_booking_id)` | — | `booking_not_found`, `invalid_booking_state` |
| `complete_ride(p_booking_id)` | The booking row with `final_fare` and `payment_breakdown` | `booking_not_found`, `invalid_booking_state` |
| `driver_cancel_booking(p_booking_id, p_reason)` | — | `booking_not_found`, `invalid_booking_state`, `reason_required` |

`accept_booking_offer` returns its outcome as a value because losing the race
to another driver is an expected result, not an error.

### Rewards

| Function | Returns | Errors |
| --- | --- | --- |
| `reward_daily_checkin()` | `granted`, `current_streak`, `already_checked_in` | `account_not_active` |
| `my_referral_code()` | An 8-character code | `account_not_active` |
| `redeem_referral_code(p_code)` | — | `referral_code_not_found`, `cannot_refer_yourself`, `referral_already_recorded`, `referral_too_late` |

### Staff

Each requires the permission shown and a reason of at least five characters
where a `p_reason` or `p_note` parameter exists; each writes an audit row.

| Function | Permission |
| --- | --- |
| `admin_grant_role`, `admin_revoke_role`, `admin_set_user_permission` | `permissions.manage` (admin role for admin-level changes) |
| `admin_set_account_status` | `users.suspend` |
| `admin_list_settings`, `admin_update_setting` | `settings.manage` |
| `admin_review_driver_document`, `admin_review_driver` | `drivers.verify` |
| `admin_adjust_wallet` | `wallet.adjust` |
| `admin_grant_reward` | `rewards.manage` |
| `admin_cancel_booking` | `bookings.manage` |

### Service role only (Edge Functions)

| Function | Purpose |
| --- | --- |
| `service_bootstrap_admin(p_user_id)` | Creates the first administrator; refuses once one exists |
| `service_create_fare_estimates(p_passenger_id, p_category, p_pickup, p_dropoff, p_routes)` | Prices route options and stores estimates |
| `service_create_payment_intent(p_user_id, p_provider, p_provider_reference, p_amount, p_currency)` | Records a top-up created at the provider |
| `service_record_payment_event(p_provider, p_event_id, p_event_type, p_provider_reference, p_amount?, p_currency?, p_payload?)` | Applies a verified webhook exactly once; returns `applied`, `duplicate`, `ignored:<reason>` or `rejected:<reason>` |
| `service_claim_pending_pushes(p_limit?)`, `service_complete_push(p_notification_id, p_delivered, p_invalid_tokens?)` | Push outbox for FCM |

Neutral payment event types: `payment.succeeded`, `payment.failed`,
`payment.canceled`, `refund.succeeded`, `dispute.opened`.

## Notification types

`data` carries the ids needed to open the right screen. The app renders the
text from its own string resources.

`driver.document_reviewed`, `driver.verification_approved`,
`driver.verification_rejected`, `driver.verification_suspended`,
`dispatch.offer`, `dispatch.offer_closed`, `booking.accepted`,
`booking.driver_arrived`, `booking.started`, `booking.completed`,
`booking.expired`, `booking.driver_unassigned`, `booking.destination_changed`,
`booking.cancelled_by_passenger`, `booking.cancelled_by_staff`,
`wallet.topup_succeeded`, `wallet.topup_failed`, `reward.granted`.
