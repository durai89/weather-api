package com.example.weather.model;

import java.util.DoubleSummaryStatistics;

public enum Statistic {
  MIN,
  MAX,
  SUM,
  AVG;

  public double of(DoubleSummaryStatistics total) {
    return switch (this) {
      case MIN -> total.getMin();
      case MAX -> total.getMax();
      case SUM -> total.getSum();
      case AVG -> total.getAverage();
    };
  }
}
