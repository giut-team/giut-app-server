package com.giut.server.user.support;

import com.giut.server.notification.entity.Notification;
import com.giut.server.notification.entity.PushDelivery;
import com.giut.server.notification.entity.PushDevice;
import com.giut.server.profile.entity.ActivityHistory;
import com.giut.server.profile.entity.PortfolioItem;
import com.giut.server.profile.entity.PortfolioItemRole;
import com.giut.server.profile.entity.PortfolioItemSkillTag;
import com.giut.server.profile.entity.ProfileReport;
import com.giut.server.profile.entity.ProfileRole;
import com.giut.server.profile.entity.ProfileShareLink;
import com.giut.server.profile.entity.ProfileTag;
import com.giut.server.profile.entity.UserProfile;
import com.giut.server.profile.entity.UserProfileRole;
import com.giut.server.profile.entity.UserProfileTag;
import com.giut.server.user.entity.User;
import jakarta.persistence.EntityManager;
import org.springframework.beans.BeanUtils;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.time.YearMonth;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 탈퇴하면 지워야 하는 데이터를 종류마다 한 행씩 만들고 회원별로 읽는다. H2와 MySQL 테스트가 함께 쓴다. */
public class PersonalDataFixture {

    /** 회원의 행이 남으면 안 되는 테이블. 자식 테이블을 먼저 적어 지우는 순서로도 쓴다. */
    private static final Map<String, String> OWNED_ROWS = new LinkedHashMap<>();

    static {
        OWNED_ROWS.put("portfolio_item_roles", "portfolio_item_id in (select id from portfolio_items where user_id = ?)");
        OWNED_ROWS.put("portfolio_item_skill_tags", "portfolio_item_id in (select id from portfolio_items where user_id = ?)");
        OWNED_ROWS.put("push_deliveries", "device_id in (select id from push_devices where user_id = ?)");
        for (String table : List.of("portfolio_items", "activity_histories", "profile_share_links",
                "user_profile_roles", "user_profile_tags", "notifications", "push_devices")) {
            OWNED_ROWS.put(table, "user_id = ?");
        }
    }

    private final EntityManager em;
    private final TransactionTemplate transactions;
    private final JdbcTemplate jdbc;

    public PersonalDataFixture(EntityManager em, TransactionTemplate transactions, JdbcTemplate jdbc) {
        this.em = em;
        this.transactions = transactions;
        this.jdbc = jdbc;
    }

    /** 프로필이 없으면 함께 만든다. 신고는 reporterId가 이 회원을 신고한 기록이다. */
    public void save(Long userId, Long reporterId) {
        transactions.executeWithoutResult(status -> {
            Instant now = Instant.now();
            User user = em.find(User.class, userId);
            ReflectionTestUtils.setField(user, "studentNo", "2026" + userId);
            UserProfile profile = em.find(UserProfile.class, userId);
            if (profile == null) {
                profile = UserProfile.create(user, UserProfile.DepartmentType.COMPUTER_SCIENCE,
                        UserProfile.ActivityStatus.LOOKING_FOR_TEAM, null, null, null, null, true, "[]");
                em.persist(profile);
            }
            profile.update(UserProfile.ActivityStatus.LOOKING_FOR_TEAM, (short) 3, UserProfile.Gender.FEMALE,
                    "https://example.com/me.png", "지울 소개", true, "[\"DEVELOPMENT\"]");
            ProfileRole role = BeanUtils.instantiateClass(ProfileRole.class);
            ReflectionTestUtils.setField(role, "primaryRole", ProfileRole.PrimaryRole.DEVELOPMENT);
            ReflectionTestUtils.setField(role, "code", "ROLE_" + userId);
            ReflectionTestUtils.setField(role, "name", "역할");
            em.persist(role);
            ProfileTag tag = ProfileTag.create(ProfileTag.TagType.SKILL, "tag-" + userId, "tag-" + userId);
            em.persist(tag);
            em.persist(UserProfileRole.create(profile, role));
            em.persist(UserProfileTag.create(profile, tag));

            PortfolioItem item = PortfolioItem.create(user, List.of("https://example.com/work.png"), List.of(),
                    "작업물", "설명", null, null, null, "본문");
            em.persist(item);
            em.persist(PortfolioItemRole.create(item, role, 0));
            em.persist(PortfolioItemSkillTag.create(item, tag));
            em.persist(ActivityHistory.create(user, ActivityHistory.Category.CLUB, "활동", "동아리",
                    YearMonth.of(2025, 1), YearMonth.of(2025, 2)));
            em.persist(ProfileShareLink.create(profile, "hash-" + userId, now.plusSeconds(3600)));

            Notification notification = Notification.create(
                    user, Notification.Type.SYSTEM, "제목", "본문", null, null, null, false, now);
            em.persist(notification);
            PushDevice device = PushDevice.register(
                    user, "install-" + userId, "token-" + userId, PushDevice.Platform.IOS, null, now);
            em.persist(device);
            em.persist(PushDelivery.pending(notification, device, now));
            em.persist(ProfileReport.create(
                    em.find(User.class, reporterId), profile, ProfileReport.Reason.OTHER, "신고 설명"));
        });
    }

