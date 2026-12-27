package com.giut.server.team.entity;

import com.giut.server.team.entity.TeamApplication.MeetingTimeSlot;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.time.DayOfWeek;
import java.util.List;

public record MeetingAvailability(
        @NotNull DayOfWeek dayOfWeek,
        @NotEmpty @Size(max = 3) List<@NotNull MeetingTimeSlot> timeSlots
) {}
