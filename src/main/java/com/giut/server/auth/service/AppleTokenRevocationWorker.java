package com.giut.server.auth.service;

import com.giut.server.auth.entity.AppleRefreshToken;
import com.giut.server.auth.repository.AppleRefreshTokenRepository;
import com.giut.server.user.entity.User;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 탈퇴한 회원의 Apple 연결을 끊는다. 탈퇴한 회원의 저장된 토큰이 곧 할 일 목록이다.
 * 폐기에 성공한 토큰만 지우므로, 실패한 토큰은 다음 실행에서 다시 시도한다. 토큰이 모두 없어지면 Apple 회원 ID도 지운다.
 *
 * <p>Apple 응답을 기다리느라 다른 예약 작업을 막지 않도록 전용 스레드 하나에서 DB 트랜잭션 없이 실행한다.
 * 토큰을 지우기 전에 서버가 멈추면 같은 토큰을 또 폐기하지만, Apple은 이미 무효인 토큰에도 성공으로 응답한다.
 */
@Slf4j
@Component
class AppleTokenRevocationWorker {

    private final AppleRefreshTokenRepository appleRefreshTokenRepository;
    private final AppleTokenEncryptor appleTokenEncryptor;
    private final AppleTokenClient appleTokenClient;
    private final boolean enabled;
    private final AtomicBoolean running = new AtomicBoolean();
    private final ExecutorService executor = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "apple-token-revocation");
        thread.setDaemon(true);
        return thread;
    });

    AppleTokenRevocationWorker(AppleRefreshTokenRepository appleRefreshTokenRepository,
                               AppleTokenEncryptor appleTokenEncryptor, AppleTokenClient appleTokenClient,
                               @Value("${apple.token-revocation.worker-enabled:true}") boolean enabled) {
        this.appleRefreshTokenRepository = appleRefreshTokenRepository;
        this.appleTokenEncryptor = appleTokenEncryptor;
        this.appleTokenClient = appleTokenClient;
        this.enabled = enabled;
    }

    @Scheduled(initialDelayString = "1m", fixedDelayString = "1m")
    void scheduledRevocation() {
        if (!enabled || !running.compareAndSet(false, true)) {
            return;
        }
        executor.execute(() -> {
            try {
                revokeWithdrawnMembers();
            } catch (RuntimeException e) {
                log.warn("Finding Apple tokens to revoke failed", e);
            } finally {
                running.set(false);
            }
        });
    }

    void revokeWithdrawnMembers() {
        for (AppleRefreshToken token : appleRefreshTokenRepository.findByUser_StatusOrderById(User.Status.DELETED)) {
            if (executor.isShutdown()) {
                return;
            }
            try {
                // 목록을 읽은 뒤 같은 Apple 계정으로 다시 가입했으면 토큰이 새 회원에게 옮겨졌으므로 폐기하지 않는다.
                if (!appleRefreshTokenRepository.existsByIdAndUser_Status(token.getId(), User.Status.DELETED)) {
                    continue;
                }
                appleTokenClient.revokeRefreshToken(
                        appleTokenEncryptor.decrypt(token.getEncryptedToken()), token.getClientId());
                appleRefreshTokenRepository.deleteRevoked(token.getId(), token.getEncryptedToken());
                appleRefreshTokenRepository.clearAppleIdIfAllRevoked(token.getUser().getId());
                log.info("Apple token revoked. tokenId={}", token.getId());
            } catch (RuntimeException e) {
                // 한 토큰의 실패(Apple 오류, 설정 누락, 깨진 값)가 다른 회원의 폐기를 막지 않게 한다.
                log.warn("Apple token revocation will be retried. tokenId={}, reason={}", token.getId(), e.toString());
            }
        }
    }

    @PreDestroy
    void shutdown() {
        executor.shutdownNow();
    }
}
