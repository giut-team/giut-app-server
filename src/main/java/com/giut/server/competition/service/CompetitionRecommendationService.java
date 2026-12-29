package com.giut.server.competition.service;

import com.giut.server.competition.dto.request.RecommendedCompetitionRequest;
import com.giut.server.competition.dto.response.PublicCompetitionListResponse;
import com.giut.server.competition.entity.Competition;
import com.giut.server.profile.entity.ProfileTag;
import com.giut.server.profile.repository.UserProfileTagRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class CompetitionRecommendationService {

    private final UserProfileTagRepository userProfileTagRepository;
    private final CompetitionService competitionService;

    /** 고른 관심 분야가 없거나 프로필이 없으면 전체 공모전에서 추천한다. */
    public PublicCompetitionListResponse getRecommendedCompetitions(Long userId, RecommendedCompetitionRequest request) {
        Set<Competition.Category> categories = userProfileTagRepository
                .findAllByProfile_UserIdAndTag_TagTypeOrderByTag_IdAsc(userId, ProfileTag.TagType.INTEREST).stream()
                .map(userProfileTag -> userProfileTag.getTag().getCompetitionCategory())
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
        return competitionService.getMostViewedCompetitions(
                userId, categories, request.pageOrDefault(), request.sizeOrDefault());
    }
}
