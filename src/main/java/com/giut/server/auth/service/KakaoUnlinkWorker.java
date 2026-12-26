package com.giut.server.auth.service;

import com.giut.server.user.entity.User;
import com.giut.server.user.repository.KakaoUnlinkTarget;
import com.giut.server.user.repository.UserRepository;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 탈퇴한 회원의 카카오 연결을 끊는다. 카카오 회원 ID가 있는 탈퇴 회원 중 연결을 끊은 시각이 없는 회원이 곧 할 일 목록이다.
 * 성공한 회원에게만 시각을 남기므로, 실패한 회원은 다음 실행에서 다시 시도한다. 성공하면 카카오 회원 ID도 지운다. 어드민 키가 없으면 실행하지 않는다.
 *
 * <p>카카오 응답을 기다리느라 다른 예약 작업을 막지 않도록 전용 스레드 하나에서 DB 트랜잭션 없이 실행한다.
 * 시각을 남기기 전에 서버가 멈추면 같은 회원을 또 요청하지만, 이미 끊긴 회원은 성공으로 처리한다.
 */
@Slf4j
@Component
class KakaoUnlinkWorker {

    private final UserRepository userRepository;
    private final KakaoService kakaoService;
    private final boolean enabled;
    private final AtomicBoolean running = new AtomicBoolean();
    private final ExecutorService executor = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "kakao-unlink");
        thread.setDaemon(true);
        return thread;
    });

    KakaoUnlinkWorker(UserRepository userRepository, KakaoService kakaoService,
                      @Value("${kakao.admin-key:}") String adminKey,
                      @Value("${kakao.unlink.worker-enabled:true}") boolean workerEnabled) {
        this.userRepository = userRepository;
        this.kakaoService = kakaoService;
        this.enabled = workerEnabled && !adminKey.isBlank();
    }

    @Scheduled(initialDelayString = "1m", fixedDelayString = "1m")
    void scheduledUnlink() {
        if (!enabled || !running.compareAndSet(false, true)) {
            return;
        }
        executor.execute(() -> {
            try {
                unlinkWithdrawnMembers();
            } catch (RuntimeException e) {
                log.warn("Finding Kakao members to unlink failed", e);
            } finally {
                running.set(false);
            }
        });
    }

    void unlinkWithdrawnMembers() {
        for (KakaoUnlinkTarget member : userRepository.findByStatusAndKakaoIdIsNotNullAndKakaoUnlinkedAtIsNullOrderById(
                User.Status.DELETED)) {
            if (executor.isShutdown()) {
                return;
            }
            try {
                // 목록을 읽은 뒤 같은 카카오 계정으로 다시 가입했으면 새 회원의 연결이 끊기므로 요청하지 않는다.
                if (!userRepository.existsByIdAndStatusAndKakaoId(
                        member.getId(), User.Status.DELETED, member.getKakaoId())) {
                    continue;
                }
                kakaoService.unlink(member.getKakaoId());
                userRepository.markKakaoUnlinked(member.getId(), LocalDateTime.now());
                log.info("Kakao member unlinked. userId={}", member.getId());
            } catch (RuntimeException e) {
                // 한 회원의 실패가 다른 회원의 연결 해제를 막지 않게 한다.
                log.warn("Kakao unlink will be retried. userId={}, reason={}", member.getId(), e.toString());
            }
        }
    }

    @PreDestroy
    void shutdown() {
        executor.shutdownNow();
    }
}
