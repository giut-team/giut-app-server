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
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;

@Slf4j
@Service
@RequiredArgsConstructor
public class CompetitionDeadlineNotifier {
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    private static final int DAYS_BEFORE_DEADLINE = 3;

    private final CompetitionRepository competitions;
    private final CompetitionScrapRepository scraps;
    private final NotificationService notifications;
    private final TransactionTemplate transactions;
    private final Clock clock;

    /** 12시에 서버가 꺼져 있었으면 그날 18시까지 다시 확인한다. 이미 보낸 알림은 dedupKey로 거른다. */
    @Scheduled(cron = "0 0 12-18 * * *", zone = "Asia/Seoul")
    public void notifyUpcomingDeadlines() {
        LocalDate deadlineDate = LocalDate.ofInstant(clock.instant(), SEOUL).plusDays(DAYS_BEFORE_DEADLINE);
        Instant from = deadlineDate.atStartOfDay(SEOUL).toInstant();
        Instant until = deadlineDate.plusDays(1).atStartOfDay(SEOUL).toInstant();
        List<Long> ids = competitions.findIdsByDeadlineBetween(Competition.PublicationStatus.PUBLISHED, from, until);
        for (Long id : ids) {
            try {
                transactions.executeWithoutResult(status -> notifyCompetition(id, deadlineDate));
            } catch (RuntimeException exception) {
                log.error("공모전 마감 알림 생성 실패. competitionId={}", id, exception);
            }
        }
    }

    private void notifyCompetition(Long id, LocalDate deadlineDate) {
        Competition competition = competitions.findByIdForUpdate(id).orElse(null);
        if (competition == null || !competition.isPublishedAndDueOn(deadlineDate)) {
            return;
        }
        String title = "스크랩한 공모전이 %d월 %d일에 마감돼요"
                .formatted(deadlineDate.getMonthValue(), deadlineDate.getDayOfMonth());
        List<NotificationCommand> commands = scraps.findUserIdsByCompetitionId(id).stream()
                .map(userId -> new NotificationCommand(userId, Notification.Type.COMPETITION_DEADLINE_SOON,
                        title, competition.getTitle(), "/competitions/" + id,
                        Map.of("competitionId", id), "competition-deadline:" + id + ":" + deadlineDate + ":" + userId))
                .toList();
        notifications.createAll(commands, clock.instant());
    }
}
