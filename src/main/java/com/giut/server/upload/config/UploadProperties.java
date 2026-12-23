package com.giut.server.upload.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * 이미지 업로드 설정.
 *
 * @param bucket 이미지를 저장하는 S3 버킷 이름.
 * @param domain 이미지를 보여주는 CloudFront 도메인. {@code https://} 없이 적는다.
 * @param region 버킷이 있는 AWS 리전.
 */
@ConfigurationProperties("app.upload")
public record UploadProperties(
        @DefaultValue("") String bucket,
        @DefaultValue("") String domain,
        @DefaultValue("ap-northeast-2") String region
) {
    public boolean configured() {
        return !bucket.isBlank() && !domain.isBlank();
    }
}
