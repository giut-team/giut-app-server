package com.giut.server.team.service;

import com.giut.server.notification.entity.Notification;
import com.giut.server.notification.service.NotificationCommand;
import com.giut.server.notification.service.NotificationService;
import com.giut.server.team.entity.Team;
import com.giut.server.team.entity.TeamApplication;
import com.giut.server.team.entity.TeamMember;
import com.giut.server.user.service.UserBlockService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/** 팀에서 생긴 일을 관련된 회원에게 알린다. 팀 행을 잠근 트랜잭션 안에서 부르므로 같은 일을 두 번 알리지 않는다. */
@Service
@RequiredArgsConstructor
public class TeamNotifier {
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");

    private final NotificationService notifications;
    private final UserBlockService userBlockService;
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
        Map<String, Object> payload = Map.of("teamId", team.getId(), idKey, application.getId());
        String dedupKey = switch (type) {
            case TEAM_APPLICATION_RECEIVED, TEAM_INVITED -> dailyKey(recipientId, type, team, application);
            default -> "team:" + application.getId() + ":" + type.name();
        };
        // 같은 날 다시 보낸 지원·제안은 또 알리지 않고, 이미 보낸 알림이 새 요청을 가리키게 한다.
        if (notifications.replacePayload(dedupKey, payload)) {
            return;
        }
        notifications.createAll(List.of(new NotificationCommand(recipientId, type, title,
                team.getName(), "/teams/" + team.getId(), payload, dedupKey)), clock.instant());
    }

    /** 지원과 취소를 반복해 푸시를 계속 보내지 못하게, 같은 팀과 같은 사람 사이에서는 한국 시간으로 하루에 한 번만 알린다. */
    private String dailyKey(Long recipientId, Notification.Type type, Team team, TeamApplication application) {
        return "team:" + team.getId() + ":" + type.name() + ":" + application.getUserId() + ":" + recipientId
                + ":" + LocalDate.ofInstant(clock.instant(), SEOUL);
    }

    public void notifyMemberJoined(Team team) {
        sendToLeader(team, Notification.Type.TEAM_MEMBER_JOINED, "새 팀원이 합류했어요");
    }

    public void notifyFull(Team team) {
        sendToLeader(team, Notification.Type.TEAM_FULL, "팀원이 다 모였어요. 참가를 확정해 주세요");
    }

    public void notifyNewLeader(Team team) {
        sendToLeader(team, Notification.Type.TEAM_LEADER_TRANSFERRED, "팀장이 됐어요");
    }

    /** 마감일마다 한 번만 알린다. */
    public void notifyDeadline(Team team, LocalDate deadlineDate) {
        Long leaderId = team.getLeader().getId();
        String title = "%d월 %d일에 접수가 마감돼요. 참가를 확정해 주세요"
                .formatted(deadlineDate.getMonthValue(), deadlineDate.getDayOfMonth());
        notifications.createAll(List.of(command(leaderId, team, Notification.Type.TEAM_DEADLINE_SOON, title,
                "team-deadline:" + team.getId() + ":" + deadlineDate + ":" + leaderId)), clock.instant());
    }

    /** 대기 중인 요청을 취소하기 전에 부른다. 이유는 {@link #sendRecruitmentEnded}에 있다. */
    public void notifyConfirmed(Team team, List<TeamMember> members, List<TeamApplication> pending) {
        sendRecruitmentEnded(team, members, pending,
                Notification.Type.TEAM_PARTICIPATION_CONFIRMED, "참가가 확정됐어요. 이제 팀을 나갈 수 없어요");
    }

    /** 대기 중인 요청을 취소하기 전에 부른다. 이유는 {@link #sendRecruitmentEnded}에 있다. */
    public void notifyDeleted(Team team, List<TeamMember> members, List<TeamApplication> pending) {
        sendRecruitmentEnded(team, members, pending, Notification.Type.TEAM_DELETED, "팀이 삭제됐어요");
    }

    /**
     * 팀원에게는 주어진 알림을, 대기 중인 요청이 취소될 회원에게는 모집이 끝났다고 알린다.
     * 알림을 저장하면 받는 회원 행이 잠긴다. 차단은 회원을 번호 순서로 잠근 뒤 지원을 잠그므로, 여기서도 번호 순서로 저장하고
     * 지원은 그다음에 취소해야 교착이 나지 않는다.
     */
    private void sendRecruitmentEnded(Team team, List<TeamMember> members, List<TeamApplication> pending,
                                      Notification.Type memberType, String memberTitle) {
        Set<Long> memberIds = members.stream().map(TeamMember::getUserId).collect(Collectors.toSet());
        // 링크로 먼저 합류한 팀원과 팀장과 차단한 사이인 회원에게도 대기 중인 요청이 남아 있을 수 있다.
        Set<Long> requesterIds = pending.stream().map(TeamApplication::getUserId)
                .filter(userId -> !memberIds.contains(userId)).collect(Collectors.toSet());
        requesterIds.removeAll(userBlockService.findBlockedAmong(team.getLeader().getId(), requesterIds));
        notifications.createAll(Stream.concat(
                memberIds.stream().map(userId -> command(userId, team, memberType, memberTitle)),
                requesterIds.stream().map(userId -> command(
                        userId, team, Notification.Type.TEAM_RECRUITMENT_ENDED, "모집이 끝났어요"))
        ).sorted(Comparator.comparing(NotificationCommand::userId)).toList(), clock.instant());
    }

    private void sendToLeader(Team team, Notification.Type type, String title) {
        notifications.createAll(List.of(command(team.getLeader().getId(), team, type, title)), clock.instant());
    }

    private NotificationCommand command(Long recipientId, Team team, Notification.Type type, String title) {
        return command(recipientId, team, type, title, null);
    }

    private NotificationCommand command(Long recipientId, Team team, Notification.Type type, String title,
                                        String dedupKey) {
        // 삭제된 팀은 화면을 열 수 없다.
        String actionPath = team.getStatus() == Team.Status.ARCHIVED ? null : "/teams/" + team.getId();
        return new NotificationCommand(recipientId, type, title, team.getName(), actionPath,
                Map.of("teamId", team.getId()), dedupKey);
    }
}
