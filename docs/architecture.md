# Architecture

## Block diagram

```mermaid
flowchart TB
    browser["Browser: React SPA"]
    vite["Vite dev server (local dev only)<br/>serves the SPA, proxies /api"]

    subgraph app["Spring Boot application (one JVM, one container)"]
        sec["Spring Security filter chain<br/>(session, CSRF, role rules)"]
        fc["DispatcherServlet (Front Controller)"]
        ctrl["Controller layer"]
        svc["Service layer<br/>(rules, @Transactional)"]
        repo["Repository layer (JDBC)"]
        gw["NotificationGateway<br/>(timeout, retry, fallback)"]
        mock["Mock notification service<br/>POST /mock/notifications"]
        agent["AI agents (Spring AI)<br/>chat assistant, return-due job"]
        sec --> fc --> ctrl --> svc --> repo
        svc -->|after commit| gw
        ctrl --> agent -->|tools| svc
        agent -->|reminders| gw
    end

    db[("PostgreSQL")]
    redis[("Redis<br/>open-slots cache")]
    gemini[("Gemini API")]

    browser -->|dev: HTML / JS + /api| vite
    vite -->|/api/*| sec
    browser -->|Docker: SPA + /api on :8080| sec
    repo -->|SQL over JDBC| db
    svc -->|"@Cacheable / @CacheEvict"| redis
    gw -->|HTTP POST, JSON DTO| mock
    agent -->|HTTPS, API key| gemini
```

In local development the Vite dev server serves the SPA and proxies `/api`. In the
Docker image the built SPA is bundled into the jar, so Spring Boot serves the
page and the API from one origin on port 8080. Either way the browser sends the
session cookie without any CORS setup. Spring Security runs before the
DispatcherServlet: it checks the CSRF token on every state-changing request,
loads the session, and rejects a request whose role does not match the URL
before any controller runs.

The mock notification service runs in the same JVM, but the application only
reaches it over HTTP through `NotificationGateway`, exactly as it would reach a
real external messaging system.

## Layers

| Layer | Package | Responsibility |
| --- | --- | --- |
| Client | `frontend/` | React pages; calls the API with `fetch` |
| Security | `config` | Session login (BCrypt), CSRF, URL role rules, JSON 401/403 |
| Front Controller | *(Spring)* | `DispatcherServlet` receives every request and routes it to a handler |
| Controller | `controller` | HTTP mapping, parameter binding, input validation, SPA deep-link forwards |
| Service | `service` | Business rules, transaction boundaries, commit-then-notify, the booking metric |
| Repository | `repository` | Parameterized SQL over `NamedParameterJdbcTemplate`, including row locks |
| Notification boundary | `notification` | `NotificationGateway`, the app's only way to reach the notification service |
| Mock external service | `notification.mock` | Stand-in messaging system behind `POST /mock/notifications` |
| AI agents | `agent` | Gemini-driven chat and the scheduled return-due job; tools call the services, never SQL (see [ai-agents.md](ai-agents.md)) |
| Cache | Redis | Open-slots listing only (Spring Cache); never consulted when booking |
| Database | PostgreSQL | Tables, constraints, and the double-booking backstop |

DTOs (`dto`) cross the wire, including `NotificationRequest` on the notification
boundary; `model` holds the session principal and the small records read under a
lock; `config` holds security, the cache setup, and the global exception handler. See
[request-flow.md](request-flow.md) for a request traced through the layers.

## Distribution boundary

```mermaid
flowchart LR
    client["Client<br/>(browser SPA)"]
    sched["Appointment Scheduler<br/>(Spring Boot app)"]
    notify["Notification Service<br/>(mock, POST /mock/notifications)"]
    client -->|"REST: book / cancel"| sched
    sched -->|"HTTP POST NotificationRequest<br/>after the transaction commits"| notify
```

### Coarse-grained interface

The scheduler sends one request per notification, and that request carries a
complete `NotificationRequest`:

