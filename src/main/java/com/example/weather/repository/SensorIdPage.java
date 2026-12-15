package com.example.weather.repository;

import java.util.List;

public record SensorIdPage(List<String> sensorIds, String lastSensorId) {}
