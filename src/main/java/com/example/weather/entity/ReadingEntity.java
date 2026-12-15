package com.example.weather.entity;

import com.example.weather.model.Metric;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.Getter;
import lombok.NoArgsConstructor;
import software.amazon.awssdk.enhanced.dynamodb.mapper.annotations.DynamoDbAttribute;
import software.amazon.awssdk.enhanced.dynamodb.mapper.annotations.DynamoDbBean;
import software.amazon.awssdk.enhanced.dynamodb.mapper.annotations.DynamoDbPartitionKey;
import software.amazon.awssdk.enhanced.dynamodb.mapper.annotations.DynamoDbSortKey;

@Data
@NoArgsConstructor
@AllArgsConstructor
@DynamoDbBean
public class ReadingEntity {

  @Getter(onMethod_ = {@DynamoDbPartitionKey, @DynamoDbAttribute("pk")})
  private String sensorMetricKey;

  @Getter(onMethod_ = {@DynamoDbSortKey, @DynamoDbAttribute("sk")})
  private Long timestamp;

  private Double value;

  public static ReadingEntity of(
      String sensorId, Metric metric, long timestamp, double value) {
    return new ReadingEntity(sensorMetricKey(sensorId, metric), timestamp, value);
  }

  public static String sensorMetricKey(String sensorId, Metric metric) {
    return sensorId + "#" + metric.name();
  }
}
