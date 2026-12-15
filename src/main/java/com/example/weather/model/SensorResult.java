package com.example.weather.model;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import com.fasterxml.jackson.annotation.JsonPropertyOrder;
import java.util.Map;
import lombok.Value;

@Value
@JsonPropertyOrder({"sensorId", "metrics"})
public class SensorResult {
  @JsonProperty("sensorId")
  String sensorId;

  @JsonProperty("metrics")
  @Schema(
      description = "One entry per requested metric",
      example = "{\"TEMPERATURE\": {\"value\": 17.9, \"sampleCount\": 2016}}")
  Map<Metric, MetricValue> metrics;
}
