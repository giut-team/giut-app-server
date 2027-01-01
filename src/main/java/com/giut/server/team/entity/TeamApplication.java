package com.giut.server.team.entity;

import com.giut.server.global.entity.BaseTimeEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.Comparator;
import java.util.List;

@Entity
@Table(
        name = "team_applications",
        indexes = {
                @Index(name = "idx_team_applications_team_id", columnList = "team_id"),
                @Index(name = "idx_team_applications_user_id", columnList = "user_id"),
                @Index(name = "idx_team_applications_history", columnList = "user_id, type, applied_at, id"),
                @Index(name = "idx_team_applications_team_status", columnList = "team_id, status")
        }
)
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class TeamApplication extends BaseTimeEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "team_id", nullable = false)
    private Long teamId;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Column(length = 500)
    private String message;

    @Column(name = "role_code", length = 40)
    private String roleCode;

    @Column(name = "assigned_role_code", length = 40)
    private String assignedRoleCode;

    @Column(name = "rejection_reason", length = 500)
    private String rejectionReason;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private Status status;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Type type;

    @Column(name = "applied_at", nullable = false)
    private Instant appliedAt;

    @Column(name = "decided_at")
    private Instant decidedAt;

    @Column(name = "weekly_available_hours")
    private Integer weeklyAvailableHours;

    // 지원서와 함께 읽는 소수의 선택값이라 별도 조인 없이 한 행에 저장한다.
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "meeting_time_slots", columnDefinition = "json")
    private List<MeetingTimeSlot> meetingTimeSlots;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "meeting_availability", columnDefinition = "json")
    private List<MeetingAvailability> meetingAvailability;

    public enum MeetingTimeSlot {
        MORNING,
        AFTERNOON,
        EVENING
    }

    public enum Type {
        APPLICATION, // 사용자가 팀에 지원
        INVITATION // 팀장이 팀원에게 제안
    }

    public enum Status {
        PENDING,
        APPROVED,
        REJECTED,
        CANCELED
    }

    public static TeamApplication create(Long teamId, Long userId, String roleCode, String message) {
        return create(teamId, userId, roleCode, message, null, List.of());
    }

    public static TeamApplication create(
            Long teamId, Long userId, String roleCode, String message,
            Integer weeklyAvailableHours, List<MeetingTimeSlot> meetingTimeSlots
    ) {
        return create(teamId, userId, roleCode, message, weeklyAvailableHours, meetingTimeSlots, null);
    }

    public static TeamApplication create(
            Long teamId, Long userId, String roleCode, String message,
            Integer weeklyAvailableHours, List<MeetingTimeSlot> meetingTimeSlots,
            List<MeetingAvailability> meetingAvailability
    ) {
        TeamApplication application = new TeamApplication();
        application.teamId = teamId;
        application.userId = userId;
        application.roleCode = roleCode;
        application.message = message;
        application.status = Status.PENDING;
        application.type = Type.APPLICATION;
        application.appliedAt = Instant.now();
        application.weeklyAvailableHours = weeklyAvailableHours;
        application.meetingTimeSlots = meetingTimeSlots == null || meetingTimeSlots.isEmpty()
                ? null : meetingTimeSlots.stream().sorted().toList();
        if (meetingAvailability != null && !meetingAvailability.isEmpty()) {
            application.meetingAvailability = meetingAvailability.stream()
                    .map(day -> new MeetingAvailability(day.dayOfWeek(), day.timeSlots().stream().sorted().toList()))
                    .sorted(Comparator.comparing(MeetingAvailability::dayOfWeek))
                    .toList();
            application.meetingTimeSlots = application.meetingAvailability.stream()
                    .flatMap(day -> day.timeSlots().stream()).distinct().sorted().toList();
        }
        return application;
    }

    public static TeamApplication createInvitation(Long teamId, Long userId, String roleCode, String message) {

        TeamApplication invitation = create(teamId, userId, roleCode, message);

        invitation.type = Type.INVITATION;

        return invitation;
    }

    public void approve(String assignedRoleCode) {
        this.status = Status.APPROVED;
        this.assignedRoleCode = assignedRoleCode;
        this.decidedAt = Instant.now();
    }

    public void reject(String rejectionReason) {
        reject(rejectionReason, Instant.now());
    }

    public void reject(String rejectionReason, Instant decidedAt) {
        this.status = Status.REJECTED;
        this.rejectionReason = rejectionReason;
        this.decidedAt = decidedAt;
    }

    public void cancel() {
        this.status = Status.CANCELED;
        this.decidedAt = Instant.now();
    }
}
