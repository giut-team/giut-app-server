package com.giut.server.upload.service;

import com.giut.server.profile.entity.PortfolioItem;
import com.giut.server.profile.entity.ProfileReport;
import com.giut.server.profile.entity.UserProfile;
import com.giut.server.profile.entity.UserProfile.DepartmentType;
import com.giut.server.user.entity.User;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** 여기서 찾지 못한 사진은 S3에서 지워진다. H2와 MySQL 하위 클래스가 같은 시나리오를 실행한다. */
@Transactional
abstract class UsedImageReaderScenarios {

    @Autowired private EntityManager em;
    @Autowired private UsedImageReader reader;

    @Test
    void findsImagesInEveryPlaceRegardlessOfDomainAndSuffix() {
        String reported = key("profiles", "jpg");
        String profile = key("profiles", "webp");
        String firstImage = key("portfolio", "jpg");
        String secondImage = key("portfolio", "png");
        String firstContentImage = key("portfolio", "webp");
        String secondContentImage = key("profiles", "png");
        String link = key("portfolio", "png");

        User reporter = user("reporter");
        User owner = user("owner");
        profile(reporter, null);
        UserProfile ownerProfile = profile(owner, "https://cdn.example.com/" + reported + "?v=1");
        ProfileReport report = ProfileReport.create(reporter, ownerProfile, ProfileReport.Reason.OTHER, null);
        report.review(reporter, ProfileReport.Status.DISMISSED, null);
        em.persist(report);
        // 신고당한 뒤 사진을 바꿔서, 신고 당시 사진은 신고 기록에만 남는다.
        ownerProfile.update(UserProfile.ActivityStatus.RESTING, null, null,
                "https://old-cdn.example.net/" + profile + "?v=1", null, true, "[]");

        portfolio(owner, List.of(), List.of(), "사진 없는 소개");
        portfolio(owner,
                List.of("https://cdn.example.com/" + firstImage, "https://old-cdn.example.net/" + secondImage + "?v=1"),
                List.of("https://github.com/giut", "https://old-cdn.example.net/" + link + "?v=1#top"),
                "사진은 사진 목록과 링크에만 있다");
        portfolio(owner, List.of(), List.of(),
                "## 소개\n![](https://old-cdn.example.net/" + firstContentImage + "?v=1) 글 ![](https://cdn.example.com/"
                        + secondContentImage + ")\n끝");
        em.flush();
        em.clear();

        assertThat(reader.readKeys()).containsExactlyInAnyOrder(reported, profile, firstImage, secondImage,
                firstContentImage, secondContentImage, link);
    }

    private String key(String directory, String extension) {
        return directory + "/" + UUID.randomUUID() + "." + extension;
    }

    private User user(String name) {
        User user = User.createOAuthUser(name + "@example.com", name, User.OAuthProvider.KAKAO, name);
        em.persist(user);
        return user;
    }

    private UserProfile profile(User user, String imageUrl) {
        UserProfile profile = UserProfile.create(user, DepartmentType.COMPUTER_SCIENCE,
                UserProfile.ActivityStatus.RESTING, null, null, imageUrl, null, true, "[]");
        em.persist(profile);
        return profile;
    }

    private void portfolio(User user, List<String> imageUrls, List<String> links, String content) {
        em.persist(PortfolioItem.create(user, imageUrls, links, "제목", "설명", null, null, null, content));
    }
}