```json
{"recipient": "customer@example.com", "type": "BOOKING_CONFIRMED",
 "message": "Your rental of Pressure Washer 3000 PSI (CLN-PW-004) starting 2027-09-06T16:00Z is confirmed.",
 "idempotencyKey": "appointment-34-BOOKING_CONFIRMED"}
```

Every remote call costs a network round trip and can fail on its own. A
fine-grained interface (set the recipient, set the message, then send) would
multiply the round trips and leave half-built notifications behind when one call
in the middle fails. One self-contained DTO means one call with one outcome.
`NotificationGateway` is the Gateway: the service layer calls a plain Java
method, `send(NotificationRequest)`, and never sees HTTP. Swapping the mock for
a real channel (a webhook or SMTP) would change only the gateway's internals or
its base URL, not the callers.

### Timeout, retry, and fallback

| Mechanism | Setting | Where |
| --- | --- | --- |
| Timeout | 1 s to connect, 1 s to read | `spring.http.client.*` in `application.yml` |
| Retry | 3 attempts, 200 ms then 400 ms backoff; I/O errors and 5xx are retried, a 4xx is not | `NotificationGateway.send` |
| Fallback | Log WARN per failed attempt and ERROR with the idempotency key, then return normally | `NotificationGateway.send` |

`send` never throws, so a booking succeeds whether the notifier is slow, down, or
rejecting requests. Measured against the Docker image: with the notifier down
(connection refused) a booking took 0.8 s; with a notifier that hangs, it took
3.75 s (three 1 s read timeouts plus backoff), and still returned 201.

### Commit first, then notify

`BookingTransaction.book` and `BookingTransaction.cancel` each run in their own
transaction. `BookingService` calls one, and only after it returns, which means
the transaction has committed, does it call the gateway:

```java
public AppointmentDto book(long customerId, long slotId) {
    AppointmentDto booked = timedBooking(customerId, slotId);   // transaction committed here
    notifications.send(notice(booked, "BOOKING_CONFIRMED", "is confirmed"));
    return booked;
}
```

This ordering means a customer is never told about a booking that later rolled
back, the slot's row lock and database connection are never held while waiting
on the network, and a notification failure cannot undo a booking.

### Idempotent retries

The idempotency key is `appointment-{id}-{type}`. It is the same on every retry,
and each appointment is confirmed once and cancelled at most once. The mock
service remembers the keys it has seen: a repeated key is acknowledged with 200
but not delivered again, while a new key gets 202. A retry after a read timeout
(where the first request may have arrived after all) therefore cannot send the
customer a second message.

### Trace IDs across the boundary

Micrometer Tracing puts a trace ID on every log line and the gateway's
`RestClient` forwards it in a W3C `traceparent` header. The booking's log line
and the mock's "Delivered" line share one trace ID, so one booking can be
followed across the boundary (see [operations.md](operations.md)). No tracing
backend is involved; the IDs exist for log correlation.

### Alternatives considered

- **Asynchronous send** (`@Async` or a queue in memory): removes the added
  latency, but a crash after the commit still loses the notification.
- **Transactional outbox plus a message broker such as Kafka**: write the
  notification to an outbox table in the same transaction as the booking, and
  have a relay publish it. This gives at-least-once delivery that survives a
  crash, at the cost of a broker, a relay, and more moving parts. It is the
  upgrade path if notifications become something that must never be lost.
- **Resilience4j** for retry and a circuit breaker: the standard library for
  this in production. The hand-written loop here is a dozen lines, matches the
  booking retry, and shows each step explicitly.

### Known limits

- A slow or down notifier adds up to about 3.7 s to a book or cancel request.
- A notification that fails all three attempts is logged and not re-sent.
- The mock's record of seen keys is in memory, unbounded, and lost on restart.
- The mock accepts requests only from loopback, so it cannot be called from
  outside the container.

## Caching the open-slots listing

