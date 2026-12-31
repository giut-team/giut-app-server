package com.giut.server.notification.service;

import com.giut.server.notification.dto.NotificationResponse;

import java.util.List;
import java.util.Map;

/** 알림 목록을 조회할 때 payload에 더할 현재 값. 알림을 보낸 기능이 구현해, 알림 기능이 다른 기능을 직접 조회하지 않게 한다. */
public interface NotificationPayloadSource {

    /** 알림 번호마다 더할 값. 더할 것이 없는 알림은 넣지 않는다. */
    Map<Long, Map<String, Object>> currentValues(List<NotificationResponse> notifications);
}
