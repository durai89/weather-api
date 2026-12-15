package com.example.weather.model;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonPropertyOrder;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Value;

@Value
@JsonPropertyOrder({"value", "sampleCount"})
public class MetricValue {
  @JsonProperty("value")
  @Schema(description = "Latest value, or the requested statistic over the range; null when there are no readings")
  Double value;

  @JsonProperty("sampleCount")
  @Schema(description = "Readings used: 1 for latest, 0 when there are none")
  long sampleCount;

  public static MetricValue noData() {
    return new MetricValue(null, 0);
  }
}
