# Airline Booking Platform

[![CI](https://github.com/cmanjarekar/airline-booking-platform/actions/workflows/ci.yml/badge.svg)](https://github.com/cmanjarekar/airline-booking-platform/actions/workflows/ci.yml)

Search for flights, book, change and cancel, built as Java 21 / Spring Boot microservices around a third-party
reservation system that is slow and sometimes down. The design question is what happens to the customer when it is.

- **Search keeps working when the GDS is down.** Redis cache with a stale fallback, circuit breaker, retry and bulkhead (Resilience4j).
- **No paid order is lost.** An event-driven state machine over Kafka, with a transactional outbox and idempotent steps. Orders wait out an outage and are ticketed afterwards.
- **A failed change never costs the customer the flight they had.** The new seat is booked before the old one is released.
- **Load tested with Gatling.** [Results below](#load-test-results), including [a collapse the tests found](#what-the-load-tests-found) and how it was fixed.
- **Observable.** One trace per order across HTTP, Kafka and background work, plus a Grafana dashboard.

Everything is invented: the airline ("YY"), timetable, fares and rules. It is loosely inspired by the public IATA NDC
standard, and contains no code, data or design from any employer.

![Grafana dashboard during a simulated GDS outage](docs/outage-dashboard.png)

## Architecture

```mermaid
flowchart LR
    C([Client]) -->|search| S[shopping-service]
    C -->|order, change, cancel| O[order-service]
    S <--> R[(Redis)]
    S -->|breaker, retry, bulkhead| G[gds-stub<br/>simulated third party]
    O -->|price of an offer| S
    O -->|breaker, task queue| G
    O <--> PO[(PostgreSQL<br/>orders)]
    O -- payments.requested --> K{{Kafka}}
    K -- payments.completed --> O
    K <--> P[payment-service]
    P <--> PP[(PostgreSQL<br/>payments)]
```

| Service | Does | NDC idea |
|---|---|---|
| `shopping-service` | Flight search, offers that hold their price for 15 minutes | AirShopping, OfferPrice |
| `order-service` | Order life cycle, fare rules, history | OrderCreate, OrderRetrieve, OrderChange, OrderCancel |
| `payment-service` | Charges and refunds, each exactly once | |
| `gds-stub` | Stand-in for the third party: seats, bookings, tickets, and faults on demand | |

## Order states

```mermaid
stateDiagram-v2
    [*] --> AWAITING_PAYMENT
    AWAITING_PAYMENT --> TICKETING: payment authorised
    AWAITING_PAYMENT --> FAILED: payment declined
    TICKETING --> CONFIRMED: tickets issued
    TICKETING --> FAILED: sold out or too late (refund)
    CONFIRMED --> CHANGE_AWAITING_PAYMENT: change costs more
    CONFIRMED --> CHANGE_TICKETING: change costs nothing
    CHANGE_AWAITING_PAYMENT --> CHANGE_TICKETING: payment authorised
    CHANGE_AWAITING_PAYMENT --> CONFIRMED: declined, flight kept
    CHANGE_TICKETING --> CONFIRMED: tickets issued, or failed and flight kept
    CONFIRMED --> CANCELLING: cancel
    CANCELLING --> CANCELLED: seats released (refund if fare allows)
```

The whole machine is one table in
[`OrderStateMachine`](order-service/src/main/java/dev/chetan/airline/order/OrderStateMachine.java). I chose that over
Spring State Machine because the state already lives in PostgreSQL, and a lookup table was the only missing part.

## Run it

You need Docker with about 6 GB of memory.

```
docker compose up -d --build
```

| | |
|---|---|
| Search API (Swagger) | http://localhost:8081/swagger-ui.html |
| Order API (Swagger) | http://localhost:8082/swagger-ui.html |
| Grafana dashboard | http://localhost:3000 |
| Jaeger traces | http://localhost:16686 |

[`demo/booking-journey.ps1`](demo/booking-journey.ps1) books a flight, changes it, cancels it, and then books another
while the GDS is down:

```
powershell -ExecutionPolicy Bypass -File demo/booking-journey.ps1
```

To break the GDS yourself (put `errorPercent` back to 0 to repair it):

```
curl -X PUT localhost:8090/gds/admin/faults -H "Content-Type: application/json" -d '{"errorPercent":100,"latencyMs":80}'
```

## Following one order

One trace covers the request, both Kafka messages, the payment and the background calls to the GDS. The trace id is
saved with each outbox row and GDS task, so it survives the time work spends waiting in the database.

![One order in Jaeger](docs/order-trace.png)

## Design decisions

**The cache has two ages.** For 60 seconds an entry answers on its own. After that the GDS is asked again, but the old
entry is kept for 10 minutes in case it cannot answer. Every response says which happened: `LIVE`, `CACHE` or `STALE`.
Slightly old availability is acceptable in a search because the seat is only really taken when the order is ticketed.

**One question at a time.** When a popular entry expires, many searches miss together. One asks the GDS and the others
share its answer. This works per instance, so three instances may ask three times, which is cheap enough not to need a
distributed lock.

**GDS calls are made from a task table, not inside a transaction.** The order's state change and the task to call the
GDS are saved together. A worker then makes the call with no database transaction open. Workers claim tasks with
`FOR UPDATE SKIP LOCKED` and a lease, so several instances can share the table and a crashed one loses nothing.

**Timeouts are ambiguous, so every call can be repeated.** If a booking times out, it may have worked. Each attempt
carries our own reference, so a repeat returns the same booking. If we give up, we release that reference anyway, and
the GDS refuses a booking that arrives after its release.

**Messages can arrive twice.** The payment service stores each payment id with its result. The order service ignores a
result that does not fit the order's current state. The integration tests deliver every payment result twice.

**The payment service checks refunds itself.** Whatever the order service asks, an order can never get back more than
was paid.

## Load test results

Measured with Gatling on 16 December 2026. Everything, including Gatling itself, ran on one laptop (Intel i5-12450H,
12 threads, 16 GB, Docker Desktop on Windows 11), one instance of each service with 768 MB. Each run lasted 60 seconds
after a 10-second ramp, on a warmed-up stack. The simulated GDS takes about 80 ms per call. Searches cover 56 routes
and 60 dates, with near dates more popular. Read these as comparisons between designs, not as production capacity.

**Search**

| Searches per second | Cache | Failed | Median | 95th percentile | 99th percentile | GDS calls |
|---:|---|---:|---:|---:|---:|---:|
| 500 | off | 0% | 91 ms | 129 ms | 149 ms | 32,505 |
| 500 | on | 0% | 6 ms | 101 ms | 127 ms | 4,005 |
| 750 | on | 0% | 6 ms | 87 ms | 123 ms | 4,406 |
| 1,000 | on | 2.35% | 8 ms | 623 ms | 2,379 ms | 4,804 |

The cache removes 88% of the GDS calls. This set-up reaches its limit between 750 and 1,000 searches per second. At
2,000 the laptop ran out of network sockets, so that run says nothing useful about the service.

**Booking** (search, think for 1 to 3 seconds, order, then check every 500 ms until ticketed)

| Bookings per second | Orders | Ticketed | All HTTP requests, 95th percentile | Order to ticket, median | Order to ticket, 95th percentile |
|---:|---:|---:|---:|---:|---:|
| 25 | 1,630 | 100% | 110 ms | 0.35 s | 0.44 s |
| 50 | 3,255 | 100% | 107 ms | 0.38 s | 0.49 s |

**GDS outage** (four minutes of 300 searches and 5 bookings per second; the GDS fails every request for one minute)

| | Run 1 | Run 2 (pictured above) |
|---|---:|---:|
| Searches | 73,200 | 73,200 |
| Searches failed | 0 | 127 (0.17%) |
| Orders accepted | 1,200 | 1,198 |
| Orders ticketed in the end | 1,200 | 1,198 |
| Longest wait for a ticket | 67 s | 74 s |

In run 2, about 112 searches were refused by the concurrency limit in the first seconds, when traffic jumped from
nothing to 300 per second, before the outage began. Another 14 were for routes nobody had searched in the last ten
minutes, so there was no older answer to fall back on. The cache was already warm in both runs. A cold cache would
lose many more.

## What the load tests found

**Overload that did not end.** At 400 searches per second against freshly started services, most requests failed, some
after 60 seconds, and the service did not recover during the test. The GDS was fine. Memory was at 768 of 768 MB.
Virtual threads had removed the limit that a thread pool gives by accident, so a service that fell behind accepted
thousands of requests at once and finished almost none. Now
[`ConcurrencyLimit`](shopping-service/src/main/java/dev/chetan/airline/shopping/ConcurrencyLimit.java) refuses work
beyond 200 requests at once with a quick 503. A cold service still cannot take 400 per second and refuses part of it,
but it recovers without a restart. In production I would also send traffic to new instances gradually.

**The circuit breaker blamed the GDS for our own queue.** When too many calls were waiting, the bulkhead refused new
ones, and the breaker counted each refusal as a GDS failure. It opened and cut off a healthy GDS. Bulkhead refusals are
now ignored by the breaker.

**A slow cache broke searches.** A Redis timeout became a 500 error. Now a failed cache read counts as a miss.

**The logs hid the cause.** After a failure the retry met the open breaker, so only "breaker is open" was logged. The
failures that open a breaker are now logged too, and that is how the problems above were found.

## Tests

```
mvn verify
```

31 tests. Integration tests use real PostgreSQL, Kafka and Redis through Testcontainers, and WireMock for
the GDS. They cover payment declined, sold out, GDS down, failed change, cancellation under each fare rule, 20 identical
requests at once, and the circuit breaker opening and recovering.

To run the load tests, start the stack with little tracing, then pick a simulation:

```
TRACE_SAMPLING=0.01 docker compose up -d --build
cd perf-tests
mvn gatling:test -Dgatling.simulationClass=dev.chetan.airline.perf.SearchSimulation -Drate=500 -Dseconds=60
mvn gatling:test -Dgatling.simulationClass=dev.chetan.airline.perf.BookingSimulation -Drate=25 -Dseconds=60
mvn gatling:test -Dgatling.simulationClass=dev.chetan.airline.perf.GdsOutageSimulation
```

In PowerShell, set the variable first with `$env:TRACE_SAMPLING = '0.01'`, and put quotes around each `-D` argument.

## What is simplified

- There is no login, and anyone with an order reference can read that order. My
  [open banking project](https://github.com/cmanjarekar/open-banking-payments-platform) covers OAuth2 and consent.
- The GDS and the payment provider are simulated. The GDS keeps its bookings in memory, so restarting it forgets them.
- One-way flights, one currency, all passengers on the same fare.
- A change gets a new GDS booking and a new PNR. Many real systems keep the PNR.
- Kafka, Redis and PostgreSQL each run as a single node, and there is no Kubernetes set-up.

## Licence

[MIT](LICENSE)
