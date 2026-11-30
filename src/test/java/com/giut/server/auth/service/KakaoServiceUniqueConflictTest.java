package com.giut.server.auth.service;

import com.giut.server.auth.dto.response.LoginResponse;
import com.giut.server.user.entity.User;
import org.hibernate.HibernateException;
import org.hibernate.exception.ConstraintViolationException;
import org.hibernate.exception.ConstraintViolationException.ConstraintKind;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.orm.jpa.hibernate.HibernateExceptionTranslator;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

import java.sql.SQLException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 회원 저장이 unique 제약에 걸렸을 때 재시도할지를 판별하는 로직을 DB 없이 확인한다.
 * 실제 동시 저장은 {@link KakaoFirstLoginRaceMySqlTest}가 MySQL로 확인한다.
 */
@ExtendWith(MockitoExtension.class)
class KakaoServiceUniqueConflictTest {

    @Mock KakaoAccountService kakaoAccountService;

    private KakaoService kakaoService;

    @BeforeEach
    void setUp() {
        WebClient kakaoApi = WebClient.builder().exchangeFunction(request -> {
            String body = request.url().getPath().endsWith("/access_token_info")
                    ? "{\"app_id\":1234,\"expires_in\":3600,\"id\":1001}"
                    : "{\"id\":1001,\"kakao_account\":{\"email\":\"student@example.com\"}}";
            return Mono.just(ClientResponse.create(HttpStatus.OK)
                    .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE).body(body).build());
        }).build();
        kakaoService = new KakaoService(kakaoAccountService, kakaoApi);
        ReflectionTestUtils.setField(kakaoService, "appId", 1234L);
    }

    @Test
    void uniqueViolationWrappedByAnotherHibernateExceptionIsRetried() {
        // 바깥 HibernateException이 원인을 감싸면 Spring은 그 바깥 예외를 cause로 넣어 변환한다.
        DataAccessException conflict = translate(new HibernateException("flush failed", violation(ConstraintKind.UNIQUE)));
        assertThat(conflict.getCause()).isNotInstanceOf(ConstraintViolationException.class);
        LoginResponse member = new LoginResponse(1L, "student@example.com", "학생", User.Role.STUDENT, "a", "r", "Bearer");
        when(kakaoAccountService.login(any())).thenThrow(conflict).thenReturn(member);

        assertThat(kakaoService.loginWithAccessToken("token")).isSameAs(member);
        verify(kakaoAccountService, times(2)).login(any());
    }

    @Test
    void nonUniqueViolationIsNotRetried() {
        DataAccessException notNull = translate(violation(ConstraintKind.NOT_NULL));
        when(kakaoAccountService.login(any())).thenThrow(notNull);

        assertThatThrownBy(() -> kakaoService.loginWithAccessToken("token")).isSameAs(notNull);
        verify(kakaoAccountService, times(1)).login(any());
    }

    private static ConstraintViolationException violation(ConstraintKind kind) {
        return new ConstraintViolationException("constraint violated",
                new SQLException("constraint violated", "23000"), "insert into users", kind, "uk_users_email");
    }

    private static DataAccessException translate(RuntimeException hibernateException) {
        return new HibernateExceptionTranslator().translateExceptionIfPossible(hibernateException);
    }
}
