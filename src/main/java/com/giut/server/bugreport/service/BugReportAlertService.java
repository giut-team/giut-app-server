package com.giut.server.bugreport.service;

import com.giut.server.bugreport.event.BugReportCreatedEvent;
import com.giut.server.global.alert.DiscordWebhookSender;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import java.net.URI;

/** 버그 리포트가 접수되면 Discord에 알린다. 전달을 보장하지 않으므로 빠짐없는 기록은 관리자 목록에서 본다. */
@Service
public class BugReportAlertService {

    private static final Logger logger = LoggerFactory.getLogger(BugReportAlertService.class);

    private final DiscordWebhookSender sender;
    private final URI webhook;
    private final String environment;

    public BugReportAlertService(
            DiscordWebhookSender sender,
            @Value("${DISCORD_BUG_REPORT_WEBHOOK_URL:${DISCORD_ALERT_WEBHOOK_URL:}}") String webhookUrl,
            @Value("${APP_ENVIRONMENT:unknown}") String environment) {
        this.sender = sender;
        this.webhook = DiscordWebhookSender.parseWebhook(webhookUrl);
        this.environment = environment;
        if (webhook == null && !webhookUrl.isBlank()) {
            logger.warn("버그 리포트 알림 URL 형식이 올바르지 않아 해당 알림을 비활성화했습니다.");
        }
    }

    // 커밋된 뒤에만 보낸다. 커밋 전에 보내면 저장이 취소된 리포트를 알릴 수 있다.
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onCreated(BugReportCreatedEvent event) {
        if (webhook == null) {
            return;
        }
        String content = "🐞 **기웃 버그 리포트 접수 알림**"
                + "\n환경: " + environment
                + "\n리포트 번호: " + event.reportId()
                + "\n접수 시각(UTC): " + event.createdAt()
                + "\n관리자 목록 조회: GET /api/admin/bug-reports"
                + "\n내용과 보낸 사람은 관리자 화면에서 확인하세요.";
        sender.send(webhook, content).subscribe(null, error -> logger.warn(
                "Discord 버그 리포트 알림 전송 실패 (reportId={}, {}); 접수된 리포트는 유지됩니다.",
                event.reportId(), error.getClass().getSimpleName()));
    }
}
