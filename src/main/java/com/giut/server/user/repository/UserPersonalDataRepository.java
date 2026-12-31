package com.giut.server.user.repository;

import com.giut.server.notification.entity.Notification;
import com.giut.server.user.entity.User;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

import java.util.List;

/**
 * 탈퇴한 회원만 쓰던 데이터를 지운다. 이런 데이터를 담는 엔티티를 추가하면 여기에도 추가한다.
 * 다른 테이블이 참조하는 행을 나중에 지우도록 {@link #deleteAllByUserId}의 순서를 지킨다.
 */
public interface UserPersonalDataRepository extends Repository<User, Long> {

    default void deleteAllByUserId(Long userId) {
        deletePortfolioItemRoles(userId);
        deletePortfolioItemSkillTags(userId);
        deletePortfolioItems(userId);
        deleteActivityHistories(userId);
        deleteProfileShareLinks(userId);
        deleteProfileRoles(userId);
        deleteProfileTags(userId);
        // 푸시 발송 기록은 DB가 알림·기기와 함께 지운다(ON DELETE CASCADE).
        deleteNotifications(userId);
        deleteChatPushesSentBy(userId);
        deletePushDevices(userId);
        eraseReportSnapshots(userId, User.WITHDRAWN_NICKNAME);
    }

    @Modifying
    @Query("delete from PortfolioItemRole r where r.portfolioItem.id in (select p.id from PortfolioItem p where p.user.id = :userId)")
    void deletePortfolioItemRoles(@Param("userId") Long userId);

    @Modifying
    @Query("delete from PortfolioItemSkillTag t where t.portfolioItem.id in (select p.id from PortfolioItem p where p.user.id = :userId)")
    void deletePortfolioItemSkillTags(@Param("userId") Long userId);

    @Modifying
    @Query("delete from PortfolioItem p where p.user.id = :userId")
    void deletePortfolioItems(@Param("userId") Long userId);

    @Modifying
    @Query("delete from ActivityHistory h where h.user.id = :userId")
    void deleteActivityHistories(@Param("userId") Long userId);

    @Modifying
    @Query("delete from ProfileShareLink l where l.profile.userId = :userId")
    void deleteProfileShareLinks(@Param("userId") Long userId);

    @Modifying
    @Query("delete from UserProfileRole r where r.profile.userId = :userId")
    void deleteProfileRoles(@Param("userId") Long userId);

    @Modifying
    @Query("delete from UserProfileTag t where t.profile.userId = :userId")
    void deleteProfileTags(@Param("userId") Long userId);

    @Modifying
    @Query("delete from Notification n where n.user.id = :userId")
    void deleteNotifications(@Param("userId") Long userId);

    /** 다른 회원이 받은 채팅 푸시에는 보낸 회원의 닉네임이 들어 있다. 다른 알림의 저장을 막지 않게 먼저 찾고 번호로 지운다. */
    default void deleteChatPushesSentBy(Long userId) {
        List<Long> ids = findNotificationIdsByDedupKeyPrefix(Notification.chatMessageKeyPrefix(userId));
        if (!ids.isEmpty()) {
            deleteNotificationsByIds(ids);
        }
    }

    @Query("select n.id from Notification n where n.dedupKey like concat(:prefix, '%') order by n.id")
    List<Long> findNotificationIdsByDedupKeyPrefix(@Param("prefix") String prefix);

    @Modifying
    @Query("delete from Notification n where n.id in :ids")
    void deleteNotificationsByIds(@Param("ids") List<Long> ids);

    @Modifying
    @Query("delete from PushDevice d where d.user.id = :userId")
    void deletePushDevices(@Param("userId") Long userId);

    @Modifying
    @Query("""
            update ProfileReport r
            set r.snapshotNickname = :nickname, r.snapshotBio = null, r.snapshotProfileImageUrl = null
            where r.reportedProfile.userId = :userId
            """)
    void eraseReportSnapshots(@Param("userId") Long userId, @Param("nickname") String nickname);
}
