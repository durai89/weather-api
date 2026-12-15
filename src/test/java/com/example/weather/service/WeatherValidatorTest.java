package com.example.weather.service;

import com.example.weather.exception.BadRequestException;
import com.example.weather.model.Metric;

import static org.junit.jupiter.api.Assertions.*;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

class WeatherValidatorTest {

  static final Duration MAX_LATENESS = Duration.ofDays(31);
  static final Duration MAX_CLOCK_SKEW = Duration.ofMinutes(1);

  final WeatherValidator validator = new WeatherValidator(MAX_LATENESS, MAX_CLOCK_SKEW, 3);

  final Instant now = Instant.parse("2026-12-12T10:05:00Z");

  final LocalDate today = LocalDate.ofInstant(now, ZoneOffset.UTC);

  final Map<Metric, Double> temp = Map.of(Metric.TEMPERATURE, 18.0);

  @ParameterizedTest
  @ValueSource(strings = {"3f2b8c1e-9a4d-4e6f-8b7a-1c2d3e4f5a6b", "s1", "Station_North-07"})
  void shouldAcceptWhenSensorIdIsWellFormed(String sensorId) {
    assertDoesNotThrow(() -> validator.validateSensorId(sensorId));
  }

  @ParameterizedTest
  @NullAndEmptySource
  @ValueSource(strings = {"a b", "s/1", "s1#", "é"})
  void shouldRejectWhenSensorIdIsMalformed(String sensorId) {
    assertThrows(BadRequestException.class, () -> validator.validateSensorId(sensorId));
  }

  @Test
  void shouldStripControlCharactersAndTruncateWhenEchoingInvalidSensorId() {
    BadRequestException forgedLogLine =
        assertThrows(
            BadRequestException.class, () -> validator.validateSensorId("s1\r\nERROR fake entry"));
    assertFalse(forgedLogLine.getMessage().contains("\n"));
    assertFalse(forgedLogLine.getMessage().contains("\r"));
    assertTrue(forgedLogLine.getMessage().contains("s1??ERROR fake entry"));

    BadRequestException tooLong =
        assertThrows(BadRequestException.class, () -> validator.validateSensorId("x".repeat(1000)));
    assertTrue(tooLong.getMessage().contains("x".repeat(64) + "..."));
    assertFalse(tooLong.getMessage().contains("x".repeat(65)));
  }

  @Test
  void shouldRejectWhenSensorIdIsLongerThan64Characters() {
    assertDoesNotThrow(() -> validator.validateSensorId("x".repeat(64)));
    assertThrows(BadRequestException.class, () -> validator.validateSensorId("x".repeat(65)));
  }

  @Test
  void shouldRejectWhenReadingHasNoTimestamp() {
    assertThrows(
        BadRequestException.class, () -> validator.validateReading(null, temp, now));
  }

  @Test
  void shouldRejectWhenMetricsAreMissingOrNull() {
    Map<Metric, Double> temperatureWithoutValue = new HashMap<>();
    temperatureWithoutValue.put(Metric.TEMPERATURE, null);
    assertThrows(
        BadRequestException.class, () -> validator.validateReading(now, null, now));
    assertThrows(
        BadRequestException.class, () -> validator.validateReading(now, Map.of(), now));
    assertThrows(
        BadRequestException.class, () -> validator.validateReading(now, temperatureWithoutValue, now));
  }

  @ParameterizedTest
  @EnumSource(Metric.class)
  void shouldAcceptBoundsAndRejectJustOutsideWhenValidatingValue(Metric metric) {
    assertDoesNotThrow(() -> validator.validateReading(now, Map.of(metric, metric.min()), now));
    assertDoesNotThrow(() -> validator.validateReading(now, Map.of(metric, metric.max()), now));
    assertThrows(
        BadRequestException.class,
        () -> validator.validateReading(now, Map.of(metric, Math.nextDown(metric.min())), now));
    assertThrows(
        BadRequestException.class,
        () -> validator.validateReading(now, Map.of(metric, Math.nextUp(metric.max())), now));
  }

  @Test
  void shouldAcceptTimestampsWithinLatenessAndClockSkewAndRejectBeyond() {
    Instant oldestAccepted = now.minus(MAX_LATENESS);
    Instant newestAccepted = now.plus(MAX_CLOCK_SKEW);
    assertDoesNotThrow(() -> validator.validateReading(oldestAccepted, temp, now));
    assertDoesNotThrow(() -> validator.validateReading(newestAccepted, temp, now));
    assertThrows(
        BadRequestException.class,
        () -> validator.validateReading(oldestAccepted.minusMillis(1), temp, now));
    assertThrows(
        BadRequestException.class,
        () -> validator.validateReading(newestAccepted.plusMillis(1), temp, now));
  }

  @Test
  void shouldRejectWhenQueryHasNoMetrics() {
    assertThrows(
        BadRequestException.class, () -> validator.validateQuery(Set.of(), null, null, now));
  }

  @Test
  void shouldRejectWhenDateRangeIsInvalid() {
    Set<Metric> metrics = Set.of(Metric.TEMPERATURE);
    assertDoesNotThrow(() -> validator.validateQuery(metrics, null, null, now));
    assertDoesNotThrow(() -> validator.validateQuery(metrics, today.minusDays(30), today, now));

    assertThrows(
        BadRequestException.class, () -> validator.validateQuery(metrics, null, today, now));
    assertThrows(
        BadRequestException.class,
        () -> validator.validateQuery(metrics, today, today.minusDays(1), now));
    assertThrows(
        BadRequestException.class,
        () -> validator.validateQuery(metrics, today, today.plusDays(1), now));
    assertThrows(
        BadRequestException.class,
        () -> validator.validateQuery(metrics, today.minusDays(31), today, now));
  }

  @Test
  void shouldRejectWhenTooManyDistinctSensorsAreRequested() {
    assertDoesNotThrow(() -> validator.validateSensorCount(List.of("a", "b", "c", "a")));
    assertThrows(
        BadRequestException.class, () -> validator.validateSensorCount(List.of("a", "b", "c", "d")));
  }
}
