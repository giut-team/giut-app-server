package com.giut.server.team.service;

import com.giut.server.competition.entity.Competition;
import com.giut.server.team.entity.Team;
import com.giut.server.team.repository.TeamRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;

/** 공모전 접수 마감 전날, 아직 참가를 확정하지 않은 팀의 팀장에게 알린다. */
@Slf4j
@Service
@RequiredArgsConstructor
public class TeamDeadlineNotifier {
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");

    private final TeamRepository teams;
    private final TeamNotifier teamNotifier;
    private final TransactionTemplate transactions;
    private final Clock clock;

    /** 12시에 서버가 꺼져 있었으면 그날 18시까지 다시 확인한다. 이미 보낸 알림은 dedupKey로 거른다. */
    @Scheduled(cron = "0 0 12-18 * * *", zone = "Asia/Seoul")
    public void notifyTomorrowDeadlines() {
        LocalDate tomorrow = LocalDate.ofInstant(clock.instant(), SEOUL).plusDays(1);
        Instant from = tomorrow.atStartOfDay(SEOUL).toInstant();
        Instant until = tomorrow.plusDays(1).atStartOfDay(SEOUL).toInstant();
        for (Long teamId : teams.findUnconfirmedIdsByDeadlineBetween(
                Team.Status.ARCHIVED, Competition.PublicationStatus.PUBLISHED, from, until)) {
            try {
                transactions.executeWithoutResult(status -> notifyTeam(teamId, tomorrow));
            } catch (RuntimeException exception) {
                log.error("팀 마감 알림 생성 실패. teamId={}", teamId, exception);
            }
        }
    }

    private void notifyTeam(Long teamId, LocalDate deadlineDate) {
        // 대상을 조회한 뒤 팀이나 공모전이 바뀌었을 수 있다.
        teams.findByIdForUpdate(teamId)
                .filter(team -> team.getStatus() != Team.Status.ARCHIVED && team.getParticipationConfirmedAt() == null)
                .filter(team -> team.getCompetition().isPublishedAndDueOn(deadlineDate))
                .ifPresent(team -> teamNotifier.notifyDeadline(team, deadlineDate));
    }
}
