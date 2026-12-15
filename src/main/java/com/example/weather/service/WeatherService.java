package com.example.weather.service;

import com.example.weather.entity.ReadingEntity;
import com.example.weather.exception.SensorNotFoundException;
import com.example.weather.model.Metric;
import com.example.weather.model.MetricValue;
import com.example.weather.model.QueryResponse;
import com.example.weather.model.SensorResult;
import com.example.weather.model.Statistic;
import com.example.weather.repository.SensorIdPage;
import com.example.weather.repository.WeatherRepository;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.DoubleSummaryStatistics;
import java.util.EnumMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

@Slf4j
@Service
public class WeatherService {
  private final WeatherValidator validator;
  private final SensorService sensorService;
  private final WeatherRepository repository;
  private final ExecutorService sensorQueryExecutor;

  public WeatherService(
      WeatherValidator validator,
      SensorService sensorService,
      WeatherRepository repository,
      ExecutorService sensorQueryExecutor) {
    this.validator = validator;
    this.sensorService = sensorService;
    this.repository = repository;
    this.sensorQueryExecutor = sensorQueryExecutor;
  }

  public void ingest(String sensorId, Instant timestamp, Map<Metric, Double> values) {
    validateIngest(sensorId, timestamp, values);
    repository.saveReading(sensorId, timestamp, values);
    log.debug("Stored {} for sensor {} at {}", values.keySet(), sensorId, timestamp);
  }

  public QueryResponse query(
      List<String> sensorIds, Set<Metric> metrics, Statistic statistic, LocalDate startDate, LocalDate endDate) {
    Instant now = Instant.now();
    endDate = endDateOrToday(startDate, endDate, now);
    validateQueryRequest(sensorIds, metrics, startDate, endDate, now);
    Set<String> uniqueSensorIds = new LinkedHashSet<>(sensorIds);
    log.debug("Query {} {} of {} from {} to {}", statistic, metrics, uniqueSensorIds, startDate, endDate);
    return new QueryResponse(querySensors(uniqueSensorIds, metrics, statistic, startDate, endDate), null);
  }

  public QueryResponse queryAll(
      Set<Metric> metrics,
      Statistic statistic,
      LocalDate startDate,
      LocalDate endDate,
      int pageSize,
      String startAfter) {

    Instant now = Instant.now();
    endDate = endDateOrToday(startDate, endDate, now);
    validator.validateQuery(metrics, startDate, endDate, now);

    SensorIdPage page = sensorService.listSensors(pageSize, startAfter);
    log.debug("Query all: {} {} of {} sensors after '{}' from {} to {}",
        statistic, metrics, page.sensorIds().size(), startAfter, startDate, endDate);
    List<SensorResult> results = querySensors(page.sensorIds(), metrics, statistic, startDate, endDate);

    return new QueryResponse(results, page.lastSensorId());
  }

  private void validateIngest(String sensorId, Instant timestamp, Map<Metric, Double> values) {
    validator.validateSensorId(sensorId);
    validator.validateReading(timestamp, values, Instant.now());
    ensureSensorExists(sensorId);
  }

  private void validateQueryRequest(
      List<String> sensorIds, Set<Metric> metrics, LocalDate startDate, LocalDate endDate, Instant now) {
    validator.validateSensorCount(sensorIds);
    sensorIds.forEach(validator::validateSensorId);
    validator.validateQuery(metrics, startDate, endDate, now);
    sensorIds.stream().distinct().forEach(this::ensureSensorExists);
  }

  private void ensureSensorExists(String sensorId) {
    if (!sensorService.isRegistered(sensorId)) {
      throw new SensorNotFoundException(sensorId);
    }
  }

  private static LocalDate endDateOrToday(LocalDate startDate, LocalDate endDate, Instant now) {
    return startDate != null && endDate == null ? LocalDate.ofInstant(now, ZoneOffset.UTC) : endDate;
  }

  private List<SensorResult> querySensors(
      Collection<String> sensorIds,
      Set<Metric> metrics,
      Statistic statistic,
      LocalDate startDate,
      LocalDate endDate) {

    List<CompletableFuture<SensorResult>> resultPerSensor = new ArrayList<>();
    for (String sensorId : sensorIds) {
      resultPerSensor.add(
          CompletableFuture.supplyAsync(
              () -> querySensorMetrics(sensorId, metrics, statistic, startDate, endDate),
              sensorQueryExecutor));
    }
    return resultPerSensor.stream().map(CompletableFuture::join).toList();
  }

  private SensorResult querySensorMetrics(
      String sensorId, Set<Metric> metrics, Statistic statistic, LocalDate startDate, LocalDate endDate) {

    Map<Metric, MetricValue> values = new EnumMap<>(Metric.class);

    if (startDate == null) {
      Map<Metric, Double> latest = latestPerMetric(sensorId, metrics);
      for (Metric metric : metrics) {
        Double value = latest.get(metric);
        values.put(metric, value == null ? MetricValue.noData() : new MetricValue(value, 1));
      }
    } else {
      Map<Metric, DoubleSummaryStatistics> totals = totalsPerMetric(sensorId, metrics, startDate, endDate);
      for (Metric metric : metrics) {
        DoubleSummaryStatistics total = totals.get(metric);
        values.put(
            metric,
            total == null
                ? MetricValue.noData()
                : new MetricValue(statistic.of(total), total.getCount()));
      }
    }
    return new SensorResult(sensorId, values);
  }

  private Map<Metric, Double> latestPerMetric(String sensorId, Set<Metric> metrics) {
    Map<Metric, Double> latest = new EnumMap<>(Metric.class);
    for (Metric metric : metrics) {
      repository
          .findLatest(sensorId, metric)
          .ifPresent(reading -> latest.put(metric, reading.getValue()));
    }
    return latest;
  }

  private Map<Metric, DoubleSummaryStatistics> totalsPerMetric(
      String sensorId, Set<Metric> metrics, LocalDate startDate, LocalDate endDate) {
    Instant rangeStart = startDate.atStartOfDay(ZoneOffset.UTC).toInstant();
    Instant rangeEnd = endDate.plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant();
    Map<Metric, DoubleSummaryStatistics> totals = new EnumMap<>(Metric.class);
    for (Metric metric : metrics) {
      DoubleSummaryStatistics total = new DoubleSummaryStatistics();
      for (ReadingEntity reading : repository.findReadings(sensorId, metric, rangeStart, rangeEnd)) {
        total.accept(reading.getValue());
      }
      if (total.getCount() > 0) {
        totals.put(metric, total);
      }
    }
    return totals;
  }
}
