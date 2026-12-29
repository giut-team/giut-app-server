package com.giut.server.profile.service;

import com.giut.server.profile.dto.response.MyInterestsResponse;
import com.giut.server.profile.dto.response.MyProfileResponse;
import com.giut.server.profile.dto.response.MyProfileSummaryResponse;
import com.giut.server.profile.repository.ProfileRecommendationRepository;
import com.giut.server.profile.repository.ProfileCollaborationRepository;
import com.giut.server.profile.dto.response.PortfolioItemListResponse;
import com.giut.server.profile.dto.response.ProfileResponse;
import com.giut.server.profile.dto.response.ProfileTagResponse;
import com.giut.server.profile.dto.response.ProfileTagSummaryResponse;
import com.giut.server.profile.dto.response.PublicProfileDetailResponse;
import com.giut.server.profile.dto.response.PublicProfileListResponse;
import com.giut.server.profile.dto.response.PublicProfileResponse;
import com.giut.server.profile.dto.response.SharedProfileResponse;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.giut.server.profile.dto.request.PutMyProfileRequest;
import com.giut.server.profile.dto.request.UpdateMyProfileRequest;
import com.giut.server.profile.dto.request.PublicProfileSearchRequest;
import com.giut.server.profile.dto.common.ActivityHistoryDto;
import com.giut.server.profile.dto.common.PortfolioItemDto;
import com.giut.server.profile.dto.common.ProfileCodeNameResponse;
import com.giut.server.profile.entity.ProfileRole;
import com.giut.server.profile.entity.ProfileTag;
import com.giut.server.profile.entity.PortfolioItem;
import com.giut.server.profile.entity.PortfolioItemRole;
import com.giut.server.team.entity.TeamMember;
import com.giut.server.team.entity.Team;
import com.giut.server.team.entity.TeamApplication;
import com.giut.server.upload.service.ImageUrlValidator;
import com.giut.server.user.entity.User;
import com.giut.server.profile.entity.UserProfile;
import com.giut.server.profile.entity.UserProfileRole;
import com.giut.server.profile.entity.UserProfileTag;
import com.giut.server.global.exception.ConflictException;
import com.giut.server.global.exception.ForbiddenException;
import com.giut.server.global.exception.ResourceNotFoundException;
import com.giut.server.global.util.LikePattern;
import com.giut.server.profile.repository.ProfileRoleRepository;
import com.giut.server.profile.repository.ActivityHistoryRepository;
import com.giut.server.competition.repository.CompetitionScrapRepository;
import com.giut.server.competition.entity.Competition;
import com.giut.server.profile.repository.ProfileRoleSkillTagRepository;
import com.giut.server.profile.repository.ProfileTagRepository;
import com.giut.server.profile.repository.PortfolioCountProjection;
import com.giut.server.profile.repository.PortfolioItemRepository;
import com.giut.server.profile.repository.PortfolioItemRoleRepository;
import com.giut.server.profile.repository.PortfolioItemSkillTagRepository;
import com.giut.server.team.repository.TeamMemberRepository;
import com.giut.server.team.repository.TeamApplicationRepository;
import com.giut.server.team.repository.TeamScrapRepository;
import com.giut.server.profile.repository.UserProfileRoleRepository;
import com.giut.server.profile.repository.UserProfileRepository;
import com.giut.server.profile.repository.UserProfileTagRepository;
import com.giut.server.user.repository.UserRepository;
import com.giut.server.user.service.UserBlockService;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Service
@RequiredArgsConstructor
public class UserProfileService {

    private final UserProfileRepository userProfileRepository;

    private final UserRepository userRepository;
    private final UserBlockService userBlockService;

    private final UserProfileRoleRepository userProfileRoleRepository;

    private final UserProfileTagRepository userProfileTagRepository;

    private final ProfileTagRepository profileTagRepository;

    private final ProfileRoleRepository profileRoleRepository;

    private final ProfileRoleSkillTagRepository profileRoleSkillTagRepository;

