package com.example.weather;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.amazonaws.services.dynamodbv2.local.main.ServerRunner;
import com.amazonaws.services.dynamodbv2.local.server.DynamoDBProxyServer;
import com.jayway.jsonpath.JsonPath;
import tools.jackson.databind.json.JsonMapper;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.util.TestSocketUtils;
import org.springframework.test.web.servlet.ResultActions;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeDefinition;
import software.amazon.awssdk.services.dynamodb.model.BillingMode;
import software.amazon.awssdk.services.dynamodb.model.KeySchemaElement;
import software.amazon.awssdk.services.dynamodb.model.KeyType;
import software.amazon.awssdk.services.dynamodb.model.ScalarAttributeType;

@SpringBootTest
@AutoConfigureMockMvc
class WeatherApiIntegrationTest {
  private static final String API = "/weather/v1";
  private static final String REGION = "eu-west-1";
  private static final String SENSOR_ID = "station-north-07";
  private static final String UNREGISTERED_SENSOR_ID = "never-registered";
  private static final DynamoDBProxyServer DYNAMODB;
  private static final URI ENDPOINT;

  static {
    // DynamoDB Local accepts any credentials; the app's default provider chain reads these.
    System.setProperty("aws.accessKeyId", "test");
    System.setProperty("aws.secretAccessKey", "test");
    try {
      int port = TestSocketUtils.findAvailableTcpPort();
      DYNAMODB =
          ServerRunner.createServerFromCommandLineArgs(
              new String[] {"-inMemory", "-port", Integer.toString(port)});
      DYNAMODB.start();
      ENDPOINT = URI.create("http://localhost:" + port);
    } catch (Exception e) {
      throw new ExceptionInInitializerError(e);
    }
  }

  @DynamicPropertySource
  static void dynamoDb(DynamicPropertyRegistry registry) {
    registry.add("aws.dynamodb.endpoint", ENDPOINT::toString);
    registry.add("aws.region", () -> REGION);
  }

  @AfterAll
  static void stopDynamoDb() throws Exception {
    DYNAMODB.stop();
  }

  @Autowired
  MockMvc mvc;

  @Autowired
  JsonMapper json;

  final DynamoDbClient dynamo =
      DynamoDbClient.builder()
          .endpointOverride(ENDPOINT)
          .region(Region.of(REGION))
          .credentialsProvider(
              StaticCredentialsProvider.create(AwsBasicCredentials.create("test", "test")))
          .build();

  final Instant now = Instant.now();
  final LocalDate today = LocalDate.now(ZoneOffset.UTC);

  @BeforeEach
  void freshTables() {
    for (String table : dynamo.listTables().tableNames()) {
      dynamo.deleteTable(b -> b.tableName(table));
    }
    dynamo.createTable(
        b ->
            b.tableName("WeatherSensors")
                .attributeDefinitions(attribute("pk", ScalarAttributeType.S))
                .keySchema(key("pk", KeyType.HASH))
                .billingMode(BillingMode.PAY_PER_REQUEST));

    dynamo.createTable(
        b ->
            b.tableName("WeatherRaw")
                .attributeDefinitions(
                    attribute("pk", ScalarAttributeType.S), attribute("sk", ScalarAttributeType.N))
                .keySchema(key("pk", KeyType.HASH), key("sk", KeyType.RANGE))
                .billingMode(BillingMode.PAY_PER_REQUEST));
  }

  @Test
  void shouldReturnCreatedWhenRegisteringANewSensor() throws Exception {
    register(SENSOR_ID).andExpect(status().isCreated());
  }

  @Test
  void shouldReturnConflictWhenSensorIdAlreadyExists() throws Exception {
    register(SENSOR_ID).andExpect(status().isCreated());
    register(SENSOR_ID)
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.status").value(409));
  }

  @Test
  void shouldReturnProblemDetailWhenSensorIdIsMalformed() throws Exception {
    register("bad id")
        .andExpect(status().isBadRequest())
        .andExpect(header().string("Content-Type", "application/problem+json"))
        .andExpect(
            jsonPath("$.detail")
                .value("Invalid sensorId 'bad id': expected 1-64 letters, digits, '-' or '_'"));
  }

