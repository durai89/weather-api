# Design decisions and extensions

Running the app and the API contract are in the [README](../README.md).

## Decisions

### 1. Reading of the brief

- One `statistic` per query, default `AVG`.
- No date range means the newest reading per metric.
- A range is 1 to 31 inclusive UTC days; "last week" is `startDate` = today − 6.
- Readings up to 31 days old are accepted, so a full month-long range can be backfilled and queried.

### 2. Why DynamoDB

```mermaid
flowchart LR
  q["Every query:<br/>one sensor, one metric,<br/>latest or a time range"] --> k["partition key = sensorId#METRIC<br/>sort key = timestamp"]
  k --> l["Latest: Query, newest first, Limit 1"]
  k --> r["Range: Query, sk BETWEEN start AND end"]
```

**Why**

- Every query is a key lookup: one sensor-metric, latest or a time range.
- Serverless and on-demand: scales writes with nothing to tune.
- Retention and rollups come built in: TTL deletes expired readings for free (no delete jobs, no write cost), and a daily incremental export copies readings to S3, where a Spark job builds rollups without reading DynamoDB. Range reads get faster, since a query reads one rollup item per past day and only today's raw readings, instead of every reading in the range, and storage costs stay flat because raw readings expire ([8](#8-retention-and-daily-rollups)).

**Negatives**

