package com.example.weather.model;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Value;

@Value
public class SensorRegistrationRequest {
  @JsonProperty("sensorId")
  @Schema(description = "1-64 letters, digits, '-' or '_'", pattern = "^[A-Za-z0-9_-]{1,64}$", example = "station-north-07")
  String sensorId;

  @JsonProperty("latitude")
  @Schema(description = "Latitude in decimal degrees", minimum = "-90", maximum = "90", example = "53.3498")
  Double latitude;

  @JsonProperty("longitude")
  @Schema(description = "Longitude in decimal degrees", minimum = "-180", maximum = "180", example = "-6.2603")
  Double longitude;
}
