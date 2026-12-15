package com.example.weather.service;

import com.example.weather.entity.ReadingEntity;
import com.example.weather.entity.SensorEntity;
import com.example.weather.exception.BadRequestException;
import com.example.weather.exception.SensorNotFoundException;
import com.example.weather.model.Metric;
import com.example.weather.model.MetricValue;
import com.example.weather.model.QueryResponse;
import com.example.weather.model.SensorResult;
import com.example.weather.model.Statistic;
import com.example.weather.repository.SensorIdPage;
import com.example.weather.repository.SensorRepository;
import com.example.weather.repository.WeatherRepository;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class WeatherServiceTest {

  @Mock
  WeatherRepository repository;

  @Mock
  SensorRepository sensorRepository;

  SensorService sensorService;

  WeatherService service;

  final String id = "station-north-07";
  final Map<Metric, Double> validMetrics = Map.of(Metric.TEMPERATURE, 18.0);

  @BeforeEach
  void setUp() {
    WeatherValidator validator = new WeatherValidator(Duration.ofDays(31), Duration.ofMinutes(1), 3);
    sensorService = new SensorService(sensorRepository, validator, 3, 1_000);
    service = new WeatherService(validator, sensorService, repository, Executors.newVirtualThreadPerTaskExecutor());
  }

  @Test
  void shouldRejectBeforeTouchingStoreWhenReadingIsInvalid() {
    assertThrows(BadRequestException.class, () -> service.ingest(id, null, validMetrics));
    verifyNoInteractions(repository, sensorRepository);
  }

  @Test
  void shouldSaveReadingWhenReadingIsValid() {
    when(sensorRepository.findSensor(id)).thenReturn(Optional.of(new SensorEntity(id, 0L)));
    Instant now = Instant.now();
    service.ingest(id, now, validMetrics);
    verify(repository).saveReading(id, now, validMetrics);
  }

  @Test
  void shouldThrowNotFoundWhenIngestingForUnknownSensor() {
    when(sensorRepository.findSensor(id)).thenReturn(Optional.empty());
    assertThrows(SensorNotFoundException.class, () -> service.ingest(id, Instant.now(), validMetrics));
    verify(repository, never()).saveReading(any(), any(), any());
  }

  @Test
  void shouldReadNewestValuePerMetricWhenNoDateRangeIsGiven() {
    when(sensorRepository.findSensor(id)).thenReturn(Optional.of(new SensorEntity(id, 0L)));
    when(repository.findLatest(id, Metric.TEMPERATURE))
        .thenReturn(Optional.of(ReadingEntity.of(id, Metric.TEMPERATURE, 3, 21.0)));
    when(repository.findLatest(id, Metric.HUMIDITY))
        .thenReturn(Optional.of(ReadingEntity.of(id, Metric.HUMIDITY, 1, 55.0)));

    QueryResponse response =
        service.query(
            List.of(id), Set.of(Metric.TEMPERATURE, Metric.HUMIDITY), Statistic.AVG, null, null);

    assertEquals(
        List.of(
            new SensorResult(
                id,
                Map.of(
                    Metric.TEMPERATURE, new MetricValue(21.0, 1),
                    Metric.HUMIDITY, new MetricValue(55.0, 1)))),
        response.getResults());
    verify(repository, never()).findLatest(id, Metric.PRESSURE);
  }

  @Test
  void shouldAggregateReadingsOfDaysWhenDateRangeIsGiven() {
    when(sensorRepository.findSensor(id)).thenReturn(Optional.of(new SensorEntity(id, 0L)));
    LocalDate day = LocalDate.now(ZoneOffset.UTC).minusDays(1);
    Instant start = day.atStartOfDay(ZoneOffset.UTC).toInstant();
    Instant end = start.plus(Duration.ofDays(2));
    long ms = start.toEpochMilli();
    when(repository.findReadings(id, Metric.TEMPERATURE, start, end))
        .thenReturn(
            List.of(
                ReadingEntity.of(id, Metric.TEMPERATURE, ms, 10.0),
                ReadingEntity.of(id, Metric.TEMPERATURE, ms + 1, 30.0)));

    QueryResponse response =
        service.query(List.of(id), Set.of(Metric.TEMPERATURE), Statistic.AVG, day, day.plusDays(1));

    assertEquals(
        List.of(new SensorResult(id, Map.of(Metric.TEMPERATURE, new MetricValue(20.0, 2)))),
        response.getResults());

    assertNull(response.getNextStartAfter());
    verify(repository, never()).findReadings(eq(id), eq(Metric.HUMIDITY), any(), any());
  }

  @Test
  void shouldReturnNoDataPerMetricWhenSensorHasNoReadings() {
    when(sensorRepository.findSensor(id)).thenReturn(Optional.of(new SensorEntity(id, 0L)));
    when(repository.findLatest(eq(id), any())).thenReturn(Optional.empty());

    QueryResponse response =
        service.query(
            List.of(id), Set.of(Metric.HUMIDITY, Metric.TEMPERATURE), Statistic.AVG, null, null);

    assertEquals(
        List.of(
            new SensorResult(
                id,
                Map.of(
                    Metric.TEMPERATURE, MetricValue.noData(),
                    Metric.HUMIDITY, MetricValue.noData()))),
        response.getResults());
  }

  @Test
  void shouldReturnNoDataWhenMetricHasNoReadingsInRange() {
    when(sensorRepository.findSensor(id)).thenReturn(Optional.of(new SensorEntity(id, 0L)));
    LocalDate day = LocalDate.now(ZoneOffset.UTC).minusDays(1);
    when(repository.findReadings(eq(id), any(), any(), any())).thenReturn(List.of());
    when(repository.findReadings(eq(id), eq(Metric.TEMPERATURE), any(), any()))
        .thenReturn(List.of(ReadingEntity.of(id, Metric.TEMPERATURE, 1, 10.0)));

    QueryResponse response =
        service.query(
            List.of(id), Set.of(Metric.TEMPERATURE, Metric.HUMIDITY), Statistic.MAX, day, day);

    assertEquals(
        List.of(
            new SensorResult(
                id,
                Map.of(
                    Metric.TEMPERATURE, new MetricValue(10.0, 1),
                    Metric.HUMIDITY, MetricValue.noData()))),
        response.getResults());
  }

  @Test
  void shouldPageThroughAllSensors() {
    Set<Metric> metrics = Set.of(Metric.TEMPERATURE);
    when(sensorRepository.listSensorIds(3, null)).thenReturn(new SensorIdPage(List.of("a", "b", "c"), "c"));
    when(sensorRepository.listSensorIds(1, "c")).thenReturn(new SensorIdPage(List.of("d"), null));
    when(repository.findLatest(any(), any())).thenReturn(Optional.empty());

    QueryResponse firstPage = service.queryAll(metrics, Statistic.AVG, null, null, 1_000, "");
    assertEquals(List.of("a", "b", "c"), sensorIds(firstPage));
    assertEquals("c", firstPage.getNextStartAfter());

    QueryResponse lastPage = service.queryAll(metrics, Statistic.AVG, null, null, 0, "c");
    assertEquals(List.of("d"), sensorIds(lastPage));
    assertNull(lastPage.getNextStartAfter());
  }

  @Test
  void shouldRejectWithoutReadingDynamoDbWhenIdsAreMalformed() {
    String incorrectSensorId = "x".repeat(3000);
    assertThrows(BadRequestException.class, () -> service.ingest("s 1", Instant.now(), validMetrics));
    assertThrows(BadRequestException.class, () -> service.ingest(incorrectSensorId, Instant.now(), validMetrics));
    assertThrows(
        BadRequestException.class,
        () -> service.query(List.of(""), Set.of(Metric.TEMPERATURE), Statistic.AVG, null, null));
    assertThrows(
        BadRequestException.class,
        () -> service.queryAll(Set.of(Metric.TEMPERATURE), Statistic.AVG, null, null, 3, incorrectSensorId));
    verifyNoInteractions(repository, sensorRepository);
  }

  @Test
  void shouldCheckAllSensorsBeforeReading() {
    when(sensorRepository.findSensor("a")).thenReturn(Optional.of(new SensorEntity("a", 0L)));
    when(sensorRepository.findSensor("b")).thenReturn(Optional.empty());
    assertThrows(
        SensorNotFoundException.class,
        () ->
            service.query(List.of("a", "b"), Set.of(Metric.TEMPERATURE), Statistic.AVG, null, null));
    verify(repository, never()).findLatest(any(), any());
  }

  private static List<String> sensorIds(QueryResponse response) {
    return response.getResults().stream().map(SensorResult::getSensorId).toList();
  }
}
