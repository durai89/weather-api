# Weather metrics proof of concept

Spring Boot API over DynamoDB: register sensors, ingest readings, query latest values or min/max/sum/avg over 1–31 UTC days. Aggregated at query time.

## Architecture

```mermaid
flowchart LR
  client(["Sensors and API clients"])

  subgraph app["Spring Boot API"]
    direction TB
    ctrl["WeatherController<br/>/weather/v1"]
    svc["WeatherService<br/>validate, aggregate"]
    cache[("Caffeine cache<br/>registered sensor ids")]
    ctrl --> svc
    svc <--> cache
  end

  subgraph ddb["DynamoDB, on-demand"]
    sensors[("WeatherSensors<br/>pk = sensorId")]
    raw[("WeatherRaw, one item per metric<br/>pk = sensorId#METRIC, sk = epoch ms")]
  end

  client -->|"HTTP / JSON"| ctrl
  svc -->|"conditional put, get"| sensors
  svc -->|"put per metric, query per metric"| raw

  classDef store fill:#e8f1fb,stroke:#3b78c2,color:#0b2e59
  classDef api fill:#eef8ee,stroke:#3c8d3c,color:#143d14
  class sensors,raw,cache store
  class ctrl,svc api
```

### Ingest

```mermaid
sequenceDiagram
  autonumber
  participant C as Client
  participant A as API
  participant M as Cache
  participant S as WeatherSensors
  participant R as WeatherRaw

  C->>A: POST /sensors/{id}/readings
  A->>A: validate id, timestamp (-31d to +3m), metric ranges
  Note right of A: invalid input returns 400
  A->>M: is the sensor registered?
  alt cache miss
    A->>S: GetItem(pk = sensorId)
    S-->>A: found, cache it (missing returns 404)
  end
  loop each metric sent
    A->>R: PutItem(pk = sensorId#35;METRIC, sk = timestamp)
  end
  Note right of R: if a put fails, 500, and the sensor resends and the puts are idempotent
  Note right of R: resending a metric replaces only that metric
  A-->>C: 201 Created
```

### Query

```mermaid
flowchart TD
  named(["GET /metrics<br/>sensorIds = up to 10"])
  all(["GET /metrics/all<br/>pageSize, startAfter"])

  named --> valid{"ids, metrics and<br/>date range valid?"}
  all --> valid
  valid -->|no| bad["400 Bad Request"]
  valid -->|"yes, named"| known{"every id<br/>registered?"}
  known -->|no| missing["404 Not Found"]
  known -->|yes| fan
  valid -->|"yes, all"| page["Scan one page of sensor ids<br/>and return nextStartAfter"]
  page --> fan["Query each sensor in parallel<br/>on virtual threads"]

  fan --> mode{"startDate<br/>given?"}
  mode -->|no| latest["Latest: per metric, Query pk = sensorId#35;METRIC,<br/>newest first, Limit 1, so one item read"]
  mode -->|"yes (endDate defaults to today)"| range["Range: per metric, Query pk = sensorId#35;METRIC,<br/>sk BETWEEN start AND end, fold into the requested statistic"]
  latest --> ok(["200 OK: one result per sensor,<br/>every requested metric inside"])
  range --> ok

  classDef err fill:#fdecea,stroke:#c62828,color:#5f1212
  classDef good fill:#eef8ee,stroke:#3c8d3c,color:#143d14
  class bad,missing err
  class ok good
```

## Data model

Two DynamoDB tables, both on-demand. Created by `localstack/init.sh` (and by the API tests).

**WeatherSensors**: one item per registered sensor.

| Attribute | Type | Key | Example |
|---|---|---|---|
| `pk` | S | partition | `station-north-07` (the sensor id) |
| `registeredAt` | N | | `1765533600000` (epoch ms) |

**WeatherRaw**: one item per sensor, metric and timestamp.

| Attribute | Type | Key | Example |
|---|---|---|---|
| `pk` | S | partition | `station-north-07#TEMPERATURE` |
| `sk` | N | sort | `1765533600000` (reading time, epoch ms) |
| `value` | N | | `18.4` |

A reading with 4 metrics is stored as 4 items. Each sensor-metric pair is its own partition, sorted by time.

