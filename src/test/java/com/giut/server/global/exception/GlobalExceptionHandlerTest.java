package com.giut.server.global.exception;

import com.giut.server.auth.exception.AuthenticationFailedException;

import com.giut.server.global.alert.DiscordAlertService;
import com.giut.server.global.dto.ResultDto;
import com.giut.server.user.exception.MailDeliveryException;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;

class GlobalExceptionHandlerTest {

    private final DiscordAlertService discordAlertService = mock(DiscordAlertService.class);
    private final HttpServletRequest request = new MockHttpServletRequest("GET", "/api/test");
    private final GlobalExceptionHandler handler = new GlobalExceptionHandler(discordAlertService);

    @Test
    void usesDomainStatusCodesAndConsistentBody() {
        assertError(handler.handleAuthentication(new AuthenticationFailedException("인증 실패")), 401);
        assertError(handler.handleForbidden(new ForbiddenException("권한 없음")), 403);
        assertError(handler.handleResourceNotFound(new ResourceNotFoundException("없음")), 404);
        assertError(handler.handleConflict(new ConflictException("중복")), 409);
    }

    @Test
    void rateLimitReturns429AndRetryAfterWithoutServerErrorAlert() {
        var response = handler.handleTooManyRequests(new TooManyRequestsException("발송 제한", 123));
        assertError(response, 429);
        assertThat(response.getHeaders().getFirst("Retry-After")).isEqualTo("123");
        assertThat(response.getBody().getMessage()).isEqualTo("발송 제한");
        verifyNoMoreInteractions(discordAlertService);
    }

    @Test
    void doesNotExposeInternalStateDetails() {
        ResponseEntity<ResultDto> response = handler.handleIllegalState(
                new IllegalStateException("비밀 설정값"), request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
        assertThat(response.getBody().getMessage()).doesNotContain("비밀 설정값");
        assertError(response, 500);
    }

    @Test
    void notifiesDiscordForUnexpectedServerErrorsButNotForClientErrors() {
        Exception exception = new RuntimeException("secret detail must not be sent to Discord");

        ResponseEntity<ResultDto> response = handler.handleAllExceptions(exception, request);
        assertError(response, 500);
        verify(discordAlertService).notifyServerError(request, exception);

        handler.handleAuthentication(new AuthenticationFailedException("인증 실패"));
        verifyNoMoreInteractions(discordAlertService);
    }

    @Test
    void mailDeliveryFailureReturns503AndNotifiesDiscordWithoutExposingCause() {
        MailDeliveryException exception = new MailDeliveryException(
                "인증 메일을 보내지 못했습니다. 잠시 후 다시 시도해 주세요.",
                new RuntimeException("smtp.internal:587 connection refused"));

        ResponseEntity<ResultDto> response = handler.handleMailDelivery(exception, request);

        assertError(response, 503);
        assertThat(response.getBody().getMessage())
                .isEqualTo("인증 메일을 보내지 못했습니다. 잠시 후 다시 시도해 주세요.");
        verify(discordAlertService).notifyServerError(request, exception);
        verifyNoMoreInteractions(discordAlertService);
    }

    private void assertError(ResponseEntity<ResultDto> response, int code) {
        assertThat(response.getStatusCode().value()).isEqualTo(code);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().isSuccess()).isFalse();
        assertThat(response.getBody().getCode()).isEqualTo(code);
    }
}
