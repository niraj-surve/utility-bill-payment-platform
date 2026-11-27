# Utility Bill Payment Platform

One place to find, pay and track utility bills (electricity, water, broadband), plus a back office
where billers and platform staff collect, settle, reconcile and audit every payment. The core
engineering goal is moving money reliably across systems that fail independently.

> **Simulation boundary.** No real money moves, no real biller is contacted and no card data
> touches the system. Billers are simulated by the mock biller network in `mock-billers/`, and
> payments go through Razorpay in **test mode** (INR) on Razorpay's hosted checkout. Biller and
> gateway access sit behind adapter interfaces (`BillerClient`, `GatewayClient`) so real providers
> could replace the mocks.

## Repository layout

| Path | What it holds |
| --- | --- |
| `backend/` | The platform: one Spring Boot modular monolith (Java 25, Spring Boot 4.1.2) that runs as `api` or `worker`. One package per module under `com.billpay`. |
| `mock-billers/` | A small Spring Boot app simulating three billers, with failure injection. Test support only. |
| `web/` | Angular 22 workspace: `portal` (consumers), `console` (back office), `ui` and `api-client` libraries. |
| `api/openapi.yaml` | The REST contract; the Angular API client is generated from it. |
| `infra/` | Docker Compose: PostgreSQL, Redis, Kafka and Mailpit, plus the apps behind the `apps` profile. |
| `docs/` | Requirements, architecture, decisions, database, API, security, UI/UX and product specs (PDF), and `IMPLEMENTATION-NOTES.md` for where the code differs from them. |
| `.github/workflows/` | CI: builds and tests the back end and the Angular apps on every push. |

## Back-end modules

Calls go down the layers only; anything sideways or upward travels as an event. A test
(`ModularityTests`) fails the build if a module breaks this rule.

| Layer | Modules |
| --- | --- |
| Entry | `portal`, `ops` |
| Orchestration | `payments`, `reconciliation`, `disputes` |
| Domain | `billing`, `ledger`, `notifications` |
| Adapters | `billers`, `gateway` |
| Foundation | `identity`, `scheduler`, `audit`, `shared` |

## Prerequisites

- Java 25 (Temurin) — Maven itself comes through the wrapper (`./mvnw`)
- Node.js 24 and npm
- Docker Desktop (for PostgreSQL, Redis and Kafka)

## Getting started

```bash
cp .env.example .env                                         # then set local values
infra/scripts/generate-jwt-keys.sh                           # token signing keys (once)
infra/scripts/generate-data-keys.sh                          # field encryption keys (once)
docker compose -f infra/docker-compose.yml --env-file .env up -d   # start infrastructure
./mvnw verify                                                # build and test the back end
cd web && npm ci && npm run build:all                        # build the Angular apps
```

Run the apps locally (each in its own terminal):

```bash
./mvnw -pl backend spring-boot:run -Dspring-boot.run.profiles=api      # API on :8080
./mvnw -pl backend spring-boot:run -Dspring-boot.run.profiles=worker   # outbox, consumers, jobs
./mvnw -pl mock-billers spring-boot:run -Dspring-boot.run.profiles=demo # mock billers on :9090
cd web && npm run start:portal                                         # portal on :4200
cd web && npm run start:console                                        # console on :4201
```

### Everything in Docker

One command builds and starts the whole platform (the first build takes several minutes):

```bash
docker compose -f infra/docker-compose.yml --env-file .env --profile apps up -d --build
```

| What | Where |
| --- | --- |
| Customer portal | http://localhost:4200 |
| Back-office console | http://localhost:4201 |
| Emails (Mailpit) | http://localhost:8025 |
| Mock billers | http://localhost:9090 |

nginx serves each Angular app and forwards `/api` to the `api` container, so the API itself is
not published on a host port and does not clash with a back end you run from your IDE on 8080.
With no `RAZORPAY_KEY_ID` in `.env`, payments use the built-in gateway simulator.

## Status

All seven phases of the delivery plan are built: accounts and sign-in with lockout and rate
limits; bill fetch from three mock billers; payments through Razorpay test mode (or the
simulator) with a 9-state machine, a double-entry ledger, outbox events and retried biller jobs;
receipts; refunds with four-eyes approval; email notifications and reminders; disputes;
nightly reconciliation; the back-office console and biller portal; an append-only audit trail;
and Docker images for every app. See `docs/IMPLEMENTATION-NOTES.md` for what differs from the
specs and what is left.