    private final PortfolioItemRepository portfolioItemRepository;

    private final PortfolioItemSkillTagRepository portfolioItemSkillTagRepository;

    private final PortfolioItemRoleRepository portfolioItemRoleRepository;

    private final TeamMemberRepository teamMemberRepository;

    private final TeamApplicationRepository teamApplicationRepository;

    private final CompetitionScrapRepository competitionScrapRepository;

    private final TeamScrapRepository teamScrapRepository;

    private final ProfileRecommendationRepository profileRecommendationRepository;

    private final ProfileCollaborationRepository profileCollaborationRepository;

    private final ActivityHistoryRepository activityHistoryRepository;

    private final ImageUrlValidator imageUrlValidator;


    private final ObjectMapper objectMapper = new ObjectMapper();

    @Transactional(readOnly = true)
    public MyProfileResponse getMyProfile(Long userId) {
        return userProfileRepository.findById(userId)
                .map(this::toMyProfileResponse)
                .orElseGet(() -> MyProfileResponse.notCompleted(
                        isUniversityVerified(userId),
                        toMyProfileSummary(userId)
                ));
    }

    /**
     * 기웃허브 목록에 노출할 공개 프로필을 일괄 조회한다.
     * 프로필 수와 관계없이 프로필, 사용자, 역할, 사용자 태그, 태그를 각각 한 번씩 조회한다.
     */
    @Transactional(readOnly = true)
    public PublicProfileListResponse getPublicProfiles(Long currentUserId, PublicProfileSearchRequest request) {
        List<String> departmentTypes = request.departmentTypes().stream().map(Enum::name).toList();
        List<Short> grades = request.grades();
        String keyword = request.normalizedKeyword();
        List<String> keywordDepartmentTypes = keyword == null ? List.of()
                : UserProfile.DepartmentType.searchByName(keyword).stream().map(Enum::name).toList();
        Page<UserProfile> profilePage = userProfileRepository.findPublicProfiles(
                UserProfile.ActivityStatus.RESTING.name(),
                User.Status.ACTIVE.name(),
                currentUserId,
                request.primaryRole() == null ? null : request.primaryRole().name(),
                request.normalizedRole(),
                request.activityStatus() == null ? null : request.activityStatus().name(),
                !departmentTypes.isEmpty(),
                departmentTypes,
                !grades.isEmpty(),
                grades,
                request.skillTagId(),
                keyword == null ? null : LikePattern.contains(keyword),
                keywordDepartmentTypes,
                PageRequest.of(request.pageOrDefault(), request.sizeOrDefault())
        );
        List<UserProfile> profiles = profilePage.getContent();
        if (profiles.isEmpty()) {
            return toPublicProfileListResponse(profilePage, List.of());
        }

        // UserProfile 행은 탈퇴 후에도 보존 정책상 남아있을 수 있으므로, User가 ACTIVE인 것만 다시 걸러
        // 비활성·탈퇴 사용자의 프로필이 목록에 섞여 나오지 않게 한다.
        List<Long> profileUserIds = profiles.stream().map(UserProfile::getUserId).toList();
        Map<Long, User> userById = new HashMap<>();
        userRepository.findAllByIdInAndStatus(profileUserIds, User.Status.ACTIVE)
                .forEach(user -> userById.put(user.getId(), user));

        List<Long> publicUserIds = profiles.stream()
                .map(UserProfile::getUserId)
                .filter(userById::containsKey)
                .toList();
        if (publicUserIds.isEmpty()) {
            return toPublicProfileListResponse(profilePage, List.of());
        }

        Map<Long, List<ProfileTagSummaryResponse>> skillsByUserId = findSkillsByUserId(publicUserIds);

        List<PublicProfileResponse> publicProfiles = profiles.stream()
                .filter(profile -> userById.containsKey(profile.getUserId()))
                .map(profile -> toPublicProfileResponse(
                        profile,
                        userById.get(profile.getUserId()),
                        skillsByUserId.getOrDefault(profile.getUserId(), List.of())
                ))
                .toList();

        return toPublicProfileListResponse(profilePage, publicProfiles);
    }

