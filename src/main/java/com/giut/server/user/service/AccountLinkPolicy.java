package com.giut.server.user.service;

import com.giut.server.user.entity.User;
import com.giut.server.user.repository.UserRecordRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** 새로 로그인한 계정을 같은 학교 이메일로 인증한 기존 계정에 연결할 수 있는지 정한다. */
@Component
@RequiredArgsConstructor
public class AccountLinkPolicy {

    private final UserRecordRepository userRecordRepository;

    /** 연결하면 새 계정은 삭제되므로, 학교 인증을 하지 않았고 남긴 기록도 없는 계정만 허용한다. */
    public boolean canLink(User newAccount, User existing) {
        return isActiveStudent(newAccount)
                && isActiveStudent(existing)
                && newAccount.getUniversityVerifiedAt() == null
                && existing.canTakeSocialIdsOf(newAccount)
                && !userRecordRepository.existsByUserId(newAccount.getId());
    }

    private boolean isActiveStudent(User user) {
        return user.getStatus() == User.Status.ACTIVE && user.getRole() == User.Role.STUDENT;
    }
}
