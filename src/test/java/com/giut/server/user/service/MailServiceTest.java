package com.giut.server.user.service;

import com.giut.server.user.exception.MailDeliveryException;
import jakarta.mail.Session;
import jakarta.mail.internet.MimeMessage;
import org.junit.jupiter.api.Test;
import org.springframework.mail.MailSendException;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.test.util.ReflectionTestUtils;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class MailServiceTest {
    private final JavaMailSender mailSender = mock(JavaMailSender.class);
    private final MailService mailService = new MailService(mailSender);

    @Test
    void smtpFailureBecomesMailDeliveryExceptionWithCause() {
        ReflectionTestUtils.setField(mailService, "fromEmail", "sender@example.com");
        MimeMessage message = new MimeMessage((Session) null);
        MailSendException smtpFailure = new MailSendException("smtp.internal:587 connection refused");
        when(mailSender.createMimeMessage()).thenReturn(message);
        doThrow(smtpFailure).when(mailSender).send(message);

        assertThatThrownBy(() -> mailService.sendUniversityVerificationCode("target@uos.ac.kr", "123456"))
                .isInstanceOf(MailDeliveryException.class)
                .hasMessage("인증 메일을 보내지 못했습니다. 잠시 후 다시 시도해 주세요.")
                .hasCause(smtpFailure);
    }
}
