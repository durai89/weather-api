package com.example.weather.service;

import com.example.weather.exception.SensorAlreadyRegisteredException;
import com.example.weather.repository.SensorIdPage;
import com.example.weather.repository.SensorRepository;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import java.time.Instant;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

@Slf4j
@Service
public class SensorService {
  private final SensorRepository repository;
  private final WeatherValidator validator;
  private final int maxPageSize;
  private final Cache<String, Boolean> cachedIds;

  public SensorService(
      SensorRepository repository,
      WeatherValidator validator,
      @Value("${weather.query.max-sensors}") int maxPageSize,
      @Value("${sensors.cache-max-size}") long cacheMaxSize) {
    this.repository = repository;
    this.validator = validator;
    this.maxPageSize = maxPageSize;
    this.cachedIds = Caffeine.newBuilder().maximumSize(cacheMaxSize).build();
  }

  public void register(String sensorId) {
    validator.validateSensorId(sensorId);
    boolean created = repository.saveSensorIfAbsent(sensorId, Instant.now());
    if (!created) {
      throw new SensorAlreadyRegisteredException(sensorId);
    }
    cachedIds.put(sensorId, Boolean.TRUE);
    log.info("Registered sensor {}", sensorId);
  }

  public SensorIdPage listSensors(int pageSize, String startAfter) {
    String resumeAfter = startAfter == null || startAfter.isBlank() ? null : startAfter;
    if (resumeAfter != null) {
      validator.validateSensorId(resumeAfter);
    }
    return repository.listSensorIds(Math.clamp(pageSize, 1, maxPageSize), resumeAfter);
  }

  public boolean isRegistered(String sensorId) {
    if (sensorId.isBlank()) {
      return false;
    }
    if (cachedIds.getIfPresent(sensorId) != null) {
      return true;
    }
    boolean registered = repository.findSensor(sensorId).isPresent();
    log.debug("Sensor {} not cached; registered in DynamoDB: {}", sensorId, registered);
    if (registered) {
      cachedIds.put(sensorId, Boolean.TRUE);
    }
    return registered;
  }
}