    @Transactional(readOnly = true)
    public PublicProfileDetailResponse getPublicProfile(Long currentUserId, Long userId) {
        userBlockService.requireProfilesVisible(currentUserId, userId);
        UserProfile profile = findPublicProfile(userId);
        User user = findActiveUser(userId);

        return new PublicProfileDetailResponse(
                user.getNickname(),
                user.getUniversityVerifiedAt() != null,
                countReceivedPendingProposals(userId),
                profileRecommendationRepository.existsByRecommender_IdAndRecommendedUser_Id(currentUserId, userId),
                profileRecommendationRepository.countByRecommendedUser_Id(userId),
                profileCollaborationRepository.countParticipatedTeams(userId),
                toProfileResponse(profile, false)
        );
    }

    /** 회원용 공유 링크 연결에서 응답 조립 없이 동일한 공개·활성 정책을 확인한다. */
    @Transactional(readOnly = true)
    public void validatePublicProfile(Long currentUserId, Long userId) {
        userBlockService.requireProfilesVisible(currentUserId, userId);
        findPublicProfile(userId);
        findActiveUser(userId);
    }

    @Transactional(readOnly = true)
    public SharedProfileResponse getSharedProfile(Long currentUserId, Long userId) {
        userBlockService.requireProfilesVisible(currentUserId, userId);
        // 공유 토큰이 공개 프로필 정책(공개 설정·RESTING 제외)을 우회하지 않도록 getPublicProfile과 동일한 검증을 쓴다.
        UserProfile profile = findPublicProfile(userId);
        User user = findActiveUser(userId);

        List<ProfileTagSummaryResponse> skills = findSkillsByUserId(List.of(userId))
                .getOrDefault(userId, List.of());
        return SharedProfileResponse.from(toPublicProfileResponse(profile, user, skills));
    }

    @Transactional(readOnly = true)
    public PortfolioItemListResponse getPublicPortfolioItems(Long currentUserId, Long userId) {
        userBlockService.requireProfilesVisible(currentUserId, userId);
        findPublicProfile(userId);
        findActiveUser(userId);

        List<PortfolioItem> portfolioItems = portfolioItemRepository
                .findAllByUser_IdAndShowcaseOrderIsNotNullOrderByShowcaseOrderAsc(userId);
        return new PortfolioItemListResponse(toPortfolioItemDtos(portfolioItems));
    }

    @Transactional(readOnly = true)
    public PortfolioItemDto getPublicPortfolioItem(Long currentUserId, Long userId, Long portfolioItemId) {
        userBlockService.requireProfilesVisible(currentUserId, userId);
        findPublicProfile(userId);
        findActiveUser(userId);

        // 공개 목록과 같은 기준: 노출 순서가 지정된 항목만 보인다. 숨긴 항목과 없는 항목은 구분하지 않고 404로 응답한다.
        PortfolioItem portfolioItem = portfolioItemRepository.findByIdAndUser_Id(portfolioItemId, userId)
                .filter(item -> item.getShowcaseOrder() != null)
                .orElseThrow(() -> new ResourceNotFoundException("포트폴리오 항목을 찾을 수 없습니다."));
        return toPortfolioItemDtos(List.of(portfolioItem)).getFirst();
    }

    private List<PortfolioItemDto> toPortfolioItemDtos(List<PortfolioItem> portfolioItems) {
        Map<Long, List<ProfileTagSummaryResponse>> skillTagsByPortfolioItemId =
                findPortfolioSkillTagsByItemId(portfolioItems);
        Map<Long, List<ProfileCodeNameResponse>> rolesByPortfolioItemId =
                findPortfolioRolesByItemId(portfolioItems);
        return portfolioItems.stream()
                .map(portfolioItem -> PortfolioItemDto.from(
                        portfolioItem,
                        skillTagsByPortfolioItemId.getOrDefault(portfolioItem.getId(), List.of()),
                        rolesByPortfolioItemId.getOrDefault(portfolioItem.getId(), List.of())
                ))
                .toList();
    }

