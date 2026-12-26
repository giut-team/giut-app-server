package com.giut.server.profile.service;

import com.giut.server.profile.dto.request.CreateSkillTagRequest;
import com.giut.server.profile.dto.response.CreateSkillTagResponse;
import com.giut.server.profile.dto.response.ProfileRoleListResponse;
import com.giut.server.profile.dto.response.ProfileTagListResponse;
import com.giut.server.profile.dto.response.ProfileTagResponse;
import com.giut.server.profile.dto.common.ProfileCodeNameResponse;
import com.giut.server.profile.entity.ProfileRole;
import com.giut.server.profile.entity.ProfileRoleSkillTag;
import com.giut.server.profile.entity.ProfileTag;
import com.giut.server.global.exception.ResourceNotFoundException;
import com.giut.server.profile.repository.ProfileRoleRepository;
import com.giut.server.profile.repository.ProfileRoleSkillTagRepository;
import com.giut.server.profile.repository.ProfileTagRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Locale;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

@Service
@RequiredArgsConstructor
public class ProfileOptionService {

    private final ProfileRoleRepository profileRoleRepository;

    private final ProfileRoleSkillTagRepository profileRoleSkillTagRepository;

    private final ProfileTagRepository profileTagRepository;

    @Transactional(readOnly = true)
    public ProfileRoleListResponse getRoles(String primaryRoleCode) {
        ProfileRole.PrimaryRole primaryRole = findPrimaryRole(primaryRoleCode);

        List<ProfileCodeNameResponse> roles = profileRoleRepository
                .findAllByPrimaryRoleOrderByDisplayOrderAsc(primaryRole).stream()
                .map(ProfileCodeNameResponse::from)
                .toList();

        if (roles.isEmpty()) {
            throw new ResourceNotFoundException("등록된 세부 역할이 없습니다.");
        }

        return new ProfileRoleListResponse(
                primaryRole.name(),
                primaryRole.getDisplayName(),
                roles
        );
    }

    private ProfileRole.PrimaryRole findPrimaryRole(String primaryRoleCode) {
        try {
            return ProfileRole.PrimaryRole.fromCode(primaryRoleCode);
        } catch (IllegalArgumentException exception) {
            throw new ResourceNotFoundException("존재하지 않는 대표 역할입니다.");
        }
    }

    @Transactional(readOnly = true)
    public ProfileTagListResponse getTags(ProfileTag.TagType type, List<String> relatedRoleCodes) {
        List<ProfileTag> profileTags = profileTagRepository.findAllByTagTypeOrderByIdAsc(type);

        if (type == ProfileTag.TagType.SKILL && !relatedRoleCodes.isEmpty()) {
            Set<Long> selectedRoleIds = findRoles(relatedRoleCodes).stream()
                    .map(ProfileRole::getId)
                    .collect(java.util.stream.Collectors.toSet());
            Set<Long> recommendedTagIds = profileRoleSkillTagRepository
                    .findAllByTag_IdIn(profileTags.stream().map(ProfileTag::getId).toList()).stream()
                    .filter(link -> selectedRoleIds.contains(link.getRole().getId()))
                    .map(link -> link.getTag().getId())
                    .collect(java.util.stream.Collectors.toSet());
            profileTags = profileTags.stream()
                    .filter(tag -> recommendedTagIds.contains(tag.getId()))
                    .toList();
        }

        List<ProfileTagResponse> tags = toTagResponses(profileTags);

        if (tags.isEmpty()) {
            throw new ResourceNotFoundException("등록된 프로필 태그가 없습니다.");
        }

        return new ProfileTagListResponse(type, tags);
    }

    // 직접 추가 API(POST /api/profile/tags/skills)와 함께 막았다. (#164)
    // /** 일반 사용자 공개 API용. 이미 있는 태그는 다른 사용자가 등록했을 수 있어, 그 역할 연결을 임의로 바꾸지 않는다. */
    // @Transactional
    // public CreateSkillTagResponse createSkill(CreateSkillTagRequest request) {
    //     return createSkill(request, false);
    // }

    /** 관리자 기본 스킬 시드용. 이미 있는 태그라도 카탈로그에 정의된 역할 연결 중 빠진 것을 채워 넣는다. */
    @Transactional
    public CreateSkillTagResponse createSkillAllowingRoleUpdates(CreateSkillTagRequest request) {
        return createSkill(request, true);
    }

    private CreateSkillTagResponse createSkill(CreateSkillTagRequest request, boolean relinkExistingTag) {
        String name = request.name().trim();
        String normalizedName = name.toLowerCase(Locale.ROOT);
        List<ProfileRole> relatedRoles = findRoles(request.relatedRoleCodes());

        ProfileTag skill = profileTagRepository
                .findByTagTypeAndNormalizedName(ProfileTag.TagType.SKILL, normalizedName)
                .orElse(null);
        boolean created = skill == null;

        if (created) {
            skill = profileTagRepository.save(ProfileTag.create(ProfileTag.TagType.SKILL, name, normalizedName));
        }

        if (created || relinkExistingTag) {
            linkSkillToRoles(skill, relatedRoles);
        }

        ProfileTagResponse response = toTagResponses(List.of(skill)).getFirst();
        return new CreateSkillTagResponse(created, response);
    }

    private List<ProfileRole> findRoles(List<String> roleCodes) {
        Set<String> distinctCodes = new LinkedHashSet<>(roleCodes);
        if (distinctCodes.size() != roleCodes.size()) {
            throw new IllegalArgumentException("연결할 세부 역할은 중복해서 선택할 수 없습니다.");
        }

        List<ProfileRole> roles = profileRoleRepository.findAllByCodeIn(distinctCodes);
        if (roles.size() != distinctCodes.size()) {
            throw new IllegalArgumentException("지원하지 않는 세부 역할이 포함되어 있습니다.");
        }

        Map<String, ProfileRole> roleByCode = new HashMap<>();
        roles.forEach(role -> roleByCode.put(role.getCode(), role));
        return roleCodes.stream().map(roleByCode::get).toList();
    }

    private void linkSkillToRoles(ProfileTag skill, List<ProfileRole> roles) {
        // 이미 있는 태그를 다시 연결(relinkExistingTag)할 때 기존 연결까지 중복 insert하면 복합키 충돌이 나므로 걸러낸다.
        Set<Long> linkedRoleIds = profileRoleSkillTagRepository.findAllByTag_IdIn(List.of(skill.getId())).stream()
                .map(link -> link.getRole().getId())
                .collect(java.util.stream.Collectors.toSet());

        profileRoleSkillTagRepository.saveAll(roles.stream()
                .filter(role -> !linkedRoleIds.contains(role.getId()))
                .map(role -> ProfileRoleSkillTag.create(role, skill))
                .toList());
    }

    private List<ProfileTagResponse> toTagResponses(List<ProfileTag> tags) {
        if (tags.isEmpty()) {
            return List.of();
        }

        Map<Long, List<ProfileCodeNameResponse>> relatedRolesByTagId = new HashMap<>();
        profileRoleSkillTagRepository.findAllByTag_IdIn(tags.stream().map(ProfileTag::getId).toList())
                .forEach(link -> relatedRolesByTagId
                        .computeIfAbsent(link.getTag().getId(), ignored -> new ArrayList<>())
                        .add(ProfileCodeNameResponse.from(link.getRole())));

        return tags.stream()
                .map(tag -> ProfileTagResponse.from(
                        tag,
                        relatedRolesByTagId.getOrDefault(tag.getId(), List.of())
                ))
                .toList();
    }
}
