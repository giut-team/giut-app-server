package com.giut.server.upload.config;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;

@Configuration
@EnableConfigurationProperties(UploadProperties.class)
public class UploadConfig {

    /** AWS 키는 서명할 때 찾으므로, 키가 없는 로컬과 테스트에서도 만들어진다. */
    @Bean
    public S3Presigner s3Presigner(UploadProperties properties) {
        return S3Presigner.builder().region(Region.of(properties.region())).build();
    }
}
