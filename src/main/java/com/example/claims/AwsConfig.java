package com.example.claims;
import org.springframework.context.annotation.*;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.sqs.SqsClient;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
@Configuration class AwsConfig {
 @Bean S3Client s3(){return S3Client.create();}
 @Bean SqsClient sqs(){return SqsClient.create();}
 @Bean DynamoDbClient dynamo(){return DynamoDbClient.create();}
}
