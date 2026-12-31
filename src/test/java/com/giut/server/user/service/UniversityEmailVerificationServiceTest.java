package com.giut.server.user.service;

import com.giut.server.global.exception.TooManyRequestsException;
import com.giut.server.user.dto.request.UniversityEmailSendRequest;
import com.giut.server.user.entity.User;
import com.giut.server.user.exception.MailDeliveryException;
import com.giut.server.user.repository.UserRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class UniversityEmailVerificationServiceTest {
    private final UserRepository users = mock(UserRepository.class);
    private final PasswordEncoder encoder = mock(PasswordEncoder.class);
    private final MailService mail = mock(MailService.class);
    private final UniversityEmailVerificationCodeStore codeStore = new UniversityEmailVerificationCodeStore(
            encoder, new UniversityEmailSendRateLimiter());
    private final UniversityEmailHasher emailHasher = new UniversityEmailHasher("AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=");
    private final UniversityEmailVerificationService service = new UniversityEmailVerificationService(
            users, mail, codeStore, mock(AccountLinkPolicy.class), emailHasher);

    @Test
    void changedEmailsShareUserQuotaAndRejectionDoesNotHashOrSend() {
        when(encoder.encode(anyString())).thenReturn("hash");
        for (int i = 0; i < 5; i++) service.sendCode(1L, request("target" + i + "@uos.ac.kr"));
        assertThatThrownBy(() -> service.sendCode(1L, request("another@uos.ac.kr")))
                .isInstanceOf(TooManyRequestsException.class);
        verify(encoder, times(5)).encode(anyString());
        verify(mail, times(5)).sendUniversityVerificationCode(anyString(), anyString());
    }

    @Test
    void rejectedResendPreservesExistingCodeAndExpiry() {
        when(encoder.encode(anyString())).thenReturn("hash");
        var request = request("target@uos.ac.kr");
        for (int i = 0; i < 5; i++) service.sendCode(1L, request);
        assertThatThrownBy(() -> service.sendCode(1L, request)).isInstanceOf(TooManyRequestsException.class);
        when(encoder.matches("123456", "hash")).thenReturn(true);
        org.assertj.core.api.Assertions.assertThatCode(() -> codeStore.verify(1L, "target@uos.ac.kr", "123456"))
                .doesNotThrowAnyException();
        verify(encoder, times(5)).encode(anyString());
    }

    @Test
    void failedMailAttemptsAlsoConsumeQuota() {
        doThrow(new MailDeliveryException("synthetic mail failure", null))
                .when(mail).sendUniversityVerificationCode(anyString(), anyString());
        for (int i = 0; i < 5; i++) {
            assertThatThrownBy(() -> service.sendCode(1L, request("target@uos.ac.kr")))
                    .isInstanceOf(MailDeliveryException.class);
        }
        assertThatThrownBy(() -> service.sendCode(1L, request("target@uos.ac.kr")))
                .isInstanceOf(TooManyRequestsException.class);
        verify(mail, times(5)).sendUniversityVerificationCode(anyString(), anyString());
    }

    @Test
    void alreadyUsedEmailsConsumeQuotaLikeOthersButInvalidEmailsDoNot() {
        when(users.findByUniversityEmailHash(emailHasher.hash("used@uos.ac.kr"))).thenReturn(Optional.of(mock(User.class)));
        for (int i = 0; i < 6; i++) {
            assertThatThrownBy(() -> service.sendCode(1L, request("invalid@example.com")))
                    .isInstanceOf(IllegalArgumentException.class);
        }
        for (int i = 0; i < 5; i++) service.sendCode(1L, request("used@uos.ac.kr"));
        assertThatThrownBy(() -> service.sendCode(1L, request("used@uos.ac.kr")))
                .isInstanceOf(TooManyRequestsException.class);
        verify(mail, times(5)).sendUniversityVerificationCode(eq("used@uos.ac.kr"), anyString());
    }

    @Test
    void caseVariantsShareRecipientQuotaButMailGoesToEnteredAddress() {
        for (int i = 0; i < 5; i++) service.sendCode(1L, request("minsu@uos.ac.kr"));
        for (int i = 0; i < 3; i++) service.sendCode(2L, request("MINSU@uos.ac.kr"));
        for (int i = 0; i < 2; i++) service.sendCode(2L, request("Minsu@uos.ac.kr"));

        for (String sameEmail : new String[]{"minsu@uos.ac.kr", "MINSU@uos.ac.kr", "minSU@uos.ac.kr"}) {
            assertThatThrownBy(() -> service.sendCode(3L, request(sameEmail)))
                    .isInstanceOf(TooManyRequestsException.class);
        }

        verify(mail, times(5)).sendUniversityVerificationCode(eq("minsu@uos.ac.kr"), anyString());
        verify(mail, times(3)).sendUniversityVerificationCode(eq("MINSU@uos.ac.kr"), anyString());
        verify(mail, times(2)).sendUniversityVerificationCode(eq("Minsu@uos.ac.kr"), anyString());
        verifyNoMoreInteractions(mail);
    }

    @ParameterizedTest
    @ValueSource(strings = {"minsu@gmail.com", "minsu@uos.ac.kr.evil.com", "a@gmail.com,b@uos.ac.kr", "minsu+1@uos.ac.kr"})
    void rejectsAddressesOutsideUniversityWithoutSendingMail(String email) {
        assertThatThrownBy(() -> service.sendCode(1L, request(email))).isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(mail);
    }

    private UniversityEmailSendRequest request(String email) {
        var request = new UniversityEmailSendRequest();
        ReflectionTestUtils.setField(request, "universityEmail", email);
        return request;
    }
}
