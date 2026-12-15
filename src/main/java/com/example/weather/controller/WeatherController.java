package com.example.weather.controller;

import com.example.weather.model.Metric;
import com.example.weather.model.QueryResponse;
import com.example.weather.model.ReadingRequest;
import com.example.weather.model.Statistic;
import com.example.weather.service.WeatherService;

import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import io.swagger.v3.oas.annotations.Parameter;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/weather/v1")
@RequiredArgsConstructor
public class WeatherController {

  private final WeatherService service;

  @PostMapping("/sensors/{sensorId}/readings")
  @ResponseStatus(HttpStatus.CREATED)
  public void ingest(@Parameter(description = "A registered sensor id") @PathVariable String sensorId,
                     @RequestBody ReadingRequest request) {
    service.ingest(sensorId, request.getTimestamp(), request.getMetrics());
  }

  @GetMapping("/metrics")
  public QueryResponse query(
      @Parameter(description = "1 to 10 registered sensor ids") @RequestParam List<String> sensorIds,
      @Parameter(description = "Metrics to return") @RequestParam Set<Metric> metrics,
      @Parameter(description = "Applied over the range; ignored for latest values") @RequestParam(defaultValue = "AVG") Statistic statistic,
      @Parameter(description = "UTC date (yyyy-MM-dd). With endDate: a range of 1 to 31 days. Omit both for the latest values") @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate startDate,
      @Parameter(description = "UTC date (yyyy-MM-dd), inclusive. Needs startDate; defaults to today") @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate endDate) {
    return service.query(sensorIds, metrics, statistic, startDate, endDate);
  }

  @GetMapping("/metrics/all")
  public QueryResponse queryAll(
      @Parameter(description = "Metrics to return") @RequestParam Set<Metric> metrics,
      @Parameter(description = "Applied over the range; ignored for latest values") @RequestParam(defaultValue = "AVG") Statistic statistic,
      @Parameter(description = "UTC date (yyyy-MM-dd). With endDate: a range of 1 to 31 days. Omit both for the latest values") @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate startDate,
      @Parameter(description = "UTC date (yyyy-MM-dd), inclusive. Needs startDate; defaults to today") @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate endDate,
      @Parameter(description = "Sensors per page, clamped to 1 to 10") @RequestParam(defaultValue = "${weather.query.max-sensors}") int pageSize,
      @Parameter(description = "nextStartAfter from the previous page; omit for the first page") @RequestParam(required = false) String startAfter) {
    return service.queryAll(metrics, statistic, startDate, endDate, pageSize, startAfter);
  }
}
