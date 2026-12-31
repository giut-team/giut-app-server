package com.giut.server.bugreport.service;

import com.giut.server.bugreport.dto.request.CreateBugReportRequest;
import com.giut.server.bugreport.entity.BugReport;
import com.giut.server.bugreport.repository.BugReportRepository;
import com.giut.server.global.exception.TooManyRequestsException;
import com.giut.server.user.entity.User;
import com.giut.server.user.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class BugReportServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-31T00:00:00Z");
    private static final Instant WINDOW_START = NOW.minus(Duration.ofHours(24));

    @Mock private BugReportRepository reports;
    @Mock private UserRepository users;
    @Mock private ApplicationEventPublisher events;
    private BugReportService service;

    @BeforeEach
    void setUp() {
        service = new BugReportService(reports, users, events, Clock.fixed(NOW, ZoneOffset.UTC));
        when(users.findByIdForUpdate(1L)).thenReturn(Optional.of(
                User.createOAuthUser("a@example.com", "민재", User.OAuthProvider.KAKAO, "kakao-1")));
    }

    @Test
    void savesTenthReportWithTrimmedContentAndEmptyOptionalValuesAsNull() {
        when(reports.findSubmittedTimes(1L, WINDOW_START)).thenReturn(submittedHourly(9));
        when(reports.save(any())).thenAnswer(call -> call.getArgument(0));

        service.submit(1L, new CreateBugReportRequest("  앱이 꺼져요  ", "1.2.0", " ", null));

        ArgumentCaptor<BugReport> saved = ArgumentCaptor.forClass(BugReport.class);
        verify(reports).save(saved.capture());
        assertThat(saved.getValue()).satisfies(report -> {
            assertThat(report.getContent()).isEqualTo("앱이 꺼져요");
            assertThat(report.getAppVersion()).isEqualTo("1.2.0");
            assertThat(report.getDevice()).isNull();
            assertThat(report.getScreen()).isNull();
            assertThat(report.getStatus()).isEqualTo(BugReport.Status.RECEIVED);
            assertThat(report.getCreatedAt()).isEqualTo(NOW);
        });
    }

    /** 계정을 연결하면 옮겨 온 리포트 때문에 10건을 넘을 수 있다. 다시 9건이 되는 때를 알려야 한다. */
    @Test
    void rejectsReportOverLimitUntilFewerThanTenRemain() {
        when(reports.findSubmittedTimes(1L, WINDOW_START)).thenReturn(submittedHourly(12));

        assertThatThrownBy(() -> service.submit(1L, new CreateBugReportRequest("앱이 꺼져요", null, null, null)))
                .isInstanceOfSatisfying(TooManyRequestsException.class, exception ->
                        assertThat(exception.getRetryAfterSeconds()).isEqualTo(Duration.ofHours(3).toSeconds()));
        verify(reports, never()).save(any());
    }

    /** 23시간 전부터 한 시간마다 보낸 시각. */
    private static List<Instant> submittedHourly(int count) {
        return IntStream.rangeClosed(1, count).mapToObj(hour -> WINDOW_START.plus(Duration.ofHours(hour))).toList();
    }
}
