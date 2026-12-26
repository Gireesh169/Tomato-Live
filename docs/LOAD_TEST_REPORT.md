# Load Test Report — Tomato Live

**Date:** 2026-12-26  
**Target Workload (Design Goal):** `50,000` orders/day in one city  
**Live HTTP Load Test Status:** **NOT EXECUTED** (Worker port `8081` stopped; live eval actors & admin JWT not provisioned in this read-only audit pass)

> [!WARNING]
> **50,000 orders/day capacity is NOT yet claimed as benchmarked.** Only the in-process Java micro-benchmarks and simulation metrics listed below were actually executed and measured. No P50/P95/P99 HTTP end-to-end numbers are fabricated.

---

## 1. Actually Measured In-Process Benchmarks (Phase 9)

Source: `mvn -B -o test -Dtest='!*Testcontainers*'` (`Total time: 52.172 s`).

### A. Dispatch Concurrency Simulation (`DispatchEngineConcurrencyTest`)
```text
DISPATCH_SIMULATION riders=100 orders=300 attempts=360 offered=200 skippedDuplicate=60 retriedNoCapacity=100 reservedSlots=200 maxObservedPerRider=2 capacityViolations=0 doubleAssignments=0
```
- **Scope:** In-process parallel Java threads (not live HTTP/RabbitMQ/PostgreSQL).
- **Class runtime:** `0.980 s` (4 tests total).

### B. Rider Location Ingestion Latency (`RiderLocationServiceTest`)
```text
MEASURED_INGESTION_LATENCY count=400 accepted=138 staleRejected=262 mean=112.23us max=5347.84us
```
- **Scope:** Service-layer ingestion benchmark (400 GPS pings, 138 accepted, 262 stale/out-of-order rejected; mean `112.23 µs`, max `5,347.84 µs`).
- **Note:** Excludes HTTP serialization, JWT parsing, network overhead, and real Redis round-trip latency.

### C. Intelligent Rider Scoring Performance (`DispatchIntelligenceTest`)
```text
SCORING_PERF candidates=500 elapsedMs=27.22
```
- **Scope:** Scoring `500` candidate riders in `27.22 ms` in-process.
- **Note:** `IntelligentRiderScoringService` is **not yet wired** into `DispatchService` (see [KNOWN_ISSUES.md](file:///Users/apple/Documents/3@year/projects/Tomato_project/docs/KNOWN_ISSUES.md)).

---

## 2. Available Load-Testing Tooling on Host

| Tool | Status | Notes |
| --- | --- | --- |
| `scripts/load_test_simulator.py` | **Present & Ready** | `230` lines, Python **stdlib only** (zero extra dependencies). Supports moving riders (5s deterministic GPS pings), signed payment webhooks, `P50/P95/P99` latency calculation, and `/api/evaluation/metrics` scraping. |
| `/usr/sbin/ab` (ApacheBench) | **Installed** | Available for simple endpoint smoke tests only. |
| `k6` | **Not installed** | Optional |
| `locust` | **Not installed** | Optional |

---

## 3. Reproducible Live HTTP Load Test Instructions

To run the real `100`-rider / `300`-order / `2`-minute HTTP load test against live PostgreSQL `17.5`, Redis `8.12.2`, RabbitMQ `4.4.2`, API (`8080`), and Dispatch Worker (`8081`):

1. **Start the Dispatch Worker** in a separate terminal (with `JAVA_HOME` pointing to JDK 21):
   ```bash
   mvn spring-boot:run -Dspring-boot.run.profiles=worker
   ```
   Verify `GET http://127.0.0.1:8081/actuator/health` returns `UP`.

2. **Provision evaluation actors & orders** (only in non-production environments with `EVAL_ACTORS_ENABLED=true`):
   - Call `POST http://127.0.0.1:8080/api/eval/actors` to create real persisted riders/restaurants/customers and JWTs.
   - Save rider entries (`[{"id":"...","token":"...","lat":16.5,"lon":80.6}]`) to `riders.json` and order entries (`[{"id":"...","amount":100.00}]`) to `orders.json`.

3. **Execute the simulator** (supplying your real local `.env` `PAYMENT_WEBHOOK_SECRET` and an `ADMIN` JWT):
   ```bash
   python3 scripts/load_test_simulator.py \
     --base-url http://127.0.0.1:8080 \
     --webhook-secret "$PAYMENT_WEBHOOK_SECRET" \
     --riders-file riders.json \
     --orders-file orders.json \
     --admin-token "$ADMIN_JWT" \
     --duration-seconds 120 \
     --ping-interval-seconds 5 \
     --output load-test-report.json
   ```

4. **Disable `EVAL_ACTORS_ENABLED`** (`false`) and delete temporary `riders.json` / `orders.json` token files afterward.

---

## 4. Metrics Not Yet Measured Live

The following required metrics remain **unmeasured** until the live HTTP simulator run above is executed:
- Live end-to-end HTTP total / success / failed request counts
- Live HTTP P50, P95, P99 latency (location pings & signed webhooks)
- Live dispatch time (order `READY` → offer created → accepted)
- Live RabbitMQ queue waiting time & backlog depth
- Live PostgreSQL HikariCP connection pool utilization under concurrent load
- Live Redis GEO operations/sec and memory growth
