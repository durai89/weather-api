package com.example.weather.model;

public enum Metric {
  TEMPERATURE("°C", -100, 100),
  HUMIDITY("%", 0, 100),
  WIND_SPEED("m/s", 0, 150),
  PRESSURE("hPa", 800, 1100);

  private final String unit;
  private final double min;
  private final double max;

  Metric(String unit, double min, double max) {
    this.unit = unit;
    this.min = min;
    this.max = max;
  }

  public String unit() {
    return unit;
  }

  public double min() {
    return min;
  }

  public double max() {
    return max;
  }

  public boolean isInRange(double value) {
    return value >= min && value <= max;
  }
}
