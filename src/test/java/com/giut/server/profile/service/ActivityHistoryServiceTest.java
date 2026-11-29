package com.giut.server.profile.service;

import com.giut.server.profile.dto.common.ActivityHistoryDto;
import com.giut.server.profile.entity.ActivityHistory;
import com.giut.server.profile.repository.ActivityHistoryRepository;
import com.giut.server.user.entity.User;
import com.giut.server.user.repository.UserRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.YearMonth;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ActivityHistoryServiceTest {

    @Mock private ActivityHistoryRepository activityHistoryRepository;
    @Mock private UserRepository userRepository;
    @InjectMocks private ActivityHistoryService activityHistoryService;

    @Test
    void rejectsEndMonthBeforeStartMonthWithoutSaving() {
        when(userRepository.findById(12L)).thenReturn(Optional.of(mock(User.class)));
        ActivityHistoryDto invalid = new ActivityHistoryDto(
                null, ActivityHistory.Category.AWARD, null, "수상", "서울특별시",
                YearMonth.of(2025, 6), YearMonth.of(2025, 3)
        );

        assertThatThrownBy(() -> activityHistoryService.createActivityHistory(12L, invalid))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("종료월");
        verify(activityHistoryRepository, never()).saveAll(anyList());
    }
}
