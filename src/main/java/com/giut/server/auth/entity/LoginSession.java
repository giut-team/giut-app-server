package com.giut.server.auth.entity;

import com.giut.server.user.entity.User;
import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.OnDelete;
import org.hibernate.annotations.OnDeleteAction;

import java.time.Duration;
import java.time.Instant;

/**
 * 로그인 한 번의 기록. 리프레시 토큰에 이 기록의 ID와 순번을 넣고, 순번이 지난 토큰을 이미 쓴 토큰으로 본다.
 * 회원을 삭제하면 DB가 함께 지운다({@code ON DELETE CASCADE}).
 */
@Entity
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Table(name = "login_sessions", indexes = @Index(name = "idx_login_sessions_expires_at", columnList = "expires_at"))
public class LoginSession {
    /** 응답을 받지 못한 앱이 바로 전 토큰을 다시 보내도 받아 주는 시간. */
    private static final Duration RETRY_WINDOW = Duration.ofMinutes(5);

    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @OnDelete(action = OnDeleteAction.CASCADE)
    @JoinColumn(name = "user_id", nullable = false, updatable = false,
            foreignKey = @ForeignKey(name = "fk_login_sessions_user"))
    private User user;

    /** 마지막으로 발급한 리프레시 토큰의 순번. */
    @Column(name = "refresh_sequence", nullable = false)
    private long refreshSequence;

    /** 지금 순번의 토큰을 처음 발급한 시각. */
    @Column(name = "rotated_at", nullable = false)
    private Instant rotatedAt;

    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    public static LoginSession start(User user, Instant now, Instant expiresAt) {
        LoginSession session = new LoginSession();
        session.user = user;
        session.refreshSequence = 1;
        session.rotatedAt = now;
        session.expiresAt = expiresAt;
        session.createdAt = now;
        return session;
    }

    public boolean isLatest(long sequence) {
        return sequence == refreshSequence;
    }

    /** 바로 전 토큰이고 새 토큰으로 바뀐 지 얼마 안 됐으면, 유출이 아니라 동시 요청이나 재시도로 본다. */
    public boolean isRetry(long sequence, Instant now) {
        return sequence == refreshSequence - 1 && now.isBefore(rotatedAt.plus(RETRY_WINDOW));
    }

    public void rotate(Instant now, Instant expiresAt) {
        this.refreshSequence++;
        this.rotatedAt = now;
        this.expiresAt = expiresAt;
    }
}
