package com.giut.server.auth.service;

import com.giut.server.auth.dto.response.LoginResponse;
import com.giut.server.auth.repository.AppleRefreshTokenRepository;
import com.giut.server.auth.security.JwtProvider;
import com.giut.server.bugreport.repository.BugReportRepository;
import com.giut.server.global.exception.ConflictException;
import com.giut.server.notification.entity.Notification;
import com.giut.server.notification.service.NotificationCommand;
import com.giut.server.notification.service.NotificationService;
import com.giut.server.user.entity.User;
import com.giut.server.user.repository.UserRepository;
import com.giut.server.user.service.AccountLinkPolicy;
import com.giut.server.user.service.UniversityEmailVerificationCodeStore;
import com.giut.server.user.service.UniversityEmailVerificationCodeStore.LinkableAccount;
import com.giut.server.user.service.UserEmailEncryptor;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;

/** 새로 로그인한 빈 계정의 로그인 수단을, 같은 학교 이메일로 인증한 기존 계정으로 옮긴다. */
@Slf4j
@Service
@RequiredArgsConstructor
public class AccountLinkService {

    private final UniversityEmailVerificationCodeStore codeStore;
    private final UserRepository userRepository;
    private final AccountLinkPolicy accountLinkPolicy;
    private final AppleRefreshTokenRepository appleRefreshTokenRepository;
    private final BugReportRepository bugReportRepository;
    private final NotificationService notificationService;
    private final JwtProvider jwtProvider;
    private final LoginSessionService loginSessionService;
    private final UserEmailEncryptor userEmailEncryptor;

    /** @return 기존 계정으로 로그인한 결과. 새 계정은 삭제된다. */
    @Transactional
    public LoginResponse link(Long newAccountId) {
        Long existingId = codeStore.requireLinkableAccount(newAccountId).userId();
        // 회원 두 명을 잠그는 차단·추천과 교착되지 않도록 같은 순서로, ID가 작은 계정부터 잠근다.
        User first = lockUser(Math.min(newAccountId, existingId));
        User second = lockUser(Math.max(newAccountId, existingId));
        User newAccount = first.getId().equals(newAccountId) ? first : second;
        User existing = first.getId().equals(newAccountId) ? second : first;
        // 잠금을 기다리는 동안 승인이 만료되거나 취소되고 두 계정도 바뀔 수 있어, 잠근 뒤 다시 확인한다.
        LinkableAccount linkable = codeStore.requireLinkableAccount(newAccountId);
        if (!linkable.userId().equals(existingId)
                || !linkable.universityEmailHash().equals(existing.getUniversityEmailHash())
                || !accountLinkPolicy.canLink(newAccount, existing)) {
            throw notLinkable(null);
        }

        appleRefreshTokenRepository.moveAll(newAccount, existing);
        bugReportRepository.moveAll(newAccount, existing);
        deleteAndFlush(newAccount);
        existing.takeSocialIdsOf(newAccount);
        notifyLinked(newAccount, existing);
        log.info("Social account linked. userId={}, deletedUserId={}, provider={}",
                existing.getId(), newAccountId, newAccount.getOauthProvider());

        return new LoginResponse(
                existing.getId(),
                userEmailEncryptor.decrypt(existing.getEmail()),
                existing.getNickname(),
                existing.getRole(),
                jwtProvider.generateAccessToken(existing),
                loginSessionService.start(existing),
                "Bearer"
        );
    }

    private User lockUser(Long userId) {
        return userRepository.findByIdForUpdate(userId).orElseThrow(() -> notLinkable(null));
    }

    /** 같은 소셜 회원 ID가 두 행에 있으면 UNIQUE에 걸리므로, 옮기기 전에 삭제를 먼저 반영한다. */
    private void deleteAndFlush(User newAccount) {
        try {
            userRepository.delete(newAccount);
            userRepository.flush();
        } catch (DataIntegrityViolationException e) {
            // 엔티티를 지운 예전 테이블(profile_scraps 등)의 기록은 정책이 보지 못하고 외래 키가 막는다.
            log.warn("Social account link rejected by remaining records. userId={}", newAccount.getId(), e);
            throw notLinkable(e);
        }
    }

    private static ConflictException notLinkable(Throwable cause) {
        return new ConflictException("연결할 수 없는 계정입니다. 학교 이메일 인증을 다시 진행해 주세요.", cause);
    }

    private void notifyLinked(User newAccount, User existing) {
        String provider = newAccount.getOauthProvider().getDisplayName();
        notificationService.createAll(List.of(new NotificationCommand(
                existing.getId(), Notification.Type.SYSTEM, provider + " 로그인이 연결됐어요",
                "이제 " + provider + "로도 로그인할 수 있어요. 직접 연결하지 않았다면 바로 문의해 주세요.",
                null, null, "account-linked:" + newAccount.getId())), Instant.now());
    }
}
