package com.example.weather.service;

import com.example.weather.exception.BadRequestException;
import com.example.weather.model.Metric;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class WeatherValidator {

  private static final Pattern SENSOR_ID = Pattern.compile("[A-Za-z0-9_-]{1,64}");

  private static final Pattern CONTROL_CHARS = Pattern.compile("\\p{Cntrl}");

  private static final int MAX_ECHO_LENGTH = 64;

  private static final int MAX_RANGE_DAYS = 31;

  private final Duration maxLateness;
  private final Duration maxClockSkew;
  private final int maxSensorsPerQuery;

  public WeatherValidator(
      @Value("${weather.ingest.max-lateness}") Duration maxLateness,
      @Value("${weather.ingest.max-clock-skew}") Duration maxClockSkew,
      @Value("${weather.query.max-sensors}") int maxSensorsPerQuery) {
    this.maxLateness = maxLateness;
    this.maxClockSkew = maxClockSkew;
    this.maxSensorsPerQuery = maxSensorsPerQuery;
  }

  public void validateSensorId(String sensorId) {
    if (sensorId == null || !SENSOR_ID.matcher(sensorId).matches()) {
      throw new BadRequestException(
          "Invalid sensorId '" + safeForMessage(sensorId) + "': expected 1-64 letters, digits, '-' or '_'");
    }
  }

  static String safeForMessage(String input) {
    if (input == null) {
      return "null";
    }
    String cleaned = CONTROL_CHARS.matcher(input).replaceAll("?");
    return cleaned.length() > MAX_ECHO_LENGTH
        ? cleaned.substring(0, MAX_ECHO_LENGTH) + "..."
        : cleaned;
  }

  public void validateReading(Instant timestamp, Map<Metric, Double> values, Instant now) {
    if (timestamp == null) {
      throw new BadRequestException("timestamp is required");
    }
    if (timestamp.isAfter(now.plus(maxClockSkew))) {
      throw new BadRequestException(
          "Timestamp " + timestamp + " is more than " + maxClockSkew.toSeconds() + "s in the future");
    }
    if (timestamp.isBefore(now.minus(maxLateness))) {
      throw new BadRequestException(
          "Timestamp " + timestamp + " is more than " + maxLateness.toHours() + "h old");
    }
    if (values == null || values.isEmpty()) {
      throw new BadRequestException("At least one metric is required");
    }
    values.forEach(
        (metric, value) -> {
          if (value == null) {
            throw new BadRequestException(metric + " value is required");
          }
          if (!metric.isInRange(value)) {
            throw new BadRequestException(
                metric + " value " + value + " is outside [" + metric.min() + ", " + metric.max()
                    + "] " + metric.unit());
          }
        });
  }

  public void validateSensorCount(List<String> sensorIds) {
    int distinct = new HashSet<>(sensorIds).size();
    if (distinct > maxSensorsPerQuery) {
      throw new BadRequestException(
          "At most " + maxSensorsPerQuery + " sensors per query, got " + distinct);
    }
  }

  public void validateQuery(
      Set<Metric> metrics, LocalDate startDate, LocalDate endDate, Instant now) {
    if (metrics == null || metrics.isEmpty()) {
      throw new BadRequestException(
          "At least one metric is required, e.g. metrics=TEMPERATURE,HUMIDITY");
    }

    if (startDate == null && endDate == null) {
      return; // latest values
    }

    if (startDate == null) {
      throw new BadRequestException(
          "endDate (" + endDate + ") needs a startDate (UTC date, yyyy-MM-dd); give startDate alone "
              + "for a range up to today, or neither for the latest values");
    }

    if (startDate.isAfter(endDate)) {
      throw new BadRequestException(
          "startDate (" + startDate + ") must be on or before endDate ("
              + endDate + ")");
    }

    LocalDate today = LocalDate.ofInstant(now, ZoneOffset.UTC);
    if (endDate.isAfter(today)) {
      throw new BadRequestException(
          "endDate (" + endDate + ") must not be after today (" + today + ", UTC)");
    }

    long days = ChronoUnit.DAYS.between(startDate, endDate) + 1;
    if (days > MAX_RANGE_DAYS) {
      throw new BadRequestException(
          "Date range " + startDate + " to " + endDate + " covers " + days
              + " days; at most " + MAX_RANGE_DAYS + " days (inclusive) are allowed");
    }
  }
}
