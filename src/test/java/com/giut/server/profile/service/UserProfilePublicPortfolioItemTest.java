package com.giut.server.profile.service;

import com.giut.server.global.exception.ResourceNotFoundException;
import com.giut.server.profile.entity.PortfolioItem;
import com.giut.server.profile.entity.UserProfile;
import com.giut.server.profile.repository.PortfolioItemRepository;
import com.giut.server.profile.repository.PortfolioItemRoleRepository;
import com.giut.server.profile.repository.PortfolioItemSkillTagRepository;
import com.giut.server.profile.repository.UserProfileRepository;
import com.giut.server.user.entity.User;
import com.giut.server.user.repository.UserRepository;
import com.giut.server.user.service.UserBlockService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

// 다른 사람 포트폴리오 단건 조회가 공개 목록과 같은 노출 조건을 지키는지 확인한다.
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class UserProfilePublicPortfolioItemTest {

    private static final long VIEWER_ID = 1L;
    private static final long OWNER_ID = 2L;
    private static final long ITEM_ID = 10L;

    @Mock private UserBlockService userBlockService;
    @Mock private UserProfileRepository userProfileRepository;
    @Mock private UserRepository userRepository;
    @Mock private PortfolioItemRepository portfolioItemRepository;
    @Mock private PortfolioItemSkillTagRepository portfolioItemSkillTagRepository;
    @Mock private PortfolioItemRoleRepository portfolioItemRoleRepository;
    @InjectMocks private UserProfileService userProfileService;

    @BeforeEach
    void publicActiveOwner() {
        UserProfile profile = mock(UserProfile.class);
        when(profile.isSearchable()).thenReturn(true);
        when(profile.getActivityStatus()).thenReturn(UserProfile.ActivityStatus.LOOKING_FOR_TEAM);
        when(userProfileRepository.findById(OWNER_ID)).thenReturn(Optional.of(profile));
        User owner = mock(User.class);
        when(owner.getStatus()).thenReturn(User.Status.ACTIVE);
        when(userRepository.findById(OWNER_ID)).thenReturn(Optional.of(owner));
    }

    @Test
    void returnsItemInShowcase() {
        givenItem(1);

        var response = userProfileService.getPublicPortfolioItem(VIEWER_ID, OWNER_ID, ITEM_ID);

        assertThat(response.id()).isEqualTo(ITEM_ID);
        assertThat(response.showcaseOrder()).isEqualTo(1);
    }

    @Test
    void hiddenItemIsNotFound() {
        givenItem(null);

        assertNotFound();
    }

    @Test
    void itemOfAnotherUserIsNotFound() {
        when(portfolioItemRepository.findByIdAndUser_Id(ITEM_ID, OWNER_ID)).thenReturn(Optional.empty());

        assertNotFound();
    }

    @Test
    void blockedViewerIsNotFoundBeforeLoadingItem() {
        givenItem(1);
        doThrow(new ResourceNotFoundException("공개 프로필을 찾을 수 없습니다."))
                .when(userBlockService).requireProfilesVisible(VIEWER_ID, OWNER_ID);

        assertNotFound();
        verify(portfolioItemRepository, never()).findByIdAndUser_Id(any(), any());
    }

    @Test
    void privateProfileIsNotFound() {
        givenItem(1);
        when(userProfileRepository.findById(OWNER_ID)).thenReturn(Optional.empty());

        assertNotFound();
    }

    private void givenItem(Integer showcaseOrder) {
        PortfolioItem item = mock(PortfolioItem.class);
        when(item.getId()).thenReturn(ITEM_ID);
        when(item.getShowcaseOrder()).thenReturn(showcaseOrder);
        when(portfolioItemRepository.findByIdAndUser_Id(ITEM_ID, OWNER_ID)).thenReturn(Optional.of(item));
        when(portfolioItemSkillTagRepository.findAllByPortfolioItem_IdIn(List.of(ITEM_ID))).thenReturn(List.of());
        when(portfolioItemRoleRepository.findAllByPortfolioItem_IdIn(List.of(ITEM_ID))).thenReturn(List.of());
    }

    private void assertNotFound() {
        assertThatThrownBy(() -> userProfileService.getPublicPortfolioItem(VIEWER_ID, OWNER_ID, ITEM_ID))
                .isInstanceOf(ResourceNotFoundException.class);
    }
}
