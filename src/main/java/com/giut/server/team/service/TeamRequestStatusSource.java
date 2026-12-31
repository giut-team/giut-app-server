package com.giut.server.team.service;

import com.giut.server.notification.dto.NotificationResponse;
import com.giut.server.notification.entity.Notification;
import com.giut.server.notification.service.NotificationPayloadSource;
import com.giut.server.team.entity.TeamApplication;
import com.giut.server.team.repository.TeamApplicationRepository;
import com.giut.server.team.repository.TeamApplicationRepository.TeamApplicationStatus;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/** 수락·거절 버튼이 있는 팀 알림에 그 제안이나 지원의 현재 상태를 {@code status}로 더한다. */
@Component
@RequiredArgsConstructor
public class TeamRequestStatusSource implements NotificationPayloadSource {

    private static final Map<Notification.Type, String> ID_KEYS = Map.of(
            Notification.Type.TEAM_INVITED, "invitationId",
            Notification.Type.TEAM_APPLICATION_RECEIVED, "applicationId");

    private final TeamApplicationRepository applications;

    @Override
    public Map<Long, Map<String, Object>> currentValues(List<NotificationResponse> notifications) {
        Map<Long, Long> requestIds = new HashMap<>();
        for (NotificationResponse notification : notifications) {
            String idKey = ID_KEYS.get(notification.type());
            if (idKey != null && notification.payload().get(idKey) instanceof Number requestId) {
                requestIds.put(notification.id(), requestId.longValue());
            }
        }
        if (requestIds.isEmpty()) {
            return Map.of();
        }
        Map<Long, TeamApplication.Status> statuses = applications.findStatusesByIdIn(requestIds.values()).stream()
                .collect(Collectors.toMap(TeamApplicationStatus::getId, TeamApplicationStatus::getStatus));
        Map<Long, Map<String, Object>> values = new HashMap<>();
        requestIds.forEach((notificationId, requestId) -> {
            if (statuses.containsKey(requestId)) {
                values.put(notificationId, Map.of("status", statuses.get(requestId)));
            }
        });
        return values;
    }
}
