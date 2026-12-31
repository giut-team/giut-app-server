package com.giut.server.bugreport.entity;

import com.giut.server.global.entity.BaseTimeEntity;
import com.giut.server.user.entity.User;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.ForeignKey;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;

@Entity
@Getter
@Table(name = "bug_reports", indexes = {
        @Index(name = "idx_bug_reports_reporter_created", columnList = "reporter_user_id, created_at"),
        @Index(name = "idx_bug_reports_status_created", columnList = "status, created_at")
})
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class BugReport extends BaseTimeEntity {

    public static final int MAX_CONTENT_LENGTH = 1000;
    public static final int MAX_APP_VERSION_LENGTH = 50;
    public static final int MAX_DEVICE_LENGTH = 100;
    public static final int MAX_SCREEN_LENGTH = 100;
    public static final int MAX_REPLY_LENGTH = 1000;

    public enum Status {
        RECEIVED,
        RESOLVED
    }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "reporter_user_id", nullable = false,
            foreignKey = @ForeignKey(name = "fk_bug_reports_reporter"))
    private User reporter;

    @Column(nullable = false, length = MAX_CONTENT_LENGTH)
    private String content;

    @Column(name = "app_version", length = MAX_APP_VERSION_LENGTH)
    private String appVersion;

    @Column(length = MAX_DEVICE_LENGTH)
    private String device;

    @Column(length = MAX_SCREEN_LENGTH)
    private String screen;

    // MySQL ENUM이 아닌 VARCHAR로 둔다. 새 상태를 추가할 때 DDL 변경이 필요 없다.
    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(nullable = false, length = 20)
    private Status status;

    @Column(name = "resolved_at")
    private Instant resolvedAt;

    @Column(length = MAX_REPLY_LENGTH)
    private String reply;

    @Column(name = "replied_at")
    private Instant repliedAt;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "replied_by_user_id", foreignKey = @ForeignKey(name = "fk_bug_reports_replier"))
    private User repliedBy;

    public static BugReport create(User reporter, String content, String appVersion, String device, String screen,
                                   Instant now) {
        BugReport report = new BugReport();
        report.reporter = reporter;
        report.content = content;
        report.appVersion = appVersion;
        report.device = device;
        report.screen = screen;
        report.status = Status.RECEIVED;
        report.createdAt = now;
        return report;
    }

    public void resolve(Instant now) {
        status = Status.RESOLVED;
        resolvedAt = now;
    }
}
