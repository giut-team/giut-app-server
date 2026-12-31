package com.giut.server.auth.service;

import com.giut.server.auth.repository.LoginSessionRepository;
import com.giut.server.auth.security.JwtProvider;
import com.giut.server.global.alert.DiscordAlertService;
import org.junit.jupiter.api.Test;

import java.time.Clock;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class LoginSessionServiceTest {

    @Test
    void alertsWhenExpiredSessionCleanupFails() {
        LoginSessionRepository sessions = mock(LoginSessionRepository.class);
        DiscordAlertService discord = mock(DiscordAlertService.class);
        IllegalStateException failure = new IllegalStateException("cleanup failed");
        doThrow(failure).when(sessions).deleteExpired(any());
        LoginSessionService service =
                new LoginSessionService(sessions, mock(JwtProvider.class), Clock.systemUTC(), discord);

        service.deleteExpired();

        verify(discord).notifyJobError("만료된 로그인 기록 정리", failure);
    }
}
