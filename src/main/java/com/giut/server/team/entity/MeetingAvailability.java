package com.giut.server.team.entity;

import com.giut.server.team.entity.TeamApplication.MeetingTimeSlot;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.time.DayOfWeek;
import java.util.List;

public record MeetingAvailability(
        @NotNull(message = "요일은 필수입니다.") DayOfWeek dayOfWeek,
        @NotEmpty(message = "요일마다 회의 가능 시간대를 하나 이상 선택해야 합니다.")
        @Size(max = 3, message = "회의 가능 시간대는 요일마다 최대 3개까지 선택할 수 있습니다.")
        List<@NotNull(message = "회의 가능 시간대에 빈 값을 포함할 수 없습니다.") MeetingTimeSlot> timeSlots
) {}
