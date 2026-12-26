package com.giut.server.upload.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * 사용하지 않는 사진 정리 설정.
 *
 * @param mode 로컬 서버가 다른 환경의 버킷을 로컬 DB와 비교해 지우지 않도록, 켜는 서버에서만 값을 넣는다.
 */
@ConfigurationProperties("app.upload.cleanup")
public record UploadCleanupProperties(@DefaultValue("off") Mode mode) {

    public enum Mode {
        /** 실행하지 않는다. */
        OFF,
        /** 지울 사진을 로그에만 남긴다. */
        REPORT,
        /** 실제로 지운다. */
        DELETE
    }
}
