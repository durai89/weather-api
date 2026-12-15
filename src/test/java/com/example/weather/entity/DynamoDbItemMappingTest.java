package com.example.weather.entity;

import com.example.weather.model.Metric;

import static org.junit.jupiter.api.Assertions.*;

import java.util.Map;
import org.junit.jupiter.api.Test;
import software.amazon.awssdk.enhanced.dynamodb.TableSchema;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;

class DynamoDbItemMappingTest {

  @Test
  void shouldMapSensorIdToPk() {
    SensorEntity sensor = new SensorEntity("s1", 1000L);
    Map<String, AttributeValue> item = toItem(SensorEntity.class, sensor);
    assertEquals("s1", item.get("pk").s());
    assertEquals("1000", item.get("registeredAt").n());
    assertEquals(sensor, fromItem(SensorEntity.class, item));
  }

  @Test
  void shouldKeyReadingBySensorMetricAndTimeWhenSerializingReading() {
    ReadingEntity reading = ReadingEntity.of("s1", Metric.TEMPERATURE, 1765533600000L, 18.5);
    Map<String, AttributeValue> item = toItem(ReadingEntity.class, reading);
    assertEquals("s1#TEMPERATURE", item.get("pk").s());
    assertEquals("1765533600000", item.get("sk").n());
    assertEquals("18.5", item.get("value").n());
    assertEquals(reading, fromItem(ReadingEntity.class, item));
  }

  static <T> Map<String, AttributeValue> toItem(Class<T> type, T entity) {
    return TableSchema.fromBean(type).itemToMap(entity, true);
  }

  static <T> T fromItem(Class<T> type, Map<String, AttributeValue> item) {
    return TableSchema.fromBean(type).mapToItem(item);
  }
}
