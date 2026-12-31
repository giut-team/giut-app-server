package com.giut.server.team.service;

import com.giut.server.notification.entity.Notification;
import com.giut.server.notification.service.NotificationCommand;
import com.giut.server.notification.service.NotificationService;
import com.giut.server.team.entity.Team;
import com.giut.server.team.entity.TeamApplication;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.util.List;
import java.util.Map;

/** 팀에서 생긴 일을 관련된 회원에게 알린다. 팀 행을 잠근 트랜잭션 안에서 부르므로 같은 일을 두 번 알리지 않는다. */
@Service
@RequiredArgsConstructor
public class TeamNotifier {
    private final NotificationService notifications;
    private final Clock clock;

    public void notifyRequest(Long recipientId, Notification.Type type, Team team, TeamApplication application) {
        boolean invitation = application.getType() == TeamApplication.Type.INVITATION;
        String idKey = invitation ? "invitationId" : "applicationId";
        String title = switch (type) {
            case TEAM_INVITED -> "팀 합류 제안이 도착했어요";
            case TEAM_INVITATION_ACCEPTED -> "팀 합류 제안을 수락했어요";
            case TEAM_INVITATION_REJECTED -> "팀 합류 제안을 거절했어요";
            case TEAM_APPLICATION_RECEIVED -> "새로운 팀 지원이 도착했어요";
            case TEAM_APPLICATION_ACCEPTED -> "팀 지원이 승인됐어요";
            case TEAM_APPLICATION_REJECTED -> "팀 지원이 거절됐어요";
            default -> throw new IllegalArgumentException("지원하지 않는 팀 알림 유형입니다.");
        };
        String actionPath = "/teams/" + team.getId();
        notifications.createAll(List.of(new NotificationCommand(recipientId, type, title,
                team.getName(), actionPath, Map.of("teamId", team.getId(), idKey, application.getId()),
                "team:" + application.getId() + ":" + type.name())), clock.instant());
    }

    public void notifyMemberJoined(Team team) {
        sendToLeader(team, Notification.Type.TEAM_MEMBER_JOINED, "새 팀원이 합류했어요");
    }

    public void notifyFull(Team team) {
        sendToLeader(team, Notification.Type.TEAM_FULL, "팀원이 다 모였어요. 참가를 확정해 주세요");
    }

    private void sendToLeader(Team team, Notification.Type type, String title) {
        notifications.createAll(List.of(command(team.getLeader().getId(), team, type, title)), clock.instant());
    }

    private NotificationCommand command(Long recipientId, Team team, Notification.Type type, String title) {
        return new NotificationCommand(recipientId, type, title, team.getName(), "/teams/" + team.getId(),
                Map.of("teamId", team.getId()), null);
    }
}
