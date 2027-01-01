package com.giut.server.auth.service;

import com.giut.server.auth.repository.LoginSessionRepository;
import com.giut.server.auth.security.JwtProvider;
import com.giut.server.global.alert.DiscordAlertService;
import com.giut.server.user.service.UserEmailEncryptor;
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
        var transactions = mock(org.springframework.transaction.support.TransactionTemplate.class);
        org.mockito.Mockito.doAnswer(invocation -> {
            invocation.<java.util.function.Consumer<org.springframework.transaction.TransactionStatus>>getArgument(0)
                    .accept(mock(org.springframework.transaction.TransactionStatus.class));
            return null;
        }).when(transactions).executeWithoutResult(any());
        LoginSessionService service =
                new LoginSessionService(sessions, mock(JwtProvider.class), Clock.systemUTC(), discord,
                        mock(com.giut.server.notification.repository.PushDeviceRepository.class), transactions,
                        mock(UserEmailEncryptor.class));

        service.deleteExpired();

        verify(discord).notifyJobError("만료된 로그인 기록 정리", failure);
    }
}
