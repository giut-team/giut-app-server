package com.giut.server.profile.service;

import com.giut.server.competition.repository.CompetitionScrapRepository;
import com.giut.server.global.exception.ConflictException;
import com.giut.server.global.exception.ForbiddenException;
import com.giut.server.profile.dto.request.PutMyProfileRequest;
import com.giut.server.profile.entity.ProfileRole;
import com.giut.server.profile.entity.UserProfile;
import com.giut.server.profile.repository.ActivityHistoryRepository;
import com.giut.server.profile.repository.PortfolioCountProjection;
import com.giut.server.profile.repository.PortfolioItemRepository;
import com.giut.server.profile.repository.PortfolioItemRoleRepository;
import com.giut.server.profile.repository.ProfileCollaborationRepository;
import com.giut.server.profile.repository.ProfileRecommendationRepository;
import com.giut.server.profile.repository.ProfileRoleRepository;
import com.giut.server.profile.repository.ProfileRoleSkillTagRepository;
import com.giut.server.profile.repository.ProfileTagRepository;
import com.giut.server.profile.repository.UserProfileRepository;
import com.giut.server.profile.repository.UserProfileRoleRepository;
import com.giut.server.profile.repository.UserProfileTagRepository;
import com.giut.server.team.repository.TeamApplicationRepository;
import com.giut.server.team.repository.TeamMemberRepository;
import com.giut.server.team.repository.TeamScrapRepository;
import com.giut.server.upload.config.UploadProperties;
import com.giut.server.upload.service.ImageUrlValidator;
import com.giut.server.user.entity.User;
import com.giut.server.user.repository.UserRepository;
import com.giut.server.user.service.UserBlockService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class UserProfileCreateServiceTest {

    @Mock private UserRepository userRepository;
    @Mock private UserBlockService userBlockService;
    @Mock private UserProfileRepository userProfileRepository;
    @Mock private ProfileRoleRepository profileRoleRepository;
    @Mock private UserProfileRoleRepository userProfileRoleRepository;
    @Mock private ProfileTagRepository profileTagRepository;
    @Mock private UserProfileTagRepository userProfileTagRepository;
    @Mock private ProfileRoleSkillTagRepository profileRoleSkillTagRepository;
    @Mock private PortfolioItemRepository portfolioItemRepository;
    @Mock private PortfolioItemRoleRepository portfolioItemRoleRepository;
    @Mock private ActivityHistoryRepository activityHistoryRepository;
    @Mock private CompetitionScrapRepository competitionScrapRepository;
    @Mock private TeamScrapRepository teamScrapRepository;
    @Mock private TeamMemberRepository teamMemberRepository;
    @Mock private TeamApplicationRepository teamApplicationRepository;
    @Mock private ProfileRecommendationRepository profileRecommendationRepository;
    @Mock private ProfileCollaborationRepository profileCollaborationRepository;
    @Spy private ImageUrlValidator imageUrlValidator =
            new ImageUrlValidator(new UploadProperties("giut-images", "cdn.example.com"));
    @InjectMocks private UserProfileService userProfileService;

    private User user;

    @BeforeEach
    void setUp() {
        user = User.createOAuthUser("member@example.com", "카카오 닉네임", User.OAuthProvider.KAKAO, "kakao-12");
        ReflectionTestUtils.setField(user, "id", 12L);
        when(userRepository.findByIdForUpdate(12L)).thenReturn(Optional.of(user));
    }

    @Test
    void createReplacesLoginNicknameWithStrippedNickname() {
        stubSuccessfulCreate();

        var response = userProfileService.createMyProfile(12L, requestWithNickname(" 홍길동 "));

        assertThat(user.getNickname()).isEqualTo("홍길동");
        assertThat(response.profile().nickname()).isEqualTo("홍길동");
    }

    @Test
    void createKeepsLoginNicknameWhenNicknameIsOmitted() {
        stubSuccessfulCreate();

        var response = userProfileService.createMyProfile(12L, requestWithNickname(null));

        assertThat(user.getNickname()).isEqualTo("카카오 닉네임");
        assertThat(response.profile().nickname()).isEqualTo("카카오 닉네임");
    }

    @Test
    void duplicateCreateDoesNotChangeNickname() {
        stubRoleLookup();
        when(userProfileRepository.findById(12L)).thenReturn(Optional.of(mock(UserProfile.class)));

        assertThatThrownBy(() -> userProfileService.createMyProfile(12L, requestWithNickname("홍길동")))
                .isInstanceOf(ConflictException.class);
        assertThat(user.getNickname()).isEqualTo("카카오 닉네임");
    }

    @Test
    void createRejectsExternalImageUrl() {
        stubRoleLookup();
        when(userProfileRepository.findById(12L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> userProfileService.createMyProfile(12L, request("홍길동", "https://example.com/me.png")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("기웃에 업로드한 사진만 등록할 수 있습니다.");
        verify(userProfileRepository, never()).save(any());
        assertThat(user.getNickname()).isEqualTo("카카오 닉네임");
    }

    @Test
    void withdrawnAccountCannotChangeNicknameOrCreateProfile() {
        user.withdraw();

        assertThatThrownBy(() -> userProfileService.createMyProfile(12L, requestWithNickname("홍길동")))
                .isInstanceOf(ForbiddenException.class);
        assertThat(user.getNickname()).isEqualTo("카카오 닉네임");
        verifyNoInteractions(profileRoleRepository, userProfileRepository);
    }

    private void stubSuccessfulCreate() {
        stubRoleLookup();
        when(userProfileRepository.findById(12L)).thenReturn(Optional.empty());
        when(userProfileRepository.save(any(UserProfile.class))).thenAnswer(invocation -> {
            UserProfile profile = invocation.getArgument(0);
            ReflectionTestUtils.setField(profile, "userId", 12L);
            return profile;
        });
        when(portfolioItemRepository.countSummaryByUserId(12L)).thenReturn(mock(PortfolioCountProjection.class));
    }

    private void stubRoleLookup() {
        ProfileRole role = mock(ProfileRole.class);
        when(role.getCode()).thenReturn("BACKEND_DEVELOPER");
        when(role.getPrimaryRole()).thenReturn(ProfileRole.PrimaryRole.DEVELOPMENT);
        when(profileRoleRepository.findAllByCodeIn(List.of("BACKEND_DEVELOPER"))).thenReturn(List.of(role));
    }

    private static PutMyProfileRequest requestWithNickname(String nickname) {
        return request(nickname, null);
    }

    private static PutMyProfileRequest request(String nickname, String profileImageUrl) {
        return new PutMyProfileRequest(
                nickname,
                UserProfile.DepartmentType.COMPUTER_SCIENCE,
                List.of("DEVELOPMENT"),
                List.of("BACKEND_DEVELOPER"),
                UserProfile.ActivityStatus.LOOKING_FOR_TEAM,
                (short) 3,
                profileImageUrl,
                null,
                true,
                List.of(),
                List.of()
        );
    }
}
