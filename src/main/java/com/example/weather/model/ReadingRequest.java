package com.example.weather.model;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.Map;
import lombok.Value;

@Value
public class ReadingRequest {
  @JsonProperty("timestamp")
  @Schema(
      description = "When it was measured, ISO-8601 UTC: at most 31 days old and 3 minutes ahead",
      example = "2026-12-15T10:00:00Z")
  Instant timestamp;

  @JsonProperty("metrics")
  @Schema(
      description =
          "Any subset of the metrics, each within its range: " +
                  "TEMPERATURE -100 to 100 °C,"
              + " HUMIDITY 0 to 100 %, " +
                  "WIND_SPEED 0 to 150 m/s, " +
                  "PRESSURE 800 to 1100 hPa",
      example = "{\"TEMPERATURE\": 18.4, \"HUMIDITY\": 62, \"WIND_SPEED\": 5.2, \"PRESSURE\": 1013}")
  Map<Metric, Double> metrics;
}
