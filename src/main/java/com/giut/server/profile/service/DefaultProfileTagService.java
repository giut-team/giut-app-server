package com.giut.server.profile.service;

import com.giut.server.competition.entity.Competition;
import com.giut.server.profile.dto.response.SeedDefaultProfileTagsResponse;
import com.giut.server.profile.dto.response.SeedDefaultProfileTagsResponse.TagTypeResult;
import com.giut.server.profile.entity.ProfileTag;
import com.giut.server.profile.repository.ProfileTagRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;

@Service
@RequiredArgsConstructor
public class DefaultProfileTagService {

    private final DefaultSkillTagService defaultSkillTagService;
    private final ProfileTagRepository profileTagRepository;

    @Transactional
    public SeedDefaultProfileTagsResponse seedDefaults(Long adminUserId) {
        // The existing skill service checks active ADMIN permission and required roles before writes.
        var skills = defaultSkillTagService.seedDefaults(adminUserId);
        var interests = seedInterests();
        return new SeedDefaultProfileTagsResponse(skills.createdCount(), skills.existingCount(),
                skills.skillTagIds(), interests);
    }

    /** 공모전 카테고리마다 관심 분야를 하나씩 둔다. 이름이 바뀌어도 중복으로 만들지 않게 카테고리로 찾는다. */
    private TagTypeResult seedInterests() {
        int createdCount = 0;
        List<Long> tagIds = new ArrayList<>();
        for (Competition.Category category : Competition.Category.values()) {
            ProfileTag tag = profileTagRepository.findByCompetitionCategory(category).orElse(null);
            if (tag == null) {
                tag = profileTagRepository.save(ProfileTag.createInterest(category));
                createdCount++;
            }
            tagIds.add(tag.getId());
        }
        return new TagTypeResult(createdCount, tagIds.size() - createdCount, List.copyOf(tagIds));
    }
}
