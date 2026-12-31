package com.giut.server.competition.service;

import com.giut.server.competition.entity.Competition;
import com.giut.server.competition.repository.CompetitionRepository;
import com.giut.server.competition.repository.CompetitionScrapRepository;
import com.giut.server.notification.entity.Notification;
import com.giut.server.notification.service.NotificationCommand;
import com.giut.server.notification.service.NotificationService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;

@Slf4j
@Service
@RequiredArgsConstructor
public class CompetitionDeadlineNotifier {
    private final CompetitionRepository competitions;
    private final CompetitionScrapRepository scraps;
    private final NotificationService notifications;
    private final TransactionTemplate transactions;
    private final Clock clock;

    @Scheduled(initialDelayString = "${app.notifications.deadline.initial-delay:1m}",
            fixedDelayString = "${app.notifications.deadline.poll-interval:1h}")
    public void notifyUpcomingDeadlines() {
        Instant now = clock.instant();
        List<Long> ids = competitions.findDeadlineNotificationCandidateIds(
                Competition.PublicationStatus.PUBLISHED, now, now.plus(Duration.ofDays(3)));
        for (Long id : ids) {
            try {
                transactions.executeWithoutResult(status -> notifyCompetition(id, now));
            } catch (RuntimeException exception) {
                log.error("공모전 마감 알림 생성 실패. competitionId={}", id, exception);
            }
        }
    }

    private void notifyCompetition(Long id, Instant now) {
        Competition competition = competitions.findByIdForUpdate(id).orElse(null);
        if (competition == null || competition.getPublicationStatus() != Competition.PublicationStatus.PUBLISHED
                || competition.getApplicationEndAt() == null
                || !competition.getApplicationEndAt().isAfter(now)
                || competition.getApplicationEndAt().isAfter(now.plus(Duration.ofDays(3)))) {
            return;
        }
        List<NotificationCommand> commands = scraps.findUserIdsByCompetitionId(id).stream()
                .map(userId -> new NotificationCommand(userId, Notification.Type.COMPETITION_DEADLINE_SOON,
                        "스크랩한 공모전 마감이 다가와요", competition.getTitle(), "/competitions/" + id,
                        Map.of("competitionId", id), "competition-deadline:" + id + ":" + userId))
                .toList();
        notifications.createAll(commands, now);
    }
}
