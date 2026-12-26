package com.giut.server.auth.service;

import com.giut.server.auth.repository.AppleRefreshTokenRepository;
import com.giut.server.global.alert.DiscordAlertService;
import com.giut.server.user.entity.User;
import com.giut.server.user.repository.UserRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;

/**
 * 탈퇴한 지 하루가 지났는데 카카오·Apple 연결이 남은 회원이 있는지 매일 확인해 Discord로 알린다.
 * 실패한 횟수가 아니라 남은 회원을 센다. 그래서 요청이 계속 실패할 때뿐 아니라 키가 없어 {@link KakaoUnlinkWorker}가 실행되지 않을 때도 알 수 있다.
 */
@Slf4j
@Component
class RemainingSocialLinkMonitor {

    private final UserRepository userRepository;
    private final AppleRefreshTokenRepository appleRefreshTokenRepository;
    private final DiscordAlertService discordAlertService;
    private final boolean enabled;

    RemainingSocialLinkMonitor(UserRepository userRepository,
                               AppleRefreshTokenRepository appleRefreshTokenRepository,
                               DiscordAlertService discordAlertService,
                               @Value("${DISCORD_SOCIAL_UNLINK_ENABLED:true}") boolean enabled) {
        this.userRepository = userRepository;
        this.appleRefreshTokenRepository = appleRefreshTokenRepository;
        this.discordAlertService = discordAlertService;
        this.enabled = enabled;
    }

    @Scheduled(cron = "0 0 10 * * *", zone = "Asia/Seoul")
    void alertRemainingLinks() {
        if (!enabled) {
            return;
        }
        // 정상이면 몇 분 안에 끊기므로 하루가 지나도 남아 있으면 사람이 확인해야 한다. 탈퇴한 시각은 updatedAt으로 본다.
        LocalDateTime withdrawnBefore = LocalDateTime.now().minusDays(1);
        long kakaoMembers = userRepository
                .countByStatusAndKakaoIdIsNotNullAndKakaoUnlinkedAtIsNullAndUpdatedAtBefore(
                        User.Status.DELETED, withdrawnBefore);
        long appleMembers = appleRefreshTokenRepository
                .countUsersByStatusAndUpdatedAtBefore(User.Status.DELETED, withdrawnBefore);
        if (kakaoMembers == 0 && appleMembers == 0) {
            return;
        }
        log.warn("Withdrawn members still have social links. kakao={}, apple={}", kakaoMembers, appleMembers);
        discordAlertService.sendAlert("탈퇴 회원 연결 알림", "⚠️ **탈퇴한 회원의 소셜 연결이 남아 있습니다**",
                "탈퇴한 지 하루가 지난 회원: 카카오 " + kakaoMembers + "명, Apple " + appleMembers + "명"
                        + "\n카카오 어드민 키와 호출 허용 IP, Apple 키 설정, 서버 로그를 확인하세요."
                        + "\n원인을 고치면 1분마다 도는 작업이 남은 회원을 처리합니다.");
    }
}
