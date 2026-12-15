package com.example.weather.repository;

import com.example.weather.entity.SensorEntity;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.stereotype.Repository;
import software.amazon.awssdk.enhanced.dynamodb.DynamoDbEnhancedClient;
import software.amazon.awssdk.enhanced.dynamodb.DynamoDbTable;
import software.amazon.awssdk.enhanced.dynamodb.Expression;
import software.amazon.awssdk.enhanced.dynamodb.Key;
import software.amazon.awssdk.enhanced.dynamodb.TableSchema;
import software.amazon.awssdk.enhanced.dynamodb.model.Page;
import software.amazon.awssdk.enhanced.dynamodb.model.PutItemEnhancedRequest;
import software.amazon.awssdk.enhanced.dynamodb.model.ScanEnhancedRequest;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;
import software.amazon.awssdk.services.dynamodb.model.ConditionalCheckFailedException;

@Repository
public class SensorRepository {
  static final String SENSORS_TABLE = "WeatherSensors";

  private static final Expression ONLY_IF_NEW =
      Expression.builder().expression("attribute_not_exists(pk)").build();

  private final DynamoDbTable<SensorEntity> sensors;

  public SensorRepository(DynamoDbEnhancedClient client) {
    sensors = client.table(SENSORS_TABLE, TableSchema.fromBean(SensorEntity.class));
  }

  public boolean saveSensorIfAbsent(String sensorId, Instant registeredAt) {
    SensorEntity sensor = new SensorEntity(sensorId, registeredAt.toEpochMilli());
    PutItemEnhancedRequest<SensorEntity> request =
        PutItemEnhancedRequest.builder(SensorEntity.class)
            .item(sensor)
            .conditionExpression(ONLY_IF_NEW)
            .build();
    try {
      sensors.putItem(request);
      return true;
    } catch (ConditionalCheckFailedException alreadyExists) {
      return false;
    }
  }

  public Optional<SensorEntity> findSensor(String sensorId) {
    return Optional.ofNullable(sensors.getItem(keyOf(sensorId)));
  }

  public SensorIdPage listSensorIds(int pageSize, String startAfter) {

    ScanEnhancedRequest.Builder request =
        ScanEnhancedRequest.builder()
            .attributesToProject("pk")
            .limit(pageSize);

    if (startAfter != null) {
      request.exclusiveStartKey(Map.of("pk", AttributeValue.fromS(startAfter)));
    }

    Page<SensorEntity> page = sensors.scan(request.build()).iterator().next();
    List<String> sensorIds = new ArrayList<>();
    for (SensorEntity sensor : page.items()) {
      sensorIds.add(sensor.getSensorId());
    }
    Map<String, AttributeValue> lastKey = page.lastEvaluatedKey();
    String lastSensorId = lastKey == null || lastKey.isEmpty() ? null : lastKey.get("pk").s();
    return new SensorIdPage(sensorIds, lastSensorId);
  }

  private static Key keyOf(String partition) {
    return Key.builder().partitionValue(partition).build();
  }
}