- No aggregation in the database; the app folds the readings ([5](#5-aggregation-at-query-time)).
- Item count grows with every reading; fixed by TTL and rollups ([8](#8-retention-and-daily-rollups)).
- Listing all sensors is a scan, which is expensive in DynamoDB: it reads every item and is billed for all of it. Here it stays cheap because it scans only `WeatherSensors` (one small item per sensor, never the readings) and each `/all` page reads at most 10 items ([7](#7-other-choices)).
- No ad hoc analytics: DynamoDB answers only the key lookups it was modelled for. Arbitrary queries served through the API would suit a time-series database (InfluxDB); 
- OLAP work would suit a warehouse or lakehouse (Snowflake, or Apache Iceberg tables on S3), fed from the daily S3 export ([8](#8-retention-and-daily-rollups)).

For this POC, DynamoDB suits the access patterns the brief calls out: latest values and 1-to-31-day statistics per sensor and metric. Amazon Timestream was not an option: Timestream for LiveAnalytics is closed to new customers, and its successor, Timestream for InfluxDB, is a managed InfluxDB instance to size and operate, not a serverless table.

### 3. One item per metric

`pk = sensorId#METRIC`, `sk = epoch ms`, `value`. Queries read only the requested metric; resending a metric replaces only that metric; puts are idempotent. Cost: 4 metrics = 4 writes.

The puts are not one transaction. If 2 of 4 metrics are written and the third fails, the API returns `500`; the 2 written metrics are valid readings and stay. The sensor resends the reading, and because puts are idempotent the resend fills in the missing metrics without duplicates. The only effect is a short window where a query sees some of the reading's metrics. `TransactWriteItems` would make the write all-or-nothing, but at 2 write units per item it doubles the write cost for little benefit.

### 4. Synchronous ingest, not Kafka or SQS

```mermaid
flowchart LR
  subgraph now["Now: synchronous"]
    s1(["Sensor"]) -->|POST| a1["API: validate"] -->|PutItem| d1[("DynamoDB")]
    a1 -->|"201 / 400 / 404"| s1
  end
  subgraph later["At very high volume"]
    s2(["Sensor"]) -->|POST| a2["API: validate"] -->|publish| k[["Kafka / SQS"]] --> c["Consumer<br/>BatchWriteItem"] --> d2[("DynamoDB")]
    a2 -->|"202 / 400 / 404"| s2
  end
```

Ingest stays synchronous for this POC:

- **Stored when acknowledged.** Validation (format, ranges, registered sensor) would run before enqueueing either way, so `400` and `404` are immediate in both designs. Synchronously, `201` also means the reading is stored, and DynamoDB writes take a few milliseconds, so this does not slow the sensor down.
- **Queryable at once.** A reading can be queried as soon as it is acknowledged; a queue adds lag between ingest and query.
- **Nothing extra to run.** No brokers, consumers, dead-letter queue or replay, and no asynchronous tests.
- **Fan-out without it.** Rollups use a daily export to S3 ([8](#8-retention-and-daily-rollups)); other consumers of new readings (alerts) could read DynamoDB Streams.

A queue becomes worth it at very high or bursty volume. The consumer can then group readings into `BatchWriteItem` calls (up to 25 items each): far fewer requests and round trips than one `PutItem` per metric, and a steady write rate however bursty the sensors are. Batching does not lower the DynamoDB bill, since each item is still one write unit, and a batch can partly fail, so the consumer retries unprocessed items before acknowledging the message. The `sensorId#METRIC` + timestamp key makes redelivered messages harmless.

### 5. Aggregation at query time

- Range statistics are computed in the app from the raw readings, with one running total per metric.
- No precomputation, so new and late readings count immediately.
- The trade-off: a query reads every reading in its range, so its latency and read cost grow with the reporting rate and the length of the range; watch items read per query ([10](#10-metrics-and-alerts)).
- Mitigation: daily rollups ([8](#8-retention-and-daily-rollups)). A daily Spark job over the readings exported to S3 keeps one item per sensor, metric and UTC day with its count, sum, min and max. A range query then reads past days from the rollups (at most 30 small items per sensor-metric, whatever the reporting rate) and only today, which is still changing, from the raw readings. Results stay exact: rollup and raw totals combine, and `AVG` = sum / count.

### 6. Consistency

| What | Choice |
|---|---|
| reads | eventually consistent: half the cost, a new reading may lag about 1 s ([4](#4-synchronous-ingest-not-kafka-or-sqs)) |
| registration | conditional put: of two concurrent registrations, one gets `409` |
| sensor cache | only registered ids; "unknown" is never cached |
| readings | last writer wins per sensor, metric and timestamp |

### 7. Other choices

- `/metrics` takes up to 10 named sensors; `/metrics/all` pages with DynamoDB's resume key (no offsets in DynamoDB).
- Validation is in one class (`WeatherValidator`), with `now` passed in so it is testable without a clock.
- Errors use Spring's problem details (RFC 9457, `application/problem+json`); DynamoDB calls are retried with backoff in the SDK; a failure that remains is logged and returns a generic `500`, with no internal details. All mapping is in `WeatherApiExceptionHandler`, so a company-standard error format (error codes, correlation id, fixed fields) can replace it in one place.
- One virtual thread per sensor in a query, so 10 sensors cost about one sensor's latency.

## Extensions

### 8. Retention and daily rollups

**Daily rollup** (one schedule, steps in order)

```mermaid
flowchart LR
  raw[("WeatherRaw<br/>DynamoDB, TTL 33 days")] -->|"1. incremental export<br/>by DynamoDB"| exp[("S3<br/>daily exports, kept 33 days")]
  exp -->|"2. Spark: exports since watermark − 31 days,<br/>dedupe, recompute affected days"| daily[("WeatherDaily<br/>one item per sensor, metric, day<br/>count, sum, min, max")]
  daily -->|"3. on success"| ctl[("rolledUpThrough<br/>= yesterday")]

  classDef store fill:#e8f1fb,stroke:#3b78c2,color:#0b2e59
  class raw,exp,daily,ctl store
```

**Range query**

```mermaid
flowchart LR
  q(["Range query"]) --> ctl[("rolledUpThrough")]
  ctl -->|"days up to it"| daily[("WeatherDaily")]
  ctl -->|"later days, normally today"| raw[("WeatherRaw")]
  daily & raw --> total["combine: count, sum, min, max<br/>→ statistic"]

  classDef store fill:#e8f1fb,stroke:#3b78c2,color:#0b2e59
  class raw,daily,ctl store
```

- **Daily job.** At 00:15 UTC an orchestrator (Airflow or Step Functions) calls `ExportTableToPointInTime` (incremental); DynamoDB writes the last 24 hours of changes to S3. Spark finds the sensor-metric-days in that export (normally yesterday, plus any day a late reading arrived for), recomputes each from the recent exports and overwrites its rollup, so reruns are safe.
- **Exports kept 33 days.** A day's readings arrive within the 31-day lateness window, so the last 33 exports always hold everything needed to rebuild any affected day; an S3 lifecycle rule deletes older ones.
- **Dedupe.** Keep only the latest record per sensor, metric and timestamp (resent metrics, overlapping exports), and ignore TTL deletions.
- **Watermark.** On success the job writes `rolledUpThrough`. Queries take days up to it from rollups and later days (normally only today) from raw; if a run fails, they read more raw: slower, never wrong.
- **TTLs (configurable).**
  - Raw readings: about 33 days after the reading's timestamp. A reading can arrive up to 31 days late and is exported the following night, so it must still exist 32 days after its timestamp; 33 adds a day of margin. Within that time raw also serves today's part of range queries and latest values.
  - Rollups: much longer, for example 2 years.

### 9. APM and tracing

OpenTelemetry Java agent (HTTP and DynamoDB spans automatic), with span attributes `sensorId`, `metric`, `startDate`, `endDate` and `itemsRead`, exported to the APM solution.

### 10. Metrics and alerts

| Metric | Alert when |
|---|---|
| HTTP rate, p99 latency, 5xx | p99 or 5xx above target |
| readings rejected, by reason | a spike: a broken sensor or clock |
| items read per query | growing: time for rollups ([8](#8-retention-and-daily-rollups)) |
| rollup watermark age (`rolledUpThrough`) | more than 1 day behind: the daily Spark job failed ([8](#8-retention-and-daily-rollups)) |
| DynamoDB latency, throttles, capacity | any throttling |
| sensor cache hit rate | falling ([6](#6-consistency)) |
| ingest throughput (readings accepted per minute) | a sudden drop: sensors or their network down |

### 11. Rate limiting and auth

```mermaid
flowchart LR
  c(["Client / sensor"]) --> gw["API gateway<br/>auth: OAuth token (apps), key or mTLS (sensors)<br/>rate limit per client → 429"]
  gw --> app["Weather API<br/>scopes: sensors:register,<br/>readings:write, metrics:read"]
  app --> ddb[("DynamoDB")]
```

- A sensor's credential lets it write only its own readings.
- Queries limited by cost (sensors × days), not just request count ([5](#5-aggregation-at-query-time)).