| Access pattern | Table | Operation |
|---|---|---|
| Register a sensor | WeatherSensors | `PutItem` if `pk` does not exist |
| Check a sensor exists | WeatherSensors | `GetItem` by `pk` (cached once found) |
| List all sensors, paged | WeatherSensors | `Scan` with `Limit` and `ExclusiveStartKey`, projecting `pk` |
| Store a reading | WeatherRaw | `PutItem` per metric |
| Latest value of a metric | WeatherRaw | `Query` `pk`, newest first, `Limit 1` |
| Range of a metric | WeatherRaw | `Query` `pk` with `sk BETWEEN start AND end` |

## Run

### 1. Verify: build and tests

Needs **Java 21+** and **Maven 3.6.3+**. No Docker or AWS account: the API tests start AWS DynamoDB Local inside the test JVM.

```sh
mvn verify                                    # build + all tests
mvn test -Dtest='!WeatherApiIntegrationTest'  # unit tests only (validator, service, repository, mapping)
mvn test -Dtest=WeatherApiIntegrationTest     # API tests only (MockMvc + DynamoDB Local)
```

### 2. Run with Docker Compose (LocalStack)

Needs Docker with the `docker compose` command.

```sh
docker compose up --build
```

- `localstack` starts DynamoDB on port 4566 and runs `localstack/init.sh` to create both tables; the API waits for its health check.
- `api` builds the jar (tests skipped in the image; run them with `mvn verify`) and serves on 8080.

Check it is up: `curl localhost:8080/actuator/health` returns `{"status":"UP"}`. 
Stop with `docker compose down` (data is in memory and is lost).

## API

Base path `/weather/v1`, JSON in and out. Interactive docs: Swagger UI at http://localhost:8080/swagger-ui.html, OpenAPI JSON at `/v3/api-docs`.

**Metrics** (names are upper case; JSON bodies also accept lower case):

| Metric | Unit | Accepted range |
|---|---|---|
| `TEMPERATURE` | °C | -100 to 100 |
| `HUMIDITY` | % | 0 to 100 |
| `WIND_SPEED` | m/s | 0 to 150 |
| `PRESSURE` | hPa | 800 to 1100 |

### Register a sensor

`POST /weather/v1/sensors/register`

```json
{ "sensorId": "station-north-07" }
```

| Field | Rules |
|---|---|
| `sensorId` | required; 1-64 letters, digits, `-` or `_`; chosen by the client |

| Response | When |
|---|---|
| `201 Created`, no body | registered |
| `400` | malformed `sensorId` or body |
| `409` | already registered |

### Send a reading

`POST /weather/v1/sensors/{sensorId}/readings`

```json
{
  "timestamp": "2026-12-14T10:05:00Z",
  "metrics": { "TEMPERATURE": 18.4, "HUMIDITY": 70 }
}
```

| Field | Rules |
|---|---|
| `timestamp` | required; ISO-8601 instant; at most 31 days old and 3 minutes ahead |
| `metrics` | required; one or more metrics, each a number in its range |

Sending a metric again for the same timestamp replaces that metric only. Each metric is a separate write: if one fails, the API returns `500` and the metrics already written stay stored. Resending the whole reading is safe and fills in the rest.

| Response | When |
|---|---|
| `201 Created`, no body | stored |
| `400` | invalid timestamp, metric or value |
| `404` | sensor not registered |

### Query named sensors

`GET /weather/v1/metrics`

| Parameter | Required | Meaning |
|---|---|---|
| `sensorIds` | yes | comma-separated, up to 10 distinct; duplicates are merged, order is kept |
| `metrics` | yes | comma-separated metric names |
| `statistic` | no | `MIN`, `MAX`, `SUM` or `AVG` (default `AVG`); used only with a date range |
| `startDate` | no | first UTC day, `yyyy-MM-dd` |
| `endDate` | no | last UTC day, inclusive; defaults to today when `startDate` is given |

No dates: the newest value of each metric. With dates: the statistic over 1 to 31 whole UTC days, ending no later than today. `endDate` alone is a `400`.

```sh
# Brief's example: average temperature and humidity for one sensor over the last week
curl "localhost:8080/weather/v1/metrics?sensorIds=station-north-07&metrics=TEMPERATURE,HUMIDITY&statistic=AVG&startDate=2026-12-08"
```

`200 OK`:

```json
{
  "results": [
    {
      "sensorId": "station-north-07",
      "metrics": {
        "TEMPERATURE": { "value": 18.4, "sampleCount": 42 },
        "HUMIDITY":    { "value": null, "sampleCount": 0 }
      }
    }
  ]
}
```

One result per sensor, every requested metric inside it. `value` is the statistic (or the newest value); `sampleCount` is how many readings it came from. A metric with no data has `"value": null, "sampleCount": 0`.

