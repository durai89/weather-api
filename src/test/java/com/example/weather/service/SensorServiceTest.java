package com.example.weather.service;

import com.example.weather.entity.SensorEntity;
import com.example.weather.exception.BadRequestException;
import com.example.weather.exception.SensorAlreadyRegisteredException;
import com.example.weather.repository.SensorRepository;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class SensorServiceTest {

  @Mock
  SensorRepository repository;

  SensorService registry;

  final String id = "station-north-07";
  final Optional<SensorEntity> stored = Optional.of(new SensorEntity(id, 0L));

  @BeforeEach
  void setUp() {
    registry = new SensorService(repository, new WeatherValidator(Duration.ofDays(31), Duration.ofMinutes(1), 3), 3, 1_000);
  }

  @Test
  void shouldReturnTrueWhenSensorIsInDynamoDb() {
    when(repository.findSensor(id)).thenReturn(stored);
    assertTrue(registry.isRegistered(id));
  }

  @Test
  void shouldReturnFalseWhenSensorIsNotInDynamoDb() {
    when(repository.findSensor(id)).thenReturn(Optional.empty());
    assertFalse(registry.isRegistered(id));
  }

  @Test
  void shouldStoreSensorWhenRegisteringNewId() {
    when(repository.saveSensorIfAbsent(eq(id), any(Instant.class))).thenReturn(true);
    registry.register(id);
    verify(repository).saveSensorIfAbsent(eq(id), any(Instant.class));
  }

  @Test
  void shouldRejectWithoutReadingDynamoDbWhenRegisteringMalformedId() {
    assertThrows(BadRequestException.class, () -> registry.register("bad id"));
    assertThrows(BadRequestException.class, () -> registry.register(null));
    verifyNoInteractions(repository);
  }

  @Test
  void shouldThrowConflictWhenSensorIdAlreadyExists() {
    when(repository.saveSensorIfAbsent(eq(id), any(Instant.class))).thenReturn(false);
    assertThrows(SensorAlreadyRegisteredException.class, () -> registry.register(id));
  }

  @Test
  void shouldNotReadDynamoDbAgainWhenSensorWasAlreadyFound() {
    when(repository.findSensor(id)).thenReturn(stored);
    registry.isRegistered(id);
    clearInvocations(repository);

    assertTrue(registry.isRegistered(id));
    verifyNoInteractions(repository);
  }

  @Test
  void shouldReadDynamoDbAgainWhenSensorWasNotFound() {
    when(repository.findSensor(id)).thenReturn(Optional.empty()).thenReturn(stored);
    registry.isRegistered(id);
    clearInvocations(repository);

    assertTrue(registry.isRegistered(id));
    verify(repository).findSensor(id);
  }
}