  @Test
  void shouldStoreReadingWhenSensorIsRegistered() throws Exception {
    register(SENSOR_ID);
    ingest(SENSOR_ID, now, Map.of("TEMPERATURE", 18.4, "HUMIDITY", 70.0))
        .andExpect(status().isCreated());
  }

  @Test
  void shouldReturnNotFoundWhenIngestingForUnknownSensor() throws Exception {
    ingest(UNREGISTERED_SENSOR_ID, now, Map.of("TEMPERATURE", 18.4))
        .andExpect(status().isNotFound());
  }

  @Test
  void shouldReturnBadRequestWhenReadingIsInvalid() throws Exception {
    register(SENSOR_ID);

    ingest(SENSOR_ID, now, Map.of("HUMIDITY", 150.0))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.detail").value("HUMIDITY value 150.0 is outside [0.0, 100.0] %"));

    ingest(SENSOR_ID, now, Map.of("RAIN", 3.0)).andExpect(status().isBadRequest());
  }


  @Test
  void shouldKeepOtherMetricsWhenOneMetricIsResent() throws Exception {
    register(SENSOR_ID);
    Instant at = now.minusSeconds(60);
    ingest(SENSOR_ID, at, Map.of("TEMPERATURE", 18.0, "HUMIDITY", 70.0));
    ingest(SENSOR_ID, at, Map.of("HUMIDITY", 72.0));

    latest(SENSOR_ID, "TEMPERATURE,HUMIDITY")
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.results[0].metrics.TEMPERATURE.value").value(18.0))
        .andExpect(jsonPath("$.results[0].metrics.HUMIDITY.value").value(72.0));
  }

  @Test
  void shouldReturnNewestValuePerMetricWhenMetricsAreSentSeparately() throws Exception {
    register(SENSOR_ID);
    ingest(SENSOR_ID, now.minus(Duration.ofHours(3)), Map.of("TEMPERATURE", 10.0, "HUMIDITY", 55.0));
    ingest(SENSOR_ID, now.minus(Duration.ofHours(2)), Map.of("TEMPERATURE", 12.0));
    ingest(SENSOR_ID, now.minus(Duration.ofHours(1)), Map.of("PRESSURE", 1013.0));

    latest(SENSOR_ID, "TEMPERATURE,HUMIDITY,PRESSURE,WIND_SPEED")
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.results.length()").value(1))
        .andExpect(jsonPath("$.results[0].sensorId").value(SENSOR_ID))
        .andExpect(jsonPath("$.results[0].metrics.TEMPERATURE.value").value(12.0))
        .andExpect(jsonPath("$.results[0].metrics.TEMPERATURE.sampleCount").value(1))
        .andExpect(jsonPath("$.results[0].metrics.HUMIDITY.value").value(55.0))
        .andExpect(jsonPath("$.results[0].metrics.PRESSURE.value").value(1013.0))
        .andExpect(jsonPath("$.results[0].metrics.WIND_SPEED.value").value(nullValue()))
        .andExpect(jsonPath("$.results[0].metrics.WIND_SPEED.sampleCount").value(0))
        .andExpect(jsonPath("$.nextStartAfter").doesNotExist());
  }

