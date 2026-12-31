package com.giut.server.bugreport.event;

import java.time.Instant;

/** 접수 알림에 쓰는 값만 담는다. 사용자가 쓴 내용과 회원 정보는 넣지 않는다. */
public record BugReportCreatedEvent(Long reportId, Instant createdAt) {
}
