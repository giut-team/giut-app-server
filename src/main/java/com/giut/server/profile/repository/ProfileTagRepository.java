package com.giut.server.profile.repository;

import com.giut.server.competition.entity.Competition;
import com.giut.server.profile.entity.ProfileTag;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface ProfileTagRepository extends JpaRepository<ProfileTag, Long> {

    Optional<ProfileTag> findByTagTypeAndNormalizedName(ProfileTag.TagType tagType, String normalizedName);

    Optional<ProfileTag> findByCompetitionCategory(Competition.Category competitionCategory);

    java.util.List<ProfileTag> findAllByTagTypeOrderByIdAsc(ProfileTag.TagType tagType);
}
