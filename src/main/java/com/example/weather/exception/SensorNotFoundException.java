package com.example.weather.exception;

public class SensorNotFoundException extends RuntimeException {
  public SensorNotFoundException(String sensorId) {
    super("Unknown sensor: " + sensorId);
  }
}
