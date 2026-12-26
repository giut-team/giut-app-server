package com.giut.server.upload.config;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;

import java.time.Duration;

@Configuration
@EnableConfigurationProperties({UploadProperties.class, UploadCleanupProperties.class})
public class UploadConfig {

    private static final Duration S3_CALL_TIMEOUT = Duration.ofSeconds(30);

    /** AWS 키는 서명할 때 찾으므로, 키가 없는 로컬과 테스트에서도 만들어진다. */
    @Bean
    public S3Presigner s3Presigner() {
        return S3Presigner.builder().region(Region.AP_NORTHEAST_2).build();
    }

    /** AWS 키는 요청을 보낼 때 찾으므로, 키가 없는 로컬과 테스트에서도 만들어진다. */
    @Bean
    public S3Client s3Client() {
        return S3Client.builder()
                .region(Region.AP_NORTHEAST_2)
                .httpClientBuilder(UrlConnectionHttpClient.builder())
                .overrideConfiguration(override -> override.apiCallTimeout(S3_CALL_TIMEOUT))
                .build();
    }
}
