package com.example.weather.model;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Value;

@Value
public class SensorRegistrationRequest {
  @JsonProperty("sensorId")
  @Schema(description = "1-64 letters, digits, '-' or '_'", pattern = "^[A-Za-z0-9_-]{1,64}$", example = "station-north-07")
  String sensorId;
}
