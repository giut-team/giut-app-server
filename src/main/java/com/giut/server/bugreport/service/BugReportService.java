package com.giut.server.bugreport.service;

import com.giut.server.bugreport.dto.request.CreateBugReportRequest;
import com.giut.server.bugreport.dto.request.ResolveBugReportRequest;
import com.giut.server.bugreport.dto.response.AdminBugReportPageResponse;
import com.giut.server.bugreport.dto.response.AdminBugReportResponse;
import com.giut.server.bugreport.dto.response.CreateBugReportResponse;
import com.giut.server.bugreport.dto.response.MyBugReportPageResponse;
import com.giut.server.bugreport.entity.BugReport;
import com.giut.server.bugreport.event.BugReportCreatedEvent;
import com.giut.server.bugreport.repository.BugReportRepository;
import com.giut.server.global.exception.ConflictException;
import com.giut.server.global.exception.ForbiddenException;
import com.giut.server.global.exception.ResourceNotFoundException;
import com.giut.server.global.exception.TooManyRequestsException;
import com.giut.server.user.entity.User;
import com.giut.server.user.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

@Service
@RequiredArgsConstructor
public class BugReportService {

    private static final int MAX_REPORTS = 10;
    private static final Duration WINDOW = Duration.ofHours(24);

    private final BugReportRepository bugReportRepository;
    private final UserRepository userRepository;
    private final ApplicationEventPublisher eventPublisher;
    private final Clock clock;

    @Transactional
    public CreateBugReportResponse submit(Long reporterUserId, CreateBugReportRequest request) {
        // 회원 행을 잠가, 동시에 보내도 횟수 제한을 넘지 않고 계정 연결로 삭제되는 회원에게 저장되지 않게 한다.
        User reporter = userRepository.findByIdForUpdate(reporterUserId)
                .filter(user -> user.getStatus() == User.Status.ACTIVE)
                .orElseThrow(() -> new ForbiddenException("버그 리포트를 보낼 수 없는 사용자입니다."));
        Instant now = clock.instant();
        requireWithinLimit(reporterUserId, now);

        BugReport report = bugReportRepository.save(BugReport.create(
                reporter, request.content().trim(), trimToNull(request.appVersion()),
                trimToNull(request.device()), trimToNull(request.screen()), now));
        eventPublisher.publishEvent(new BugReportCreatedEvent(report.getId(), report.getCreatedAt()));
        return CreateBugReportResponse.from(report);
    }

    @Transactional(readOnly = true)
    public MyBugReportPageResponse getMyReports(Long reporterUserId, int page, int size) {
        return MyBugReportPageResponse.from(
                bugReportRepository.findAllByReporter_Id(reporterUserId, latestFirst(page, size)));
    }

    @Transactional(readOnly = true)
    public AdminBugReportPageResponse getReports(Long adminUserId, BugReport.Status status, int page, int size) {
        requireActiveAdmin(adminUserId);
        PageRequest pageable = latestFirst(page, size);
        Page<BugReport> reports = status == null
                ? bugReportRepository.findAll(pageable)
                : bugReportRepository.findAllByStatus(status, pageable);
        return AdminBugReportPageResponse.from(reports);
    }

    @Transactional
    public AdminBugReportResponse resolveReport(Long adminUserId, Long reportId, ResolveBugReportRequest request) {
        requireActiveAdmin(adminUserId);
        if (request.status() != BugReport.Status.RESOLVED) {
            throw new IllegalArgumentException("버그 리포트는 완료(RESOLVED)로만 바꿀 수 있습니다.");
        }
        BugReport report = bugReportRepository.findByIdForUpdate(reportId)
                .orElseThrow(() -> new ResourceNotFoundException("버그 리포트를 찾을 수 없습니다."));
        if (report.getStatus() == BugReport.Status.RESOLVED) {
            throw new ConflictException("이미 완료한 버그 리포트입니다.");
        }
        report.resolve(clock.instant());
        return AdminBugReportResponse.from(report);
    }

    private void requireActiveAdmin(Long adminUserId) {
        if (!userRepository.existsByIdAndRoleAndStatus(adminUserId, User.Role.ADMIN, User.Status.ACTIVE)) {
            throw new ForbiddenException("관리자 권한이 필요합니다.");
        }
    }

    private static PageRequest latestFirst(int page, int size) {
        if ((long) page * size > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("요청한 페이지가 너무 큽니다.");
        }
        return PageRequest.of(page, size, Sort.by(Sort.Order.desc("createdAt"), Sort.Order.desc("id")));
    }

    private void requireWithinLimit(Long reporterUserId, Instant now) {
        List<Instant> submittedTimes = bugReportRepository.findSubmittedTimes(reporterUserId, now.minus(WINDOW));
        if (submittedTimes.size() < MAX_REPORTS) {
            return;
        }
        Instant availableAt = submittedTimes.get(submittedTimes.size() - MAX_REPORTS).plus(WINDOW);
        long retryAfterSeconds = Duration.between(now, availableAt).plusNanos(999_999_999).getSeconds();
        throw new TooManyRequestsException(
                "버그 리포트는 24시간에 10건까지 보낼 수 있습니다. 나중에 다시 시도해 주세요.", retryAfterSeconds);
    }

    private static String trimToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
