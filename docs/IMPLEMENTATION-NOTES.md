# Implementation notes

The PDFs in this folder are the specification. This page lists where the code deliberately
differs from them, or fills in something they leave open. When a PDF is next revised, fold these
in and delete the line here.

## API Specification

| Topic | Spec says | Code does | Why |
| --- | --- | --- | --- |
| Error catalogue | — | Adds `EMAIL_ALREADY_REGISTERED` (409), `ACCOUNT_ALREADY_LINKED` (409), `GATEWAY_UNAVAILABLE` (503), `RECEIPT_NOT_READY` (409) and `STATE_CONFLICT` (409). The full list is `backend/src/main/java/com/billpay/shared/ErrorCode.java`. | Each is a case a client must handle differently from the existing codes. |
| `PATCH /me` | Accepts `name`, `phone`, `locale`. | Accepts `phone` and `locale` only. | The Database Design's `app_user` table has no `name` column. Add the column first if a display name is wanted. |
| Dispute comment `visibility` | `CUSTOMER` or `INTERNAL`. | Request: `INTERNAL` keeps it staff-only; anything else (including `CUSTOMER`) is shared. Stored and returned as `SHARED` or `INTERNAL`. | A comment is shared with the customer *and* the biller, so `SHARED` names it better. `CUSTOMER` is still accepted. |
| Dev-only endpoint | — | `POST /api/v1/dev/gateway/orders/{id}/pay` sends a signed simulated webhook. Exists only when no `RAZORPAY_KEY_ID` is set. | Lets the whole pay flow run with no Razorpay account. |

## Database Design

| Topic | Spec says | Code does | Why |
| --- | --- | --- | --- |
| `biller.base_url` | A column on `biller`. | Lives in configuration (`billpay.billers.connections.<CODE>.base-url`) together with the API key and timeouts. | The address differs between a laptop, Docker and CI; the database row would have to change per environment. |
| `refund.status` | — | Adds `REJECTED` (migration V13). | A supervisor can turn down a refund awaiting second approval. |
| Extra tables | — | `ops.dead_letter` (V14) holds events that landed on a `.dlt` topic, for the console's dead-letter screen. | Operators need to see and replay them without Kafka tools. |

## Payments

- **`payment.failed`** moves the payment from `INITIATED` to `FAILED` (transition 2), as the spec
  says. Razorpay's checkout lets a customer retry on the same order, so an `order.paid` can arrive
  after that. The webhook is recorded with outcome `PAID_AFTER_FAILED` and logged as an error, and
  the nightly reconciliation reports it as `MISSING_LEDGER_ENTRY` ("the gateway captured this
  payment but it is FAILED"). The state machine has no way out of `FAILED`, so an operator refunds
  it in the Razorpay dashboard and resolves the reconciliation item. No money is lost, but it is a
  manual step; an automatic refund here would be a sensible next improvement.
- Values the spec leaves open: the biller circuit breaker opens at 50 % failures over 10 calls and
  retries after 30 s; at most 20 calls run against one biller at a time; refresh is limited to 5
  per account per minute; consumer numbers are 4–30 letters or digits.

## Delivery plan

- The database job runner (`scheduler` module) was built in phase 2 rather than later, because
  the biller payment and status-check retries in phase 2 already need it.
- The `api` and `worker` modes share one image. In Compose the worker starts only after the api
  is healthy, because the api runs the Flyway migrations.
- Not built: Angular i18n extraction (all text is English in templates), unlinking a biller
  account, and k6 load tests.

## Web security headers

The nginx images send a strict Content-Security-Policy (`script-src 'self'` plus Razorpay's
checkout). For that to hold, Angular's critical-CSS inlining is turned off in production builds,
because it adds an inline script to `index.html`.
