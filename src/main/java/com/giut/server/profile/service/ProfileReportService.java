package com.giut.server.profile.service;

import com.giut.server.profile.dto.request.CreateProfileReportRequest;
import com.giut.server.profile.dto.request.ReviewProfileReportRequest;
import com.giut.server.profile.dto.response.AdminProfileReportDetailResponse;
import com.giut.server.profile.dto.response.ProfileReportPageResponse;
import com.giut.server.profile.dto.response.ProfileReportResponse;
import com.giut.server.profile.dto.response.PendingProfileReportResponse;
import com.giut.server.profile.entity.ProfileReport;
import com.giut.server.profile.event.ProfileReportCreatedEvent;
import com.giut.server.user.entity.User;
import com.giut.server.profile.entity.UserProfile;
import com.giut.server.global.exception.ConflictException;
import com.giut.server.global.exception.ForbiddenException;
import com.giut.server.global.exception.ResourceNotFoundException;
import com.giut.server.profile.repository.ProfileReportRepository;
import com.giut.server.profile.repository.UserProfileRepository;
import com.giut.server.user.repository.UserRepository;
import com.giut.server.user.service.UserBlockService;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class ProfileReportService {

    private final ProfileReportRepository profileReportRepository;
    private final UserRepository userRepository;
    private final UserProfileRepository userProfileRepository;
    private final UserBlockService userBlockService;
    private final ApplicationEventPublisher eventPublisher;

    /**
     * 신고한 상대를 바로 볼 수 없게 차단도 함께 저장한다. 신고가 거절되면 차단도 취소된다.
     * 차단이 READ_COMMITTED로 실행되어야 하는데 안쪽 트랜잭션의 격리 수준은 무시되므로 여기서 정한다.
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public ProfileReportResponse reportPublicProfile(Long reporterUserId, Long targetUserId,
                                                     CreateProfileReportRequest request) {
        if (reporterUserId.equals(targetUserId)) {
            throw new IllegalArgumentException("본인 프로필은 신고할 수 없습니다.");
        }
        // 팀 지원·승인과 교착되지 않게 팀, 회원 순서로 잠그는 차단을 가장 먼저 한다.
        // 두 회원 행이 잠기므로 같은 대상을 동시에 두 번 신고해도 아래 중복 검사를 함께 통과하지 못한다.
        userBlockService.block(reporterUserId, targetUserId);
        User reporter = userRepository.getReferenceById(reporterUserId);
        UserProfile profile = findActiveProfile(targetUserId);
        if (!profile.isSearchable() || profile.getActivityStatus() == UserProfile.ActivityStatus.RESTING) {
            throw new ResourceNotFoundException("공개 프로필을 찾을 수 없습니다.");
        }
        return createReport(reporter, profile, request);
    }

    @Transactional(readOnly = true)
    public PendingProfileReportResponse getMyPendingReport(Long reporterUserId, Long targetUserId) {
        userRepository.findById(reporterUserId)
                .filter(user -> user.getStatus() == User.Status.ACTIVE)
                .orElseThrow(() -> new ForbiddenException("신고를 조회할 수 없는 사용자입니다."));
        // This is the caller's submitted record, not a new read of the target's public profile.
        return profileReportRepository
                .findFirstByReporter_IdAndReportedProfile_UserIdAndStatusOrderByCreatedAtDescIdDesc(
                        reporterUserId, targetUserId, ProfileReport.Status.PENDING)
                .map(PendingProfileReportResponse::from)
                .orElseGet(PendingProfileReportResponse::none);
    }

    @Transactional(readOnly = true)
    public ProfileReportPageResponse getReports(Long adminUserId, ProfileReport.Status status, int page, int size) {
        findActiveAdmin(adminUserId);
        if ((long) page * size > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("요청한 페이지가 너무 큽니다.");
        }
        PageRequest pageable = PageRequest.of(page, size,
                Sort.by(Sort.Order.desc("createdAt"), Sort.Order.desc("id")));
        Page<ProfileReport> reports = status == null
                ? profileReportRepository.findAll(pageable)
                : profileReportRepository.findAllByStatus(status, pageable);
        return ProfileReportPageResponse.from(reports);
    }

    @Transactional(readOnly = true)
    public AdminProfileReportDetailResponse getReport(Long adminUserId, Long reportId) {
        findActiveAdmin(adminUserId);
        return AdminProfileReportDetailResponse.from(findReport(reportId));
    }

    @Transactional
    public AdminProfileReportDetailResponse reviewReport(Long adminUserId, Long reportId,
                                                         ReviewProfileReportRequest request) {
        User admin = findActiveAdmin(adminUserId);
        if (request.status() == ProfileReport.Status.PENDING) {
            throw new IllegalArgumentException("검토 결과는 ACTIONED 또는 DISMISSED여야 합니다.");
        }
        ProfileReport report = profileReportRepository.findByIdForUpdate(reportId)
                .orElseThrow(() -> new ResourceNotFoundException("신고를 찾을 수 없습니다."));
        if (report.getStatus() != ProfileReport.Status.PENDING) {
            throw new ConflictException("이미 처리된 신고입니다.");
        }
        report.review(admin, request.status(), request.reviewNote().trim());
        return AdminProfileReportDetailResponse.from(report);
    }

    private ProfileReportResponse createReport(User reporter, UserProfile profile,
                                               CreateProfileReportRequest request) {
        Long targetUserId = profile.getUserId();
        if (profileReportRepository.existsByReporter_IdAndReportedProfile_UserIdAndStatus(
                reporter.getId(), targetUserId, ProfileReport.Status.PENDING)) {
            throw new ConflictException("이미 검토 중인 신고가 있습니다.");
        }
        String description = request.description() == null || request.description().isBlank()
                ? null : request.description().trim();
        ProfileReport report = profileReportRepository.save(
                ProfileReport.create(reporter, profile, request.reason(), description));
        eventPublisher.publishEvent(new ProfileReportCreatedEvent(
                report.getId(), report.getReason(), report.getCreatedAt()));
        return ProfileReportResponse.from(report);
    }

    private UserProfile findActiveProfile(Long targetUserId) {
        return userProfileRepository.findById(targetUserId)
                .filter(profile -> profile.getUser().getStatus() == User.Status.ACTIVE)
                .orElseThrow(() -> new ResourceNotFoundException("신고할 프로필을 찾을 수 없습니다."));
    }

    private User findActiveAdmin(Long adminUserId) {
        return userRepository.findById(adminUserId)
                .filter(user -> user.getRole() == User.Role.ADMIN && user.getStatus() == User.Status.ACTIVE)
                .orElseThrow(() -> new ForbiddenException("관리자 권한이 필요합니다."));
    }

    private ProfileReport findReport(Long reportId) {
        return profileReportRepository.findById(reportId)
                .orElseThrow(() -> new ResourceNotFoundException("신고를 찾을 수 없습니다."));
    }
}
