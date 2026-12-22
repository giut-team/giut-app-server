package com.giut.server.auth.entity;

import com.giut.server.global.entity.BaseTimeEntity;
import com.giut.server.user.entity.User;
import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** 탈퇴한 회원의 Apple 연결을 끊는 데 쓰는 refresh token. 웹과 앱은 client ID가 달라 토큰도 따로 발급된다. */
@Entity
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Table(name = "apple_refresh_tokens", uniqueConstraints = @UniqueConstraint(
        name = "uk_apple_refresh_tokens_user_client", columnNames = {"user_id", "client_id"}))
public class AppleRefreshToken extends BaseTimeEntity {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false, foreignKey = @ForeignKey(name = "fk_apple_refresh_tokens_user"))
    private User user;

    @Column(name = "client_id", nullable = false, length = 100)
    private String clientId;

    @Column(name = "encrypted_token", nullable = false, length = 1024)
    private String encryptedToken;

    public static AppleRefreshToken create(User user, String clientId, String encryptedToken) {
        AppleRefreshToken token = new AppleRefreshToken();
        token.user = user;
        token.clientId = clientId;
        token.encryptedToken = encryptedToken;
        return token;
    }

    /** 다시 로그인하면 새로 받은 토큰으로 바꾼다. */
    public void replace(String encryptedToken) {
        this.encryptedToken = encryptedToken;
    }
}
