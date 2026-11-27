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
| `infra/` | Docker Compose for PostgreSQL, Redis and Kafka (the apps are added as they are built). |
| `docs/` | Requirements, architecture, decisions, database, API, security, UI/UX and product specs (PDF). |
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

Run the apps locally:

```bash
./mvnw -pl backend spring-boot:run -Dspring-boot.run.profiles=api   # API on :8080
./mvnw -pl mock-billers spring-boot:run                             # mock billers on :9090
cd web && npm run start:portal                                      # portal on :4200
```

## Status

Phase 1 (Foundation) is in progress: project skeleton, CI and local infrastructure are in place,
the database is versioned by Flyway, and customers can register, sign in, refresh tokens and sign out.
