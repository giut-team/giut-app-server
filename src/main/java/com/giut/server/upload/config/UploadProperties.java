package com.giut.server.upload.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * 이미지 업로드 설정.
 *
 * @param bucket 이미지를 저장하는 S3 버킷 이름.
 * @param domain 이미지를 보여주는 CloudFront 도메인. {@code cdn.giut.store}처럼 호스트 이름만 적는다.
 */
@ConfigurationProperties("app.upload")
public record UploadProperties(
        @DefaultValue("") String bucket,
        @DefaultValue("") String domain
) {
    public boolean configured() {
        return !bucket.isBlank() && domain.matches("[A-Za-z0-9.-]+");
    }

    /** 이미지 주소에서 파일 이름 앞부분. */
    public String imageBaseUrl() {
        return "https://" + domain + "/";
    }
}