  @Test
  void shouldKeepRequestOrderAndMergeDuplicatesWhenQueryingSeveralSensors() throws Exception {
    register("station-south");
    register("station-north");
    ingest("station-south", now, Map.of("TEMPERATURE", 1.0));
    ingest("station-north", now, Map.of("TEMPERATURE", 2.0));

    mvc.perform(
            get(API + "/metrics")
                .param("sensorIds", "station-north,station-south,station-north")
                .param("metrics", "TEMPERATURE"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.results.length()").value(2))
        .andExpect(jsonPath("$.results[0].sensorId").value("station-north"))
        .andExpect(jsonPath("$.results[1].sensorId").value("station-south"));
  }

  @Test
  void shouldReturnNotFoundWhenQueryingUnknownSensor() throws Exception {
    latest(UNREGISTERED_SENSOR_ID, "TEMPERATURE").andExpect(status().isNotFound());
  }

  @Test
  void shouldReturnBadRequestWhenLatestQueryParametersAreInvalid() throws Exception {
    register(SENSOR_ID);
    latest(SENSOR_ID, "RAIN").andExpect(status().isBadRequest());
    mvc.perform(get(API + "/metrics").param("sensorIds", SENSOR_ID))
        .andExpect(status().isBadRequest());
    mvc.perform(
            get(API + "/metrics")
                .param("sensorIds", "a,b,c,d,e,f,g,h,i,j,k")
                .param("metrics", "TEMPERATURE"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.detail").value("At most 10 sensors per query, got 11"));
  }

  @Test
  void shouldComputeStatisticsOverWholeUtcDaysWhenRangeIsGiven()
      throws Exception {

    register(SENSOR_ID);
    ingest(SENSOR_ID, now.minus(Duration.ofDays(5)), Map.of("TEMPERATURE", 100.0));
    ingest(SENSOR_ID, now.minus(Duration.ofDays(2)), Map.of("TEMPERATURE", 10.0));
    ingest(SENSOR_ID, now.minus(Duration.ofDays(1)), Map.of("TEMPERATURE", 20.0));
    ingest(SENSOR_ID, now.minus(Duration.ofHours(1)), Map.of("TEMPERATURE", 30.0));
    LocalDate start = LocalDate.ofInstant(now.minus(Duration.ofDays(2)), ZoneOffset.UTC);

    Map<String, Double> expected = Map.of("MIN", 10.0, "MAX", 30.0, "SUM", 60.0, "AVG", 20.0);
    for (Map.Entry<String, Double> statistic : expected.entrySet()) {
      range(SENSOR_ID, "TEMPERATURE", statistic.getKey(), start, today)
          .andExpect(status().isOk())
          .andExpect(jsonPath("$.results[0].metrics.TEMPERATURE.value").value(statistic.getValue()))
          .andExpect(jsonPath("$.results[0].metrics.TEMPERATURE.sampleCount").value(3));
    }
  }

  @Test
  void shouldRunRangeUpToTodayWhenOnlyStartDateIsGiven() throws Exception {
    register(SENSOR_ID);
    ingest(SENSOR_ID, now.minus(Duration.ofDays(1)), Map.of("TEMPERATURE", 10.0));
    ingest(SENSOR_ID, now.minus(Duration.ofHours(1)), Map.of("TEMPERATURE", 30.0));

    mvc.perform(
            get(API + "/metrics")
                .param("sensorIds", SENSOR_ID)
                .param("metrics", "TEMPERATURE")
                .param("statistic", "MAX")
                .param("startDate", today.minusDays(1).toString()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.results[0].metrics.TEMPERATURE.value").value(30.0))
        .andExpect(jsonPath("$.results[0].metrics.TEMPERATURE.sampleCount").value(2));
  }

  @Test
  void shouldReturnEverySensorOnceWhenFollowingNextStartAfter() throws Exception {
    for (String id : List.of("station-east", "station-north", "station-west")) {
      register(id);
    }

    String firstPage =
        all(2, null)
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.results.length()").value(2))
            .andReturn().getResponse().getContentAsString();
    String nextStartAfter = JsonPath.read(firstPage, "$.nextStartAfter");

    String lastPage =
        all(2, nextStartAfter)
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.results.length()").value(1))
            .andExpect(jsonPath("$.nextStartAfter").doesNotExist())
            .andReturn().getResponse().getContentAsString();

    List<String> seen = new ArrayList<>(JsonPath.read(firstPage, "$.results[*].sensorId"));
    seen.addAll(JsonPath.read(lastPage, "$.results[*].sensorId"));
    assertEquals(
        List.of("station-east", "station-north", "station-west"), seen.stream().sorted().toList());
  }

  @Test
  void shouldComputeRangeStatisticsWhenQueryingAllSensors() throws Exception {
    LocalDate start = today.minusDays(2);
    LocalDate end = today.minusDays(1);

    Instant inRangeFirst = start.atTime(12, 0).toInstant(ZoneOffset.UTC);
    Instant inRangeSecond = end.atTime(12, 0).toInstant(ZoneOffset.UTC);
    Instant beforeRange = today.minusDays(4).atTime(12, 0).toInstant(ZoneOffset.UTC);

    register("station-east");
    register("station-west");

    ingest("station-east", inRangeFirst, Map.of("TEMPERATURE", 10.0));
    ingest("station-east", inRangeSecond, Map.of("TEMPERATURE", 21.0));
    ingest("station-east", beforeRange, Map.of("TEMPERATURE", 99.0));
    ingest("station-west", inRangeFirst, Map.of("TEMPERATURE", 5.0));
    ingest("station-west", inRangeSecond, Map.of("TEMPERATURE", 8.0));

    mvc.perform(
            get(API + "/metrics/all")
                .param("metrics", "TEMPERATURE")
                .param("statistic", "MAX")
                .param("startDate", start.toString())
                .param("endDate", end.toString()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.results[*].sensorId").value(containsInAnyOrder("station-east", "station-west")))
        .andExpect(jsonPath("$.results[*].metrics.TEMPERATURE.value").value(containsInAnyOrder(21.0, 8.0)))
        .andExpect(jsonPath("$.results[*].metrics.TEMPERATURE.sampleCount").value(contains(2, 2)));
  }

  @Test
  void shouldServeOpenApiDocsWhenRequested() throws Exception {
    mvc.perform(get("/v3/api-docs"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.info.title").value("Weather API"))
        .andExpect(jsonPath("$.paths['/weather/v1/sensors/register']").exists())
        .andExpect(jsonPath("$.paths['/weather/v1/metrics/all']").exists());
    mvc.perform(get("/swagger-ui/index.html")).andExpect(status().isOk());
  }

  @Test
  void shouldReportUpWhenHealthIsChecked() throws Exception {
    mvc.perform(get("/actuator/health"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.status").value("UP"));
  }

  private ResultActions register(String sensorId) throws Exception {
    return mvc.perform(
        post(API + "/sensors/register")
            .contentType(MediaType.APPLICATION_JSON)
            .content(json.writeValueAsString(Map.of("sensorId", sensorId))));
  }

  private ResultActions ingest(String sensorId, Instant timestamp, Map<String, Double> metrics)
      throws Exception {
    return mvc.perform(
        post(API + "/sensors/{id}/readings", sensorId)
            .contentType(MediaType.APPLICATION_JSON)
            .content(json.writeValueAsString(Map.of("timestamp", timestamp.toString(), "metrics", metrics))));
  }

  private ResultActions latest(String sensorId, String metrics) throws Exception {
    return mvc.perform(
        get(API + "/metrics").param("sensorIds", sensorId).param("metrics", metrics));
  }

  private ResultActions range(
      String sensorId, String metrics, String statistic, LocalDate start, LocalDate end)
      throws Exception {
    return mvc.perform(
        get(API + "/metrics")
            .param("sensorIds", sensorId)
            .param("metrics", metrics)
            .param("statistic", statistic)
            .param("startDate", start.toString())
            .param("endDate", end.toString()));
  }

  private ResultActions all(int pageSize, String startAfter) throws Exception {
    var request =
        get(API + "/metrics/all")
            .param("metrics", "HUMIDITY")
            .param("pageSize", Integer.toString(pageSize));
    if (startAfter != null) {
      request.param("startAfter", startAfter);
    }
    return mvc.perform(request);
  }

  private static AttributeDefinition attribute(String name, ScalarAttributeType type) {
    return AttributeDefinition.builder().attributeName(name).attributeType(type).build();
  }

  private static KeySchemaElement key(String name, KeyType type) {
    return KeySchemaElement.builder().attributeName(name).keyType(type).build();
  }
}
