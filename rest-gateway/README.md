# REST Gateway

A Spring Boot service that puts a JSON/HTTP API in front of the replicated
auction cluster. Clients that don't speak gRPC (browsers, scripts, curl) get a
conventional REST interface; behind it, the gateway calls the same gRPC
front-end as the original Java client, so all replication, total ordering and
leader election still happen in the cluster.

Added after the original coursework as a personal extension of the project.

## What it adds

- REST endpoints with request validation and RFC 7807 problem-detail errors
  (400 bad input, 404 unknown item or seller, 409 refused close, 503 cluster unreachable)
- A deadline on every call, so a cluster that hangs can't tie up the gateway
- An audit log of every state-changing call (Spring Data JPA; H2 file database
  by default, PostgreSQL via standard `SPRING_DATASOURCE_*` env vars)
- OpenAPI documentation with Swagger UI at `/swagger-ui.html`
- Spring Boot Actuator health at `/actuator/health`
- Unit tests for the service layer, web-slice tests for the HTTP contract, and tests of the
  gRPC client against a server that fails or hangs

## API

| Method + path | What it does |
|---------------|--------------|
| `POST /api/users` | Register a user `{"email": "..."}` -> `{"userId": n}` |
| `GET /api/items` | List open auctions |
| `GET /api/items/{id}` | One item, or 404 |
| `POST /api/items` | Create an auction `{"userId", "name", "description", "reservePrice"}` |
| `POST /api/items/{id}/bids` | Place a bid `{"userId", "price"}` -> `{"accepted": true/false}` |
| `POST /api/items/{id}/close` | Close (seller only) -> winner and price, or 409 |
| `GET /api/audit` | The 50 most recent state-changing calls. Needs the audit key |

## Running

Start the auction cluster first (see [replicated-auction](../replicated-auction/)),
then:

```bash
mvn spring-boot:run
```

The gateway listens on `http://localhost:8080` and expects the cluster's gRPC
front-end on `localhost:50055` (configurable via `auction.grpc.*` in
`application.yml`). Try it:

```bash
curl -X POST localhost:8080/api/users -H "Content-Type: application/json" \
     -d '{"email": "alice@example.com"}'
curl localhost:8080/api/items
```

The audit log holds email addresses, so it stays closed until you set a key with
`AUCTION_AUDIT_KEY` and send the same one as `X-Audit-Key`:

```bash
AUCTION_AUDIT_KEY=choose-a-key mvn spring-boot:run
curl localhost:8080/api/audit -H "X-Audit-Key: choose-a-key"
```

Or use the interactive Swagger UI at `http://localhost:8080/swagger-ui.html`.

## Design notes

The service layer depends on an `AuctionBackend` interface; the gRPC client is
one adapter behind it (`gateway.grpc`). That keeps transport details in one
place, makes the service unit-testable without a running cluster, and mirrors
how gateways wrap legacy or internal protocols in practice.