| Response | When |
|---|---|
| `200` | as above |
| `400` | malformed id, more than 10 sensors, unknown metric or statistic, invalid date range |
| `404` | any sensor not registered |

### Query all sensors

`GET /weather/v1/metrics/all`

Same `metrics`, `statistic`, `startDate` and `endDate` as above, plus:

| Parameter | Required | Meaning |
|---|---|---|
| `pageSize` | no | sensors per page (default 10); values outside 1 to 10 are clamped |
| `startAfter` | no | the previous page's `nextStartAfter`; omit for the first page |

`200 OK`: same shape, plus `nextStartAfter` when there may be another page. Repeat with `startAfter` set to it until it is absent (the last page can be empty).

```json
{
  "results": [ { "sensorId": "station-east", "metrics": { "TEMPERATURE": { "value": 17.9, "sampleCount": 1 } } } ],
  "nextStartAfter": "station-east"
}
```

### Errors

Every error is `application/problem+json`:

```json
{
  "title": "Bad Request",
  "status": 400,
  "detail": "HUMIDITY value 150.0 is outside [0.0, 100.0] %"
}
```

| Status | When |
|---|---|
| 400 | invalid input; `detail` says what and how to fix it |
| 404 | sensor not registered |
| 409 | sensor already registered |
| 500 | internal failure, e.g. storage still failing after retries; details are only in the logs |

### Health

`GET /actuator/health` returns `{"status":"UP"}`.

## Configuration

`src/main/resources/application.yml`; override with env vars (relaxed binding, e.g. `WEATHER_QUERY_MAX_SENSORS`).

| Setting | Default | |
|---|---|---|
| `aws.region` / `aws.dynamodb.endpoint` | `eu-west-1` / AWS | `AWS_REGION`, `DDB_ENDPOINT` |
| `aws.dynamodb.max-attempts` | `3` | SDK attempts per DynamoDB call (backoff on throttling, 5xx, network errors) |
| `weather.query.max-sensors` | `10` | most `sensorIds` per query; default and max `pageSize` for `/all` |
| `weather.ingest.max-lateness` | `31d` | oldest accepted reading |
| `weather.ingest.max-clock-skew` | `3m` | furthest-ahead timestamp |
| `sensors.cache-max-size` | `100000` | cached sensor ids |
| `logging.level.com.example.weather` | `INFO` | `LOG_LEVEL`; `DEBUG` logs each reading stored and each query |

## Design

Decisions and possible extensions are in [docs/DESIGN.md](docs/DESIGN.md):

- **Decisions:** reading of the brief, why DynamoDB, one item per metric, synchronous ingest instead of Kafka or SQS, aggregation at query time, consistency.
- **Extensions:** retention and daily rollups, APM and tracing, metrics and alerts, rate limiting and auth.

## Limitations

This is a proof of concept. What is not done, or is done in a simpler way:

**Designed, not built.** The extensions in [docs/DESIGN.md](docs/DESIGN.md) are plans only: daily rollups and TTL retention ([8](docs/DESIGN.md#8-retention-and-daily-rollups)), tracing ([9](docs/DESIGN.md#9-apm-and-tracing)), metrics and alerts ([10](docs/DESIGN.md#10-metrics-and-alerts)), auth and rate limiting ([11](docs/DESIGN.md#11-rate-limiting-and-auth)).

**Behaviour to be aware of**

- **No auth.** Any client can register a sensor and write readings for any sensor.
- **Range queries read every raw reading** in the range, with no cap or timeout per query, so cost and latency grow with the reporting rate and the number of days ([5](docs/DESIGN.md#5-aggregation-at-query-time)). Rollups would fix this.
- **Results are per sensor.** There is no combined figure across sensors (for example, the average temperature of all sensors), and `/metrics/all` returns 10 sensors per page.
- **Whole UTC days only.** Ranges are dates, not times, and there is no time zone parameter. With no dates, the newest value of each metric is returned and `statistic` does not apply ([1](docs/DESIGN.md#1-reading-of-the-brief)).
- **Fixed metrics.** The four metrics and their ranges are an enum; adding one is a code change.
- **Sensors must be registered** before they send readings. Sensors and readings cannot be updated or deleted through the API.
- **One reading per millisecond** per sensor and metric: a second one at the same timestamp replaces the first.
- **Local only.** Tables are created by `localstack/init.sh`; there is no infrastructure as code for a real AWS account, and LocalStack keeps data in memory.
