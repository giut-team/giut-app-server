package com.giut.server.user.entity;

import com.giut.server.profile.entity.UserProfile;
import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.RequiredArgsConstructor;
import org.hibernate.annotations.ColumnDefault;

import java.time.LocalDateTime;

@Entity
@Getter
@Table(name = "users", uniqueConstraints = {
        @UniqueConstraint(name = "uk_users_kakao_id", columnNames = "kakao_id"),
        @UniqueConstraint(name = "uk_users_apple_id", columnNames = "apple_id")},
        indexes = @Index(name = "idx_users_email", columnList = "email"))
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class User {

    public static final int MAX_NICKNAME_LENGTH = 50;
    public static final String WITHDRAWN_NICKNAME = "탈퇴한 회원";

    public enum Role {
        STUDENT,
        ADMIN
    }

    public enum Status {
        ACTIVE,
        SUSPENDED,
        DELETED
    }

    @Getter
    @RequiredArgsConstructor
    public enum OAuthProvider {
        KAKAO("카카오"),
        APPLE("Apple");

        private final String displayName;
    }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** 일반 회원은 암호화한 값이고, 이메일로 로그인하는 관리자만 원문이다. */
    @Column(nullable = false, length = 512)
    private String email;

    @Column(name = "password_hash", length = 255)
    private String passwordHash;

    @Column(nullable = false, length = MAX_NICKNAME_LENGTH)
    private String nickname;

    @Enumerated(EnumType.STRING)
    @Column(name = "oauth_provider", length = 20)
    private OAuthProvider oauthProvider;

    @Column(name = "oauth_provider_id", unique = true, length = 100)
    private String oauthProviderId;

    @Column(name = "kakao_id", length = 100)
    private String kakaoId;

    @Column(name = "apple_id", length = 100)
    private String appleId;

    @Column(name = "student_no", unique = true, length = 30)
    private String studentNo;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20, columnDefinition = "varchar(20)")
    private Role role;

    /** 학교 이메일의 HMAC 값. 원문은 저장하지 않으며, 컬럼 이름은 원문을 저장하던 때 그대로다. */
    @Column(name = "university_email", unique = true, length = 255)
    private String universityEmailHash;

    @Column(name = "university_verified_at")
    private LocalDateTime universityVerifiedAt;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20, columnDefinition = "varchar(20)")
    private Status status;

    @Column(name = "token_version", nullable = false)
    @ColumnDefault("0")
    private long tokenVersion = 0L;

    /** 탈퇴한 카카오 회원의 카카오 연결을 끊은 시각. 아직 끊지 않았으면 null */
    @Column(name = "kakao_unlinked_at")
    private LocalDateTime kakaoUnlinkedAt;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;

    @OneToOne(mappedBy = "user", fetch = FetchType.LAZY)
    private UserProfile profile;

    public static User createAdmin(String email, String passwordHash, String nickname) {
        User user = new User();
        user.email = email;
        user.passwordHash = passwordHash;
        user.nickname = nickname;
        user.role = Role.ADMIN;
        user.status = Status.ACTIVE;
        user.createdAt = LocalDateTime.now();
        user.updatedAt = user.createdAt;
        return user;
    }

    public static User createOAuthUser(
            String email,
            String nickname,
            OAuthProvider oauthProvider,
            String oauthProviderId
    ) {
        User user = new User();
        user.email = email;
        user.nickname = nickname;
        user.oauthProvider = oauthProvider;
        user.oauthProviderId = oauthProviderId;
        switch (oauthProvider) {
            case KAKAO -> user.kakaoId = oauthProviderId;
            case APPLE -> user.appleId = oauthProviderId;
            default -> throw new IllegalStateException("회원 ID를 저장할 컬럼이 없는 로그인 제공자입니다: " + oauthProvider);
        }
        user.role = Role.STUDENT;
        user.status = Status.ACTIVE;
        user.createdAt = LocalDateTime.now();
        user.updatedAt = user.createdAt;
        return user;
    }

    public void verifyUniversityEmail(String universityEmailHash) {
        this.universityEmailHash = universityEmailHash;
        this.universityVerifiedAt = LocalDateTime.now();
        this.updatedAt = this.universityVerifiedAt;
    }

    public void revokeUniversityVerification() {
        // 이미 미인증 상태면 조용히 반환 — updatedAt을 불필요하게 갱신하지 않기 위함.
        if (universityEmailHash == null && universityVerifiedAt == null) {
            return;
        }
        this.universityEmailHash = null;
        this.universityVerifiedAt = null;
        this.updatedAt = LocalDateTime.now();
    }

    /** 회원마다 카카오 하나, Apple 하나만 저장하므로 두 계정의 로그인 제공자가 겹치지 않아야 옮길 수 있다. */
    public boolean canTakeSocialIdsOf(User other) {
        return (other.kakaoId != null || other.appleId != null)
                && (kakaoId == null || other.kakaoId == null)
                && (appleId == null || other.appleId == null);
    }

    /** 삭제한 계정의 로그인 수단을 이 회원으로 옮긴다. 이메일과 처음 가입한 제공자는 그대로 둔다. */
    public void takeSocialIdsOf(User deleted) {
        if (deleted.kakaoId != null) {
            this.kakaoId = deleted.kakaoId;
        }
        if (deleted.appleId != null) {
            this.appleId = deleted.appleId;
        }
        this.updatedAt = LocalDateTime.now();
    }

    public void updateNickname(String nickname) {
        this.nickname = nickname;
        this.updatedAt = LocalDateTime.now();
    }

    public void withdraw() {
        // 중복 탈퇴 요청에도 상태·시각이 다시 덮어써지지 않게 멱등하게 처리.
        if (status == Status.DELETED) {
            return;
        }
        this.status = Status.DELETED;
        this.updatedAt = LocalDateTime.now();
    }

    /** 탈퇴한 회원의 개인정보를 지운다. 카카오·Apple 회원 ID는 연결을 끊는 데 필요해 남기고 {@link #releaseSocialId}로 따로 지운다. */
    public void erasePersonalInfo() {
        // email은 NULL을 넣을 수 없어 회원마다 다른 값으로 바꾼다.
        this.email = "withdrawn-" + id;
        this.nickname = WITHDRAWN_NICKNAME;
        this.studentNo = null;
        this.universityEmailHash = null;
        this.universityVerifiedAt = null;
        this.oauthProviderId = null;
    }

    /** 같은 소셜 계정으로 새 회원이 가입할 수 있게 회원 ID를 비운다. */
    public void releaseSocialId(OAuthProvider provider) {
        switch (provider) {
            case KAKAO -> this.kakaoId = null;
            case APPLE -> this.appleId = null;
        }
    }

    /** 발급된 모든 토큰을 서버 측에서 무효화한다(로그아웃용). */
    public void bumpTokenVersion() {
        this.tokenVersion++;
    }
}