    @Transactional
    public MyProfileResponse createMyProfile(Long userId, PutMyProfileRequest request) {
        return saveMyProfile(userId, request);
    }

    @Transactional
    public MyProfileResponse updateMyProfile(Long userId, UpdateMyProfileRequest request) {
        // 아래 replaceRoles/replaceTags가 같은 프로필의 연결 테이블을 delete 후 재생성하므로, 동시에
        // 두 번 수정 요청이 들어오면 서로의 delete/insert가 꼬일 수 있어 프로필 행에 쓰기 락을 건다.
        UserProfile profile = userProfileRepository.findByIdForUpdate(userId)
                .orElseThrow(() -> new ResourceNotFoundException("수정할 프로필을 찾을 수 없습니다."));
        imageUrlValidator.validate(request.profileImageUrl(), profile.getProfileImageUrl());
        List<ProfileRole.PrimaryRole> primaryRoles = findPrimaryRoles(request.primaryRoles());
        List<ProfileRole> roles = findRoles(primaryRoles, request.roles());
        String primaryRolesJson = writeJson(primaryRoles.stream().map(Enum::name).toList());

        profile.update(
                request.activityStatus(),
                request.grade(),
                profile.getGender(),
                request.profileImageUrl(),
                request.bio(),
                request.searchable(),
                primaryRolesJson
        );
        replaceRoles(profile, roles);
        replaceTags(profile, request.skillTagIds(), request.interestTagIds());

        return toMyProfileResponse(profile);
    }

    /** 프로필이 없는 회원도 선택지를 볼 수 있게 고른 목록만 비워서 응답한다. */
    @Transactional(readOnly = true)
    public MyInterestsResponse getMyInterests(Long userId) {
        List<Long> selectedTagIds = userProfileTagRepository
                .findAllByProfile_UserIdAndTag_TagTypeOrderByTag_IdAsc(userId, ProfileTag.TagType.INTEREST).stream()
                .map(userProfileTag -> userProfileTag.getTag().getId())
                .toList();
        List<ProfileTagSummaryResponse> options = profileTagRepository
                .findAllByTagTypeOrderByIdAsc(ProfileTag.TagType.INTEREST).stream()
                .map(ProfileTagSummaryResponse::from)
                .toList();
        return new MyInterestsResponse(UserProfile.MAX_INTERESTS, selectedTagIds, options);
    }

    @Transactional
    public MyInterestsResponse updateMyInterests(Long userId, List<Long> interestTagIds) {
        // 탈퇴하면서 지운 관심 분야가 다시 저장되지 않게, 탈퇴와 같은 회원 행을 먼저 잠그고 상태를 확인한다.
        userRepository.findByIdForUpdate(userId)
                .filter(user -> user.getStatus() == User.Status.ACTIVE)
                .orElseThrow(() -> new ForbiddenException("활성 상태의 사용자만 관심 분야를 저장할 수 있습니다."));
        // 프로필 수정과 동시에 실행돼도 태그가 섞이지 않게 updateMyProfile과 같은 행을 잠근다.
        UserProfile profile = userProfileRepository.findByIdForUpdate(userId)
                .orElseThrow(() -> new ResourceNotFoundException("관심 분야를 저장하려면 프로필을 먼저 등록해 주세요."));
        List<ProfileTag> interests = findTags(interestTagIds, ProfileTag.TagType.INTEREST);

        // replaceRoles와 같은 이유로 delete 직후 flush한다.
        userProfileTagRepository.deleteByProfile_UserIdAndTag_TagType(userId, ProfileTag.TagType.INTEREST);
        userProfileTagRepository.flush();
        userProfileTagRepository.saveAll(interests.stream()
                .map(tag -> UserProfileTag.create(profile, tag))
                .toList());

        return getMyInterests(userId);
    }

