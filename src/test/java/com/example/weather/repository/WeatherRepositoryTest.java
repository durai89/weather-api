package com.example.weather.repository;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.example.weather.entity.ReadingEntity;
import com.example.weather.model.Metric;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import software.amazon.awssdk.enhanced.dynamodb.DynamoDbEnhancedClient;
import software.amazon.awssdk.enhanced.dynamodb.DynamoDbTable;
import software.amazon.awssdk.enhanced.dynamodb.TableMetadata;
import software.amazon.awssdk.enhanced.dynamodb.TableSchema;
import software.amazon.awssdk.enhanced.dynamodb.model.Page;
import software.amazon.awssdk.enhanced.dynamodb.model.PageIterable;
import software.amazon.awssdk.enhanced.dynamodb.model.QueryEnhancedRequest;
import software.amazon.awssdk.enhanced.dynamodb.model.TransactWriteItemsEnhancedRequest;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;

@ExtendWith(MockitoExtension.class)
class WeatherRepositoryTest {
  static final TableSchema<ReadingEntity> READING_SCHEMA = TableSchema.fromBean(ReadingEntity.class);
  static final String SENSOR_ID = "s1";
  static final String PARTITION_KEY_VALUE = ":AMZN_MAPPED_pk";
  static final String SORT_KEY_VALUE = ":AMZN_MAPPED_sk";

  @Mock
  DynamoDbEnhancedClient enhancedClient;

  @Mock
  DynamoDbTable<ReadingEntity> readingsTable;

  @Captor
  ArgumentCaptor<TransactWriteItemsEnhancedRequest> transactionCaptor;

  @Captor
  ArgumentCaptor<QueryEnhancedRequest> queryRequestCaptor;

  final Instant readingTime = Instant.now().minus(Duration.ofHours(1));

  WeatherRepository repository;

  @BeforeEach
  void setUp() {
    doReturn(readingsTable).when(enhancedClient).table(eq(WeatherRepository.READINGS_TABLE), any());
    lenient().when(readingsTable.query(any(QueryEnhancedRequest.class)))
        .thenReturn(PageIterable.create(() -> List.<Page<ReadingEntity>>of().iterator()));
    repository = new WeatherRepository(enhancedClient);
  }

  @Test
  void shouldPutOneItemPerMetricInOneTransactionWhenSavingReading() {
    when(readingsTable.tableSchema()).thenReturn(READING_SCHEMA);
    when(readingsTable.tableName()).thenReturn(WeatherRepository.READINGS_TABLE);

    repository.saveReading(SENSOR_ID, readingTime, Map.of(Metric.TEMPERATURE, 18.4, Metric.HUMIDITY, 70.0));

    verify(enhancedClient).transactWriteItems(transactionCaptor.capture());
    verify(readingsTable, never()).putItem(any(ReadingEntity.class));
    List<Map<String, AttributeValue>> savedItems =
        transactionCaptor.getValue().transactWriteItems().stream()
            .map(item -> item.put().item())
            .toList();
    Map<String, Double> valueByPartitionKey =
        savedItems.stream()
            .collect(Collectors.toMap(item -> item.get("pk").s(), item -> Double.parseDouble(item.get("value").n())));
    assertEquals(Map.of("s1#TEMPERATURE", 18.4, "s1#HUMIDITY", 70.0), valueByPartitionKey);

    String expectedSortKey = String.valueOf(readingTime.toEpochMilli());
    savedItems.forEach(item -> assertEquals(expectedSortKey, item.get("sk").n()));
  }

  @Test
  void shouldReadNewestItemWhenNoDateRangeSpecified() {
    repository.findLatest(SENSOR_ID, Metric.WIND_SPEED);

    QueryEnhancedRequest latestQuery = capturedQuery();
    assertEquals(1, latestQuery.limit());
    assertFalse(latestQuery.scanIndexForward());
    assertNull(latestQuery.filterExpression());
    assertFalse(keyCondition(latestQuery).contains(SORT_KEY_VALUE));

    Map<String, AttributeValue> keyValues = keyConditionValues(latestQuery);
    assertEquals("s1#WIND_SPEED", keyValues.get(PARTITION_KEY_VALUE).s());
  }

  @Test
  void shouldQueryExactlyTheRequestedRangeWhenDateRangeIsGiven() {
    Instant thirtyDaysAgo = Instant.now().minus(Duration.ofDays(30));
    Instant rangeEnd = Instant.now();

    repository.findReadings(SENSOR_ID, Metric.PRESSURE, thirtyDaysAgo, rangeEnd);

    QueryEnhancedRequest rangeQuery = capturedQuery();
    assertNull(rangeQuery.filterExpression());
    Map<String, AttributeValue> keyValues = keyConditionValues(rangeQuery);
    assertEquals("s1#PRESSURE", keyValues.get(PARTITION_KEY_VALUE).s());
    List<Long> sortKeyBounds =
        keyValues.values().stream()
            .filter(value -> value.n() != null)
            .map(value -> Long.parseLong(value.n()))
            .sorted()
            .toList();
    long lowerBound = sortKeyBounds.get(0);
    long upperBound = sortKeyBounds.get(1);
    assertEquals(thirtyDaysAgo.toEpochMilli(), lowerBound);
    assertEquals(rangeEnd.toEpochMilli() - 1, upperBound);
  }

  private static String keyCondition(QueryEnhancedRequest request) {
    return request.queryConditional().expression(READING_SCHEMA, TableMetadata.primaryIndexName()).expression();
  }

  private static Map<String, AttributeValue> keyConditionValues(QueryEnhancedRequest request) {
    return request
        .queryConditional()
        .expression(READING_SCHEMA, TableMetadata.primaryIndexName())
        .expressionValues();
  }

  private QueryEnhancedRequest capturedQuery() {
    verify(readingsTable).query(queryRequestCaptor.capture());
    return queryRequestCaptor.getValue();
  }
}