    /**
     * 회원 300명이 포트폴리오를 3개씩, 항목마다 역할을 하나씩 가진 상태. 행이 몇 개뿐이면 MySQL이 다른 실행 계획을 골라
     * 운영에서 날 교착이 드러나지 않는다. {@link #save}가 만든 역할을 쓰므로 그 뒤에 부른다. MySQL 전용이다.
     */
    public void saveOtherMembersPortfolios() {
        jdbc.update("""
                insert into users (email, nickname, role, status, token_version, created_at, updated_at)
                with recursive n(i) as (select 1 union all select i + 1 from n where i < 300)
                select concat('member', i, '@example.com'), '회원', 'STUDENT', 'ACTIVE', 0, now(), now() from n
                """);
        jdbc.update("""
                insert into portfolio_items (user_id, image_urls, links, title, caption, markdown_content,
                    is_representative, created_at, updated_at)
                select u.id, '[]', '[]', '작업물', '설명', '본문', 0, now(), now()
                from users u join (select 1 union all select 2 union all select 3) copies
                where u.email like 'member%@example.com'
                """);
        jdbc.update("""
                insert into portfolio_item_roles (portfolio_item_id, role_id, selection_order)
                select p.id, (select min(id) from profile_roles), 0 from portfolio_items p join users u on u.id = p.user_id
                where u.email like 'member%@example.com'
                """);
        jdbc.execute("analyze table users, portfolio_items, portfolio_item_roles");
    }

    /** 테이블마다 이 회원의 행. */
    public Map<String, List<Map<String, Object>>> ownedRows(Long userId) {
        Map<String, List<Map<String, Object>>> rows = new LinkedHashMap<>();
        OWNED_ROWS.forEach((table, condition) ->
                rows.put(table, read("select * from " + table + " where " + condition, userId)));
        return rows;
    }

    /** 회원 행, 프로필 행, 이 회원이 신고당한 기록. */
    public List<Map<String, Object>> memberRows(Long userId) {
        return List.of(read("select * from users where id = ?", userId).getFirst(),
                read("select * from user_profiles where user_id = ?", userId).getFirst(),
                reportOf(userId));
    }

    public Map<String, Object> reportOf(Long userId) {
        return read("select * from profile_reports where reported_profile_user_id = ?", userId).getFirst();
    }

    public void deleteAll() {
        jdbc.update("delete from profile_reports");
        OWNED_ROWS.keySet().forEach(table -> jdbc.update("delete from " + table));
        jdbc.update("delete from user_profiles");
        jdbc.update("delete from profile_tags");
        jdbc.update("delete from profile_roles");
    }

    /** H2는 JSON을 byte[]로 돌려줘 그대로는 비교할 수 없다. */
    private List<Map<String, Object>> read(String sql, Long userId) {
        List<Map<String, Object>> rows = jdbc.queryForList(sql, userId);
        rows.forEach(row -> row.replaceAll((column, value) -> value instanceof byte[] bytes ? new String(bytes) : value));
        return rows;
    }
}
