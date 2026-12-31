package com.giut.server.competition.entity;

import com.giut.server.global.entity.BaseTimeEntity;
import com.giut.server.user.entity.User;
import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.annotations.ColumnDefault;
import org.hibernate.type.SqlTypes;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Objects;

@Entity @Table(name = "competitions", uniqueConstraints =
        @UniqueConstraint(name = "uk_competitions_submission_url_hash", columnNames = "submission_source_url_hash"),
        indexes = {
        @Index(name = "idx_competitions_status_id", columnList = "publication_status, id"),
        // 마감 임박 목록(ORDER BY application_end_at, id DESC). 정렬 방향이 섞여 있어 id DESC까지 인덱스에 둔다.
        // 예전 idx_competitions_status_app_end_at(publication_status, application_end_at)을 대신한다(V35).
        @Index(name = "idx_competitions_status_app_end_at_id", columnList = "publication_status, application_end_at, id DESC"),
        // 공개 목록 마감순(ORDER BY deadline_sort_at, id DESC)과 카테고리 + 마감순(V39).
        @Index(name = "idx_competitions_status_deadline_sort_id", columnList = "publication_status, deadline_sort_at, id DESC"),
        @Index(name = "idx_competitions_status_category_deadline_sort_id",
                columnList = "publication_status, category, deadline_sort_at, id DESC"),
        // 조회수 순(ORDER BY view_count DESC, id DESC). 상세 조회마다 view_count가 바뀌어 이 인덱스도 함께 갱신된다.
        @Index(name = "idx_competitions_status_view_count", columnList = "publication_status, view_count"),
        // 스크랩 순 정렬(publication_status = ? ORDER BY scrap_count DESC, id DESC). InnoDB 보조 인덱스 끝에 PK가 붙어 id까지 정렬된다.
        @Index(name = "idx_competitions_status_scrap_count", columnList = "publication_status, scrap_count")
}) @Getter @NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Competition extends BaseTimeEntity {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 200)
    private String title;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 40)
    private Category category;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "activity_type", length = 30, nullable = false)
    @ColumnDefault("'COMPETITION'")
    private ActivityType activityType = ActivityType.COMPETITION;

    @Column(name = "host_organization", length = 150)
    private String hostOrganization;

    @Column(name = "target_participants", columnDefinition = "text")
    private String targetParticipants;

    @Column(name = "prize_info", columnDefinition = "text")
    private String prizeInfo;

    @Column(name = "total_prize_amount")
    private Long totalPrizeAmount;

    @Column(columnDefinition = "text")
    private String summary;

    @Column(name = "application_start_at")
    private Instant applicationStartAt;

    @Column(name = "application_end_at")
    private Instant applicationEndAt;

    /**
     * 마감 판정과 마감순 정렬에 쓰는 DB 생성 컬럼. 마감일이 없으면 상시 모집(9999-12-31)보다도 늦은 값이 되어
     * 마감되지 않은 것으로 판정되고 마감순 맨 뒤에 온다. DB가 채우므로 엔티티 값은 조회 조건에만 쓴다.
     */
    @Getter(AccessLevel.NONE)
    @Column(name = "deadline_sort_at", insertable = false, updatable = false, columnDefinition =
            "datetime(6) generated always as (coalesce(application_end_at, timestamp '9999-12-31 23:59:59.999999'))")
    private Instant deadlineSortAt;

    @Column(name = "is_for_enrolled_only")
    private Boolean isForEnrolledOnly;

    /** 참가 형태. 확인되지 않았으면 null이다. 예전 is_team 컬럼을 대신한다(V42). */
    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "participation_type", length = 20)
    private ParticipationType participationType;

    @Enumerated(EnumType.STRING) @Column(name = "publication_status", nullable = false, length = 20)
    private PublicationStatus publicationStatus;

    @Enumerated(EnumType.STRING) @Column(name = "verification_status", nullable = false, length = 30)
    private VerificationStatus verificationStatus;

    @Column(name = "verified_at")
    private Instant verifiedAt;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "verified_by_user_id", foreignKey = @ForeignKey(name = "fk_competitions_verified_by_user"))
    private User verifiedByUser;

    @Column(name = "submission_source_url", columnDefinition = "text", updatable = false)
    private String submissionSourceUrl;

    @Column(name = "submission_source_url_hash", length = 64, updatable = false)
    private String submissionSourceUrlHash;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "submitted_by_user_id", updatable = false,
            foreignKey = @ForeignKey(name = "fk_competitions_submitted_by_user"))
    private User submittedByUser;

    @Column(name = "view_count", nullable = false)
    private long viewCount;

    /**
     * competition_scraps 행 수의 비정규화 사본(스크랩 순 정렬용). 스크랩 행을 실제로 추가·삭제한 같은 트랜잭션에서
     * 원자적 UPDATE로 ±1 한다({@code CompetitionRepository#incrementScrapCount}).
     * {@code updatable = false}: Hibernate는 엔티티 UPDATE에 모든 컬럼을 넣으므로, 공모전을 수정·저장할 때 읽어 둔 옛 값으로
     * 동시 스크랩 증감을 덮어쓰지 않게 엔티티 UPDATE에서 이 컬럼을 뺀다(JPQL 일괄 UPDATE는 영향 없음).
     */
    @Column(name = "scrap_count", nullable = false, updatable = false)
    @org.hibernate.annotations.ColumnDefault("0")
    private long scrapCount;

    public static Competition create(
            String title,
            Category category,
            String hostOrganization,
            String targetParticipants,
            String summary,
            Instant applicationStartAt,
            Instant applicationEndAt,
            PublicationStatus publicationStatus,
            VerificationStatus verificationStatus,
            User verifiedByUser
    ) {
        Competition competition = new Competition();
        competition.update(
                title,
                category,
                hostOrganization,
                targetParticipants,
                summary,
                applicationStartAt,
                applicationEndAt,
                publicationStatus,
                verificationStatus,
                verifiedByUser
        );
        return competition;
    }

    public void update(
            String title,
            Category category,
            String hostOrganization,
            String targetParticipants,
            String summary,
            Instant applicationStartAt,
            Instant applicationEndAt,
            PublicationStatus publicationStatus,
            VerificationStatus verificationStatus,
            User verifiedByUser
    ) {
        boolean verificationStatusChanged = this.verificationStatus != verificationStatus;
        this.title = title;
        this.category = category;
        this.hostOrganization = hostOrganization;
        this.targetParticipants = targetParticipants;
        this.summary = summary;
        this.applicationStartAt = applicationStartAt;
        this.applicationEndAt = applicationEndAt;
        this.publicationStatus = publicationStatus;
        this.verificationStatus = verificationStatus;
        if (isVerified(verificationStatus)) {
            // 검증 상태가 그대로 유지된 채 다른 필드만 수정되는 경우에는 verifiedAt을 다시 찍지 않는다
            // (최초 검증 시각을 보존). 상태가 실제로 바뀌었을 때만 검증 시각·검증자를 갱신한다.
            if (verificationStatusChanged || this.verifiedAt == null) {
                this.verifiedByUser = verifiedByUser;
                this.verifiedAt = Instant.now();
            }
        } else {
            this.verifiedByUser = null;
            this.verifiedAt = null;
        }
    }

    public void recordSubmission(User submitter, String sourceUrl, String sourceUrlHash) {
        if (submissionSourceUrlHash != null || publicationStatus != PublicationStatus.DRAFT
                || verificationStatus != VerificationStatus.MANUAL_REVIEW_PENDING) {
            throw new IllegalStateException("검토 대기 공모전에만 제출 정보를 기록할 수 있습니다.");
        }
        submittedByUser = Objects.requireNonNull(submitter);
        submissionSourceUrl = Objects.requireNonNull(sourceUrl);
        submissionSourceUrlHash = Objects.requireNonNull(sourceUrlHash);
    }

    public boolean isMemberSubmission() {
        return submissionSourceUrlHash != null;
    }

    /** 등록 경로(회원·AI·관리자)와 무관하게 공개 대기(DRAFT) 공모전을 승인해 공개하거나 반려한다. */
    public void reviewSubmission(boolean approved, User reviewer) {
        if (publicationStatus != PublicationStatus.DRAFT) {
            throw new IllegalStateException("공개 대기(DRAFT) 중인 공모전만 검토할 수 있습니다.");
        }
        if (approved) {
            verificationStatus = VerificationStatus.MANUALLY_VERIFIED;
            verifiedAt = Instant.now();
            verifiedByUser = Objects.requireNonNull(reviewer);
            publish();
        } else {
            verificationStatus = VerificationStatus.REJECTED;
            publicationStatus = PublicationStatus.REJECTED;
        }
    }

    /** 공개 중이고 한국 날짜로 주어진 날에 접수가 마감되는지 확인한다. */
    public boolean isPublishedAndDueOn(LocalDate date) {
        return publicationStatus == PublicationStatus.PUBLISHED && applicationEndAt != null
                && LocalDate.ofInstant(applicationEndAt, ZoneId.of("Asia/Seoul")).equals(date);
    }

    public void publish() {
        if (publicationStatus != PublicationStatus.DRAFT) {
            throw new IllegalArgumentException("임시 저장 상태의 공모전만 공개 승인할 수 있습니다.");
        }
        this.publicationStatus = PublicationStatus.PUBLISHED;
    }

    public void changeActivityType(ActivityType activityType) {
        this.activityType = Objects.requireNonNull(activityType, "활동 유형은 필수입니다.");
    }

    public void changePrizeInfo(String prizeInfo) {
        this.prizeInfo = prizeInfo;
    }

    public void changeTotalPrizeAmount(Long totalPrizeAmount) {
        this.totalPrizeAmount = totalPrizeAmount;
    }

    public void changeIsForEnrolledOnly(Boolean isForEnrolledOnly) {
        this.isForEnrolledOnly = isForEnrolledOnly;
    }

    public void changeParticipationType(ParticipationType participationType) {
        this.participationType = participationType;
    }

    /** Preserves dependent teams, scraps and review history while removing public visibility. */
    public void archive() {
        this.publicationStatus = PublicationStatus.ARCHIVED;
    }

    /** Verification is independent of publication and recruitment status. */
    public boolean isVerified() {
        return isVerified(verificationStatus);
    }

    private boolean isVerified(VerificationStatus verificationStatus) {
        return verificationStatus == VerificationStatus.AUTO_VERIFIED
                || verificationStatus == VerificationStatus.MANUALLY_VERIFIED;
    }

    @Getter
    @RequiredArgsConstructor
    public enum ActivityType {
        COMPETITION("공모전"), CONTEST("경진대회"), HACKATHON("해커톤"),
        SUPPORTERS("서포터즈"), VOLUNTEERING("봉사"), STARTUP("창업"),
        EDUCATION_PROGRAM("교육/프로그램"), OVERSEAS_EXPLORATION("해외탐방"),
        EVENT_NETWORKING("행사/네트워킹"), ETC("기타"), NOT_ACTIVITY("참여 가능한 활동이 아님");

        private final String displayName;

    }

    @Getter
    @RequiredArgsConstructor
    public enum Category {
        PLANNING_IDEA("기획/아이디어"),
        ADVERTISING_MARKETING("광고/마케팅"),
        AI_DATA("AI/데이터"),
        PAPER_REPORT("논문/리포트"),
        VIDEO_UCC_PHOTO("영상/UCC/사진"),
        DESIGN_CHARACTER_WEBTOON("디자인/캐릭터/웹툰"),
        WEB_MOBILE_IT("웹/모바일/IT"),
        GAME_SOFTWARE("게임/소프트웨어"),
        SCIENCE_ENGINEERING("과학/공학"),
        LITERATURE_WRITING_SCENARIO("문학/글/시나리오"),
        ARCHITECTURE_CONSTRUCTION_INTERIOR("건축/건설/인테리어"),
        NAMING_SLOGAN("네이밍/슬로건"),
        ENTERTAINMENT_ART_MUSIC("예체능/미술/음악"),
        ETC("기타");

        private final String displayName;
    }

    @Getter
    @RequiredArgsConstructor
    public enum ParticipationType {
        INDIVIDUAL("개인"), TEAM("팀"), BOTH("팀 · 개인 모두");

        private final String displayName;

        /** isTeam은 팀 신청 가능 여부만 뜻한다. true여도 개인 신청이 되는지는 알 수 없어 BOTH가 아니라 TEAM으로 본다. */
        public static ParticipationType fromIsTeam(Boolean isTeam) {
            if (isTeam == null) {
                return null;
            }
            return isTeam ? TEAM : INDIVIDUAL;
        }

        public boolean allowsTeam() {
            return this != INDIVIDUAL;
        }
    }

    public enum PublicationStatus { DRAFT, PUBLISHED, REJECTED, ARCHIVED }
    public enum VerificationStatus { AUTO_VERIFIED, UNVERIFIED, MANUAL_REVIEW_PENDING, MANUALLY_VERIFIED, REJECTED }
}
