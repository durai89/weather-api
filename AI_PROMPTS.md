# AI usage

The brief asks for a summary of AI prompts, so here it is. I used Claude Code for two things. The design and the application are mine.

## Diagrams

I described each design and asked Claude to draw it in Mermaid. For example:

> here's the ingest flow: validate id, timestamp and metric ranges (400 if bad) → check sensor in cache, GetItem on a miss (404 if unknown) → write to WeatherRaw → 201. make it a sequence diagram

Same approach for the others:

- architecture: API, Caffeine cache, the two DynamoDB tables and their keys
- query flow for `/metrics` and `/metrics/all`, latest vs range
- key design (`sensorId#METRIC` + timestamp) and how it serves both queries
- sync ingest now vs Kafka/SQS at high volume, side by side
- daily rollups (export to S3 → Spark → daily table → watermark) and how a range query uses them
- auth and rate limiting behind an API gateway

## Docs polish

I wrote the README and `docs/DESIGN.md`, then asked Claude to tighten the wording, something like:

> clean up the wording in DESIGN.md, don't change any of the decisions or trade-offs