    private MyProfileResponse saveMyProfile(Long userId, PutMyProfileRequest request) {
        User user = userRepository.findByIdForUpdate(userId)
                .orElseThrow(() -> new ResourceNotFoundException("사용자를 찾을 수 없습니다."));
        if (user.getStatus() != User.Status.ACTIVE) {
            throw new ForbiddenException("활성 상태의 사용자만 프로필을 등록할 수 있습니다.");
        }
        List<ProfileRole.PrimaryRole> primaryRoles = findPrimaryRoles(request.primaryRoles());
        List<ProfileRole> roles = findRoles(primaryRoles, request.roles());
        String primaryRolesJson = writeJson(primaryRoles.stream().map(Enum::name).toList());

        if (userProfileRepository.findById(userId).isPresent()) {
            throw new ConflictException("이미 프로필이 등록되어 있습니다.");
        }
        imageUrlValidator.validate(request.profileImageUrl(), null);
        if (request.nickname() != null) {
            user.updateNickname(request.nickname());
        }

        UserProfile profile = userProfileRepository.save(UserProfile.create(
                user,
                request.department(),
                request.activityStatus(),
                request.grade(),
                null,
                request.profileImageUrl(),
                request.bio(),
                request.searchable(),
                primaryRolesJson
        ));

        replaceRoles(profile, roles);
        replaceTags(profile, request.skillTagIds(), request.interestTagIds());

        return toMyProfileResponse(profile);
    }

    private List<ProfileRole.PrimaryRole> findPrimaryRoles(List<String> primaryRoleCodes) {
        Set<String> distinctCodes = new LinkedHashSet<>(primaryRoleCodes);
        if (distinctCodes.size() != primaryRoleCodes.size()) {
            throw new IllegalArgumentException("대표 역할은 중복해서 선택할 수 없습니다.");
        }

        return primaryRoleCodes.stream().map(ProfileRole.PrimaryRole::fromCode).toList();
    }

    private List<ProfileRole> findRoles(List<ProfileRole.PrimaryRole> primaryRoles, List<String> roleCodes) {
        if (new HashSet<>(roleCodes).size() != roleCodes.size()) {
            throw new IllegalArgumentException("세부 역할은 중복해서 선택할 수 없습니다.");
        }

        List<ProfileRole> roles = profileRoleRepository.findAllByCodeIn(roleCodes);
        if (roles.size() != roleCodes.size()) {
            throw new IllegalArgumentException("지원하지 않는 세부 역할이 포함되어 있습니다.");
        }

        boolean hasUnselectedPrimaryRole = roles.stream()
                .anyMatch(role -> !primaryRoles.contains(role.getPrimaryRole()));

        if (hasUnselectedPrimaryRole) {
            throw new IllegalArgumentException("세부 역할은 선택한 대표 역할 분야에서만 선택할 수 있습니다.");
        }

        Map<String, ProfileRole> roleByCode = new HashMap<>();
        roles.forEach(role -> roleByCode.put(role.getCode(), role));
        return roleCodes.stream().map(roleByCode::get).toList();
    }

    private void replaceRoles(UserProfile profile, List<ProfileRole> roles) {
        // derived delete가 다음 flush까지 지연 실행되므로, 뒤이은 insert보다 먼저 반영되도록 명시적으로 flush한다.
        userProfileRoleRepository.deleteByProfile_UserId(profile.getUserId());
        userProfileRoleRepository.flush();

        userProfileRoleRepository.saveAll(roles.stream()
                .map(role -> UserProfileRole.create(profile, role))
                .toList());
    }

    private void replaceTags(
            UserProfile profile,
            List<Long> skillTagIds,
            List<Long> interestTagIds
    ) {
        List<ProfileTag> allTags = new ArrayList<>(findTags(skillTagIds, ProfileTag.TagType.SKILL));
        allTags.addAll(findTags(interestTagIds, ProfileTag.TagType.INTEREST));

        // replaceRoles와 같은 이유로 delete 직후 flush한다.
        userProfileTagRepository.deleteByProfile_UserId(profile.getUserId());
        userProfileTagRepository.flush();

        userProfileTagRepository.saveAll(allTags.stream()
                .map(tag -> UserProfileTag.create(profile, tag))
                .toList());
    }

