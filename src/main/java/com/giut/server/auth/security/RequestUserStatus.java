package com.giut.server.auth.security;

import com.giut.server.user.entity.User;
import java.time.LocalDateTime;

/** Authentication snapshot shared only within a single HTTP request. */
public record RequestUserStatus(Long userId, User.Status status, long tokenVersion,
                                LocalDateTime universityVerifiedAt) {
    static final String ATTRIBUTE = RequestUserStatus.class.getName();
}
