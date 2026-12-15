package com.example.weather.exception;

public class SensorAlreadyRegisteredException extends RuntimeException {
  public SensorAlreadyRegisteredException(String sensorId) {
    super("Sensor already registered: " + sensorId);
  }
}