    private List<ProfileTag> findTags(List<Long> tagIds, ProfileTag.TagType tagType) {
        if (tagIds.stream().anyMatch(java.util.Objects::isNull)) {
            throw new IllegalArgumentException("프로필 태그 ID에는 null을 넣을 수 없습니다.");
        }

        Set<Long> distinctIds = new LinkedHashSet<>(tagIds);
        if (distinctIds.size() != tagIds.size()) {
            throw new IllegalArgumentException("프로필 태그는 중복해서 선택할 수 없습니다.");
        }

        List<ProfileTag> tags = profileTagRepository.findAllById(distinctIds);
        if (tags.size() != distinctIds.size()) {
            throw new IllegalArgumentException("존재하지 않는 프로필 태그가 포함되어 있습니다.");
        }

        if (tags.stream().anyMatch(tag -> tag.getTagType() != tagType)) {
            throw new IllegalArgumentException("태그 종류가 올바르지 않습니다.");
        }

        // findAllById는 요청 순서를 보장하지 않으므로, 맵으로 바꿔 tagIds 순서대로 다시 매핑한다.
        Map<Long, ProfileTag> tagById = new HashMap<>();
        tags.forEach(tag -> tagById.put(tag.getId(), tag));
        return tagIds.stream().map(tagById::get).toList();
    }

    private MyProfileResponse toMyProfileResponse(UserProfile profile) {
        return MyProfileResponse.completed(
                profile.getUser().getUniversityVerifiedAt() != null,
                toProfileResponse(profile, true),
                toMyProfileSummary(profile.getUserId())
        );
    }

    private boolean isUniversityVerified(Long userId) {
        return userRepository.findById(userId)
                .map(user -> user.getUniversityVerifiedAt() != null)
                .orElse(false);
    }

    private MyProfileSummaryResponse toMyProfileSummary(Long userId) {
        long competitionScrapCount = competitionScrapRepository.countByUser_IdAndCompetition_PublicationStatus(
                userId, Competition.PublicationStatus.PUBLISHED);
        long teamScrapCount = teamScrapRepository.countByUser_IdAndTeam_StatusNotAndTeam_Competition_PublicationStatusNot(
                userId, Team.Status.ARCHIVED, Competition.PublicationStatus.ARCHIVED);
        // total·showcased 개수를 따로 두 번 세지 않고 집계 쿼리 하나로 합쳐 쿼리 수를 줄인다.
        PortfolioCountProjection portfolioCounts = portfolioItemRepository.countSummaryByUserId(userId);
        return new MyProfileSummaryResponse(
                portfolioCounts.getTotal(),
                portfolioCounts.getShowcased(),
                teamMemberRepository.countByUserIdAndStatus(userId, TeamMember.Status.ACTIVE),
                competitionScrapCount + teamScrapCount,
                competitionScrapCount,
                teamScrapCount,
                countReceivedPendingProposals(userId),
                profileRecommendationRepository.countByRecommendedUser_Id(userId),
                profileCollaborationRepository.countParticipatedTeams(userId)
        );
    }

    private long countReceivedPendingProposals(Long userId) {
        return teamApplicationRepository.countByUserIdAndTypeAndStatus(
                userId,
                TeamApplication.Type.INVITATION,
                TeamApplication.Status.PENDING
        );
    }

    private UserProfile findPublicProfile(Long userId) {
        return userProfileRepository.findById(userId)
                .filter(UserProfile::isSearchable)
                .filter(profile -> profile.getActivityStatus() != UserProfile.ActivityStatus.RESTING)
                .orElseThrow(() -> new ResourceNotFoundException("공개 프로필을 찾을 수 없습니다."));
    }

