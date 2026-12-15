package com.example.weather.config;

import java.net.URI;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import software.amazon.awssdk.awscore.retry.AwsRetryStrategy;
import software.amazon.awssdk.enhanced.dynamodb.DynamoDbEnhancedClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.DynamoDbClientBuilder;

@Slf4j
@Configuration
public class DynamoDbConfig {

  @Bean(destroyMethod = "close")
  public DynamoDbClient dynamoDbClient(
      @Value("${aws.region}") String region,
      @Value("${aws.dynamodb.endpoint}") String endpoint,
      @Value("${aws.dynamodb.max-attempts}") int maxAttempts) {
    DynamoDbClientBuilder builder =
        DynamoDbClient.builder()
            .region(Region.of(region))
            // Retries throttling, 5xx and network errors with exponential backoff and jitter.
            .overrideConfiguration(
                o -> o.retryStrategy(
                    AwsRetryStrategy.standardRetryStrategy().toBuilder().maxAttempts(maxAttempts).build()));
    if (!endpoint.isBlank()) {
      builder.endpointOverride(URI.create(endpoint));
    }
    log.info(
        "DynamoDB client: region {}, endpoint {}, max attempts {}",
        region, endpoint.isBlank() ? "AWS default" : endpoint, maxAttempts);
    return builder.build();
  }

  @Bean
  public DynamoDbEnhancedClient dynamoDbEnhancedClient(DynamoDbClient dynamoDbClient) {
    return DynamoDbEnhancedClient.builder().dynamoDbClient(dynamoDbClient).build();
  }
}
