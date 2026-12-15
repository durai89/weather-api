package com.example.weather.repository;

import com.example.weather.entity.ReadingEntity;
import com.example.weather.model.Metric;

import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import org.springframework.stereotype.Repository;
import software.amazon.awssdk.enhanced.dynamodb.DynamoDbEnhancedClient;
import software.amazon.awssdk.enhanced.dynamodb.DynamoDbTable;
import software.amazon.awssdk.enhanced.dynamodb.Key;
import software.amazon.awssdk.enhanced.dynamodb.TableSchema;
import software.amazon.awssdk.enhanced.dynamodb.model.QueryConditional;
import software.amazon.awssdk.enhanced.dynamodb.model.QueryEnhancedRequest;
import software.amazon.awssdk.enhanced.dynamodb.model.TransactWriteItemsEnhancedRequest;

@Repository
public class WeatherRepository {
  static final String READINGS_TABLE = "WeatherRaw";

  private final DynamoDbEnhancedClient client;
  private final DynamoDbTable<ReadingEntity> readings;

  public WeatherRepository(DynamoDbEnhancedClient client) {
    this.client = client;
    readings = client.table(READINGS_TABLE, TableSchema.fromBean(ReadingEntity.class));
  }

  public void saveReading(String sensorId, Instant timestamp, Map<Metric, Double> values) {
    TransactWriteItemsEnhancedRequest.Builder transaction =
        TransactWriteItemsEnhancedRequest.builder();
    values.forEach(
        (metric, value) ->
            transaction.addPutItem(
                readings, ReadingEntity.of(sensorId, metric, timestamp.toEpochMilli(), value)));
    client.transactWriteItems(transaction.build());
  }

  public Iterable<ReadingEntity> findReadings(
      String sensorId, Metric metric, Instant rangeStart, Instant rangeEnd) {

    long first = rangeStart.toEpochMilli();
    long last = rangeEnd.toEpochMilli() - 1;

    QueryEnhancedRequest request =
        QueryEnhancedRequest.builder()
            .queryConditional(
                QueryConditional.sortBetween(
                    keyOf(ReadingEntity.sensorMetricKey(sensorId, metric), first),
                    keyOf(ReadingEntity.sensorMetricKey(sensorId, metric), last)))
            .build();

    return readings.query(request).items();
  }

  public Optional<ReadingEntity> findLatest(String sensorId, Metric metric) {
    QueryEnhancedRequest request =
        QueryEnhancedRequest.builder()
            .queryConditional(
                QueryConditional.keyEqualTo(keyOf(ReadingEntity.sensorMetricKey(sensorId, metric))))
            .scanIndexForward(false)
            .limit(1)
            .build();
    return readings.query(request).items().stream().findFirst();
  }

  private static Key keyOf(String partition) {
    return Key.builder().partitionValue(partition).build();
  }

  private static Key keyOf(String partition, long sortKey) {
    return Key.builder().partitionValue(partition).sortValue(sortKey).build();
  }
}