    private User findActiveUser(Long userId) {
        return userRepository.findById(userId)
                .filter(user -> user.getStatus() == User.Status.ACTIVE)
                .orElseThrow(() -> new ResourceNotFoundException("공개 프로필을 찾을 수 없습니다."));
    }

    private ProfileResponse toProfileResponse(UserProfile profile, boolean includeHiddenPortfolioItems) {
        List<ProfileCodeNameResponse> primaryRoles = findPrimaryRoles(readPrimaryRoleCodes(profile))
                .stream()
                .sorted(java.util.Comparator.comparingInt(ProfileRole.PrimaryRole::getDisplayOrder))
                .map(ProfileCodeNameResponse::from)
                .toList();

        List<ProfileCodeNameResponse> roles = userProfileRoleRepository.findAllByProfile_UserId(profile.getUserId()).stream()
                .map(UserProfileRole::getRole)
                .map(ProfileCodeNameResponse::from)
                .toList();

        List<Long> tagIds = userProfileTagRepository.findAllByProfile_UserId(profile.getUserId()).stream()
                .map(userProfileTag -> userProfileTag.getTag().getId())
                .toList();
        Map<Long, ProfileTag> tagById = new HashMap<>();
        profileTagRepository.findAllById(tagIds).forEach(tag -> tagById.put(tag.getId(), tag));
        Map<Long, List<ProfileCodeNameResponse>> relatedRolesByTagId = new HashMap<>();
        profileRoleSkillTagRepository.findAllByTag_IdIn(tagIds).forEach(link -> relatedRolesByTagId
                .computeIfAbsent(link.getTag().getId(), ignored -> new ArrayList<>())
                .add(ProfileCodeNameResponse.from(link.getRole())));
        List<ProfileTagResponse> tags = tagIds.stream()
                .map(tagById::get)
                .filter(java.util.Objects::nonNull)
                .map(tag -> ProfileTagResponse.from(
                        tag,
                        relatedRolesByTagId.getOrDefault(tag.getId(), List.of())
                ))
                .toList();

        List<PortfolioItem> portfolioItemEntities = includeHiddenPortfolioItems
                ? portfolioItemRepository.findAllByUser_IdOrderByCreatedAtDescIdDesc(profile.getUserId())
                : portfolioItemRepository.findAllByUser_IdAndShowcaseOrderIsNotNullOrderByShowcaseOrderAsc(profile.getUserId());
        Map<Long, List<ProfileTagSummaryResponse>> portfolioSkillTagsByItemId = findPortfolioSkillTagsByItemId(portfolioItemEntities);
        Map<Long, List<ProfileCodeNameResponse>> portfolioRolesByItemId = findPortfolioRolesByItemId(portfolioItemEntities);
        List<PortfolioItemDto> portfolioItems = portfolioItemEntities
                .stream()
                .map(portfolioItem -> PortfolioItemDto.from(
                        portfolioItem,
                        portfolioSkillTagsByItemId.getOrDefault(portfolioItem.getId(), List.of()),
                        portfolioRolesByItemId.getOrDefault(portfolioItem.getId(), List.of())
                ))
                .toList();

        List<ActivityHistoryDto> activityHistories = activityHistoryRepository
                .findAllByUser_IdOrderByStartMonthDescEndMonthDescIdDesc(profile.getUserId())
                .stream()
                .map(ActivityHistoryDto::from)
                .toList();

        return ProfileResponse.from(profile, primaryRoles, roles, tags, portfolioItems, activityHistories);
    }

    private Map<Long, List<ProfileTagSummaryResponse>> findSkillsByUserId(List<Long> userIds) {
        List<UserProfileTag> userProfileTags = userProfileTagRepository.findAllByProfile_UserIdIn(userIds);
        Map<Long, ProfileTag> tagById = new HashMap<>();
        profileTagRepository.findAllById(userProfileTags.stream().map(userProfileTag -> userProfileTag.getTag().getId()).toList())
                .forEach(tag -> tagById.put(tag.getId(), tag));

        Map<Long, List<ProfileTagSummaryResponse>> tagsByUserId = new HashMap<>();
        userProfileTags.forEach(userProfileTag -> {
            ProfileTag tag = tagById.get(userProfileTag.getTag().getId());
            if (tag != null && tag.getTagType() == ProfileTag.TagType.SKILL) {
                tagsByUserId
                        .computeIfAbsent(userProfileTag.getProfile().getUserId(), ignored -> new ArrayList<>())
                        .add(ProfileTagSummaryResponse.from(tag));
            }
        });
        return tagsByUserId;
    }

