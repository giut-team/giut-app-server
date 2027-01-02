package com.giut.server.team.service;

import com.giut.server.global.exception.ServiceUnavailableException;
import com.giut.server.profile.dto.request.CreateProfileReportRequest;
import com.giut.server.profile.entity.ProfileReport;
import com.giut.server.profile.service.ProfileReportService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.CannotAcquireLockException;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class TeamJoinServiceTest {

    @Mock private ProfileReportService profileReportService;
    @InjectMocks private TeamJoinService teamJoinService;

    /** 앱은 409를 "이미 신고한 프로필"로 안내하므로, 접수하지 못한 신고는 409가 아니어야 한다. */
    @Test
    void reportThatKeepsFailingToLockIsUnavailableInsteadOfConflict() {
        CreateProfileReportRequest request = new CreateProfileReportRequest(ProfileReport.Reason.OTHER, null);
        when(profileReportService.reportPublicProfile(1L, 2L, request))
                .thenThrow(new CannotAcquireLockException("deadlock"));

        assertThatThrownBy(() -> teamJoinService.reportProfile(1L, 2L, request))
                .isInstanceOf(ServiceUnavailableException.class);
        verify(profileReportService, times(3)).reportPublicProfile(1L, 2L, request);
    }
}