```mermaid
flowchart LR
    get["GET /api/slots"] --> find["SlotService.findAvailable<br/>@Cacheable(openSlots)"]
    find -->|hit| redis[("Redis")]
    find -->|miss: query, then store| db[("PostgreSQL")]
    writes["BookingTransaction.book / cancel<br/>SlotService.createSlot / removeSlot"] -->|"@CacheEvict, after commit"| redis
    writes -->|"row lock, insert / update"| db
```

The open-slots listing is the busiest read in the app, and it runs the most
expensive query: three tables joined, with a `NOT EXISTS` check against
appointments, plus a separate count for paging. `SlotService.findAvailable` is
annotated `@Cacheable("openSlots")`, so Spring Cache looks for the page in Redis
before running that SQL. The key is the five request parameters (for example
`openSlots::SimpleKey [1, null, null, 0, 20]`) and the value is the page stored as
JSON, so it can be read in `redis-cli`. The AI assistant's `findAvailableSlots`
tool goes through the same method, so it shares the cache.

**Eviction.** Every write that changes what is open evicts the whole cache:
`BookingTransaction.book` and `cancel`, and the provider's
`SlotService.createSlot` and `removeSlot`, each carry
`@CacheEvict(allEntries = true)`. One slot shows up under many keys (unfiltered,
by equipment, by date, on different pages), and working out exactly which ones
would cost more than refilling them. The cache manager is transaction-aware, so
an eviction requested inside one of those transactions runs only after it
commits. A booking that fails and rolls back evicts nothing.

**Postgres stays the source of truth.** The cache feeds only the listing.
Booking never reads it: `BookingTransaction.book` locks the slot row and checks
it in Postgres, and the partial unique index is still the backstop. The worst a
stale listing can do is show a slot that has just been taken, and booking it
returns the usual 409.

**How stale it can get.** Each entry lives at most 60 s
(`spring.cache.redis.time-to-live`). That bounds three cases eviction does not
cover: a slot whose start time passes while it is cached, a read that began
before a booking committed and stored its result just after the eviction, and a
change made outside the services, such as SQL typed into `psql`.

**When Redis is down.** `CacheConfig` installs Spring's
`LoggingCacheErrorHandler`, so a failed cache call is logged as a WARN and the
method runs against Postgres as if the cache were empty. The Redis client gives
up after 1 s, so with Redis stopped a listing took about 2 s (a failed read, then
a failed write) and still returned 200. Redis is left out of `/health`, because
losing it costs speed but not correctness. See
[operations.md](operations.md#degradation-redis-is-down).

**Not cached:** the single-slot check, the assistant's list of alternatives, the
home summary, and every per-user list. They are either cheap or must be exact.

## Deployment

```mermaid
flowchart LR
    subgraph compose["docker compose"]
        appc["app<br/>image built from Dockerfile<br/>:8080, healthcheck GET /health"]
        dbc[("db<br/>postgres:16<br/>volume rental_pgdata")]
        redisc[("redis<br/>redis:7, no volume")]
        appc -->|"jdbc:postgresql://db:5432/rental"| dbc
        appc -->|"redis:6379"| redisc
    end
    user["Browser"] -->|"localhost:8080"| appc
```

The Dockerfile has three stages: Node builds the SPA, Maven packages the jar
with the SPA inside it, and the final stage runs the jar on a JRE as a non-root
user. Compose starts the app only once Postgres and Redis report healthy, and then
probes the app's `/health` endpoint itself. See [operations.md](operations.md)
for logging, health, metrics, and the failure scenario.

## Constraints

- Java + Spring Boot; **SQL over JDBC, no ORM**.
- Liquibase is the only database initializer.
- Booking takes a row lock inside a transaction, and the database index is the
  final authority on double-booking (see [concurrency.md](concurrency.md)).
- Sessions, the mock's seen keys, the assistant's chat memory, and the scheduled
  return-due job all live in one application process, so the app runs as a
  single instance. Running several instances would need a shared session store
  and a lock on the scheduled job.
