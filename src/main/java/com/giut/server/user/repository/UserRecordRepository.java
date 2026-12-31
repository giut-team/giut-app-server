package com.giut.server.user.repository;

import com.giut.server.user.entity.User;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/**
 * 회원이 남긴 기록이 있는지 확인한다. 계정을 연결할 때 기록이 있는 계정을 삭제하지 않게 막는다.
 *
 * <p>회원을 참조하는 엔티티를 추가하면 아래 조회에도 추가한다. 관리자만 남기는 검토 기록,
 * 연결할 때 함께 옮기는 {@code AppleRefreshToken}과 {@code BugReport}, 계정과 함께 지우는 {@code LoginSession}은 넣지 않는다.
 */
public interface UserRecordRepository extends Repository<User, Long> {

    @Query("""
            select case when count(u) > 0 then true else false end
            from User u
            where u.id = :userId and (
                exists (select 1 from UserProfile r where r.userId = u.id)
                or exists (select 1 from ActivityHistory r where r.user = u)
                or exists (select 1 from PortfolioItem r where r.user = u)
                or exists (select 1 from ProfileRecommendation r where r.recommender = u or r.recommendedUser = u)
                or exists (select 1 from ProfileReport r where r.reporter = u)
                or exists (select 1 from UserBlock r where r.blocker = u or r.blockedUser = u)
                or exists (select 1 from Team r where r.leader = u)
                or exists (select 1 from TeamMember r where r.userId = u.id)
                or exists (select 1 from TeamApplication r where r.userId = u.id)
                or exists (select 1 from TeamScrap r where r.user = u)
                or exists (select 1 from ChatRoomMember r where r.userId = u.id)
                or exists (select 1 from ChatMessage r where r.senderId = u.id)
                or exists (select 1 from Competition r where r.submittedByUser = u)
                or exists (select 1 from CompetitionIngestion r where r.submittedByUser = u)
                or exists (select 1 from CompetitionExtractionJob r where r.requester = u)
                or exists (select 1 from CompetitionExtractionJobSubscription r where r.user = u)
                or exists (select 1 from CompetitionScrap r where r.user = u)
                or exists (select 1 from Notification r where r.user = u)
                or exists (select 1 from PushDevice r where r.user = u)
            )
            """)
    boolean existsByUserId(@Param("userId") Long userId);
}