    private Map<Long, List<ProfileTagSummaryResponse>> findPortfolioSkillTagsByItemId(
            List<PortfolioItem> portfolioItems
    ) {
        if (portfolioItems.isEmpty()) {
            return Map.of();
        }

        Map<Long, List<ProfileTagSummaryResponse>> tagsByPortfolioItemId = new HashMap<>();
        portfolioItemSkillTagRepository.findAllByPortfolioItem_IdIn(
                        portfolioItems.stream().map(PortfolioItem::getId).toList()
                )
                .forEach(link -> tagsByPortfolioItemId
                        .computeIfAbsent(link.getPortfolioItem().getId(), ignored -> new ArrayList<>())
                        .add(ProfileTagSummaryResponse.from(link.getTag())));
        return tagsByPortfolioItemId;
    }

    private Map<Long, List<ProfileCodeNameResponse>> findPortfolioRolesByItemId(List<PortfolioItem> portfolioItems) {
        if (portfolioItems.isEmpty()) {
            return Map.of();
        }

        Map<Long, List<ProfileCodeNameResponse>> rolesByPortfolioItemId = new HashMap<>();
        portfolioItemRoleRepository.findAllByPortfolioItem_IdIn(
                        portfolioItems.stream().map(PortfolioItem::getId).toList()
                ).stream()
                .sorted(java.util.Comparator.comparingInt(PortfolioItemRole::getSelectionOrder))
                .forEach(link -> rolesByPortfolioItemId
                        .computeIfAbsent(link.getPortfolioItem().getId(), ignored -> new ArrayList<>())
                        .add(ProfileCodeNameResponse.from(link.getRole())));
        return rolesByPortfolioItemId;
    }

    private PublicProfileResponse toPublicProfileResponse(
            UserProfile profile,
            User user,
            List<ProfileTagSummaryResponse> skills
    ) {
        List<ProfileCodeNameResponse> primaryRoles = findPrimaryRoles(readPrimaryRoleCodes(profile)).stream()
                .sorted(java.util.Comparator.comparingInt(ProfileRole.PrimaryRole::getDisplayOrder))
                .map(ProfileCodeNameResponse::from)
                .toList();

        return new PublicProfileResponse(
                profile.getUserId(),
                user.getNickname(),
                user.getUniversityVerifiedAt() != null,
                profile.getProfileImageUrl(),
                profile.getActivityStatus(),
                profile.getActivityStatus().getDisplayName(),
                primaryRoles,
                profile.getDepartment().getDisplayName(),
                profile.getGrade(),
                profile.getBio(),
                skills
        );
    }

    private PublicProfileListResponse toPublicProfileListResponse(
            Page<UserProfile> profilePage,
            List<PublicProfileResponse> profiles
    ) {
        return new PublicProfileListResponse(
                profiles,
                profilePage.getNumber(),
                profilePage.getSize(),
                profilePage.getTotalElements(),
                profilePage.getTotalPages(),
                profilePage.hasNext()
        );
    }

    private String writeJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("프로필 JSON 데이터를 저장할 수 없습니다.", exception);
        }
    }

    private List<String> readPrimaryRoleCodes(UserProfile profile) {
        return readJson(profile.getPrimaryRolesJson(), new TypeReference<>() {});
    }

    private <T> T readJson(String json, TypeReference<T> typeReference) {
        try {
            return objectMapper.readValue(json, typeReference);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("저장된 프로필 JSON 데이터를 읽을 수 없습니다.", exception);
        }
    }
}
