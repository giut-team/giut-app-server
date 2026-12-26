package com.giut.server.upload.repository;

import com.giut.server.profile.entity.UserProfile;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

import java.util.List;

/** 사진 주소를 저장하는 곳을 모두 조회한다. 사진 주소를 저장하는 컬럼을 추가하면 여기에도 추가한다. */
public interface UsedImageRepository extends Repository<UserProfile, Long> {

    @Query("select p.profileImageUrl from UserProfile p where p.profileImageUrl is not null")
    List<String> findProfileImageUrls();

    @Query("select p.imageUrls as imageUrls, p.links as links from PortfolioItem p")
    List<PortfolioUrls> findPortfolioUrls();

    /** 본문은 길 수 있어 사진 폴더 이름이 들어간 것만 읽는다. */
    @Query("""
            select p.markdownContent from PortfolioItem p
            where p.markdownContent like '%profiles/%' or p.markdownContent like '%portfolio/%'
            """)
    List<String> findPortfolioContentsWithImage();

    @Query("select r.snapshotProfileImageUrl from ProfileReport r where r.snapshotProfileImageUrl is not null")
    List<String> findReportedProfileImageUrls();

    interface PortfolioUrls {
        List<String> getImageUrls();

        List<String> getLinks();
    }
}
