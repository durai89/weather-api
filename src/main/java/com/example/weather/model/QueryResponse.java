package com.example.weather.model;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonPropertyOrder;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import lombok.Value;

@Value
@JsonPropertyOrder({"results", "nextStartAfter"})
@JsonInclude(JsonInclude.Include.NON_NULL)
public class QueryResponse {
  @JsonProperty("results")
  List<SensorResult> results;

  @JsonProperty("nextStartAfter")
  @Schema(description = "Only on /metrics/all: pass as startAfter for the next page; absent on the last page")
  String nextStartAfter;
}
