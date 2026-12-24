package vn.dkdn.officer.applications.service;

import java.net.URI;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.core.checksums.RequestChecksumCalculation;
import software.amazon.awssdk.core.checksums.ResponseChecksumValidation;
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;

@Configuration
class OfficerS3Config {
    @Bean
    S3Client officerS3Client(@Value("${S3_ENDPOINT:http://localhost:18333}") String endpoint,
            @Value("${S3_REGION:us-east-1}") String region,
            @Value("${S3_ACCESS_KEY:}") String accessKey,
            @Value("${S3_SECRET_KEY:}") String secretKey) {
        return S3Client.builder().endpointOverride(URI.create(endpoint)).region(Region.of(region))
                .httpClientBuilder(UrlConnectionHttpClient.builder()).forcePathStyle(true)
                .requestChecksumCalculation(RequestChecksumCalculation.WHEN_REQUIRED)
                .responseChecksumValidation(ResponseChecksumValidation.WHEN_REQUIRED)
                .serviceConfiguration(config -> config.chunkedEncodingEnabled(false))
                .credentialsProvider(() -> {
                    if (accessKey.isBlank() || secretKey.isBlank())
                        throw new IllegalStateException("Thiếu cấu hình S3.");
                    return AwsBasicCredentials.create(accessKey, secretKey);
                })
                .overrideConfiguration(config -> config.apiCallTimeout(Duration.ofSeconds(30))
                        .apiCallAttemptTimeout(Duration.ofSeconds(20)))
                .build();
    }
}
