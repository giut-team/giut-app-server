package com.giut.server.competition.dto.request;

import com.giut.server.competition.entity.Competition.ParticipationType;
import lombok.Getter;
import lombok.RequiredArgsConstructor;

import java.util.List;

/** 공개 목록에서 고르는 참가 형태. 개인과 팀이 모두 가능한 공모전(BOTH)은 어느 쪽을 골라도 나온다. */
@Getter
@RequiredArgsConstructor
public enum CompetitionParticipationFilter {
    TEAM(List.of(ParticipationType.TEAM, ParticipationType.BOTH)),
    INDIVIDUAL(List.of(ParticipationType.INDIVIDUAL, ParticipationType.BOTH));

    private final List<ParticipationType> participationTypes;
}
