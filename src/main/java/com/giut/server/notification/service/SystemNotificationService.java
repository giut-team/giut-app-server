package com.giut.server.notification.service;

import com.giut.server.notification.entity.Notification;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.util.List;
import java.util.Map;

@Service
@RequiredArgsConstructor
public class SystemNotificationService {
    private final NotificationService notifications;
    private final Clock clock;

    @Transactional
    public int send(List<Long> userIds, String title, String body, String actionPath, String requestId) {
        List<NotificationCommand> commands = userIds.stream().distinct()
                .map(userId -> new NotificationCommand(userId, Notification.Type.SYSTEM, title, body,
                        actionPath, Map.of(), "system:" + requestId + ":" + userId))
                .toList();
        return notifications.createAll(commands, clock.instant());
    }
}
