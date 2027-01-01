package com.giut.server.user.service;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.env.SystemEnvironmentPropertySource;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.util.Throwables.getStackTrace;

/** 서버와 같은 설정 파일로 환경 변수의 키를 읽는지 확인한다. */
class UserEmailEncryptorTest {

    private static final String KEY_VARIABLE = "USER_EMAIL_ENCRYPTION_KEY";

    @Test
    void readsKeyFromEnvironmentVariable() {
        server(Map.of(KEY_VARIABLE, "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=")).run(context -> {
            UserEmailEncryptor encryptor = context.getBean(UserEmailEncryptor.class);
            String stored = encryptor.encrypt("kim@example.com");

            assertThat(stored).doesNotContain("@");
            assertThat(encryptor.decrypt(stored)).isEqualTo("kim@example.com");
        });
    }

    @Test
    void missingKeyStopsStartup() {
        server(Map.of()).run(context -> assertThat(context).hasFailed()
                .getFailure().rootCause().hasMessageContaining(KEY_VARIABLE));
    }

    @ParameterizedTest
    @ValueSource(strings = {"not base64!", "c2hvcnQ="})
    void malformedKeyStopsStartupWithoutLeakingIt(String key) {
        server(Map.of(KEY_VARIABLE, key)).run(context -> {
            assertThat(context).hasFailed().getFailure().rootCause().hasMessageContaining(KEY_VARIABLE);
            // 서버가 시작하지 못하면 원인 예외까지 로그에 남는다.
            assertThat(getStackTrace(context.getStartupFailure())).doesNotContain(key);
        });
    }

    /** 테스트용 config/application.properties를 빼고 서버와 같은 설정 파일만 읽는다. */
    private static ApplicationContextRunner server(Map<String, Object> environmentVariables) {
        return new ApplicationContextRunner()
                .withPropertyValues("spring.config.location=classpath:/")
                .withInitializer(context -> context.getEnvironment().getPropertySources().replace(
                        StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME,
                        new SystemEnvironmentPropertySource(
                                StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME, environmentVariables)))
                .withInitializer(new ConfigDataApplicationContextInitializer())
                .withBean(UserEmailEncryptor.class);
    }
}
