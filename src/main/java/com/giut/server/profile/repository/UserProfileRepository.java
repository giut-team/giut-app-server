package com.giut.server.profile.repository;

import com.giut.server.profile.entity.UserProfile;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface UserProfileRepository extends JpaRepository<UserProfile, Long> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from UserProfile p where p.userId = :userId")
    Optional<UserProfile> findByIdForUpdate(@Param("userId") Long userId);

    // 목록과 총개수에 같은 공개 범위, 양방향 차단 조건, 검색 필터를 적용한다.
    String PUBLIC_PROFILE_FILTER = """
            FROM user_profiles profile
            JOIN users profileUser ON profileUser.id = profile.user_id
            WHERE profile.is_searchable = true
              AND profile.activity_status <> :excludedActivityStatus
              AND profileUser.status = :userStatus
              AND profile.user_id <> :excludedUserId
              AND NOT EXISTS (
                  SELECT 1 FROM user_blocks outgoing
                  WHERE outgoing.blocker_user_id = :excludedUserId
                    AND outgoing.blocked_user_id = profile.user_id
              )
              AND NOT EXISTS (
                  SELECT 1 FROM user_blocks incoming
                  WHERE incoming.blocked_user_id = :excludedUserId
                    AND incoming.blocker_user_id = profile.user_id
              )
              AND (:primaryRole IS NULL OR JSON_CONTAINS(profile.primary_roles, JSON_QUOTE(:primaryRole)) = 1)
              AND (
                  :roleCode IS NULL
                  OR EXISTS (
                      SELECT 1
                      FROM user_profile_roles userProfileRole
                      JOIN profile_roles role ON role.id = userProfileRole.role_id
                      WHERE userProfileRole.user_id = profile.user_id
                        AND role.code = :roleCode
                  )
              )
              AND (:activityStatus IS NULL OR profile.activity_status = :activityStatus)
              AND (:filterDepartments = FALSE OR profile.department_type IN (:departmentTypes))
              AND (:filterGrades = FALSE OR profile.grade IN (:grades))
              AND (
                  :skillTagId IS NULL
                  OR EXISTS (
                      SELECT 1
                      FROM user_profile_tags userProfileTag
                      JOIN profile_tags tag ON tag.id = userProfileTag.tag_id
                      WHERE userProfileTag.user_id = profile.user_id
                        AND tag.id = :skillTagId
                        AND tag.tag_type = 'SKILL'
                  )
              )
              AND (
                  :keywordPattern IS NULL
                  OR LOWER(profileUser.nickname) LIKE :keywordPattern ESCAPE '!'
                  OR LOWER(profile.bio) LIKE :keywordPattern ESCAPE '!'
                  OR profile.department_type IN (:keywordDepartmentTypes)
                  OR EXISTS (
                      SELECT 1
                      FROM user_profile_tags keywordProfileTag
                      JOIN profile_tags keywordTag ON keywordTag.id = keywordProfileTag.tag_id
                      WHERE keywordProfileTag.user_id = profile.user_id
                        AND keywordTag.tag_type = 'SKILL'
                        AND keywordTag.normalized_name LIKE :keywordPattern ESCAPE '!'
                  )
              )
            """;

    @Query(
            value = "SELECT profile.*\n" + PUBLIC_PROFILE_FILTER + "ORDER BY profile.user_id DESC",
            countQuery = "SELECT COUNT(*)\n" + PUBLIC_PROFILE_FILTER,
            nativeQuery = true
    )
    Page<UserProfile> findPublicProfiles(
            @Param("excludedActivityStatus") String excludedActivityStatus,
            @Param("userStatus") String userStatus,
            @Param("excludedUserId") Long excludedUserId,
            @Param("primaryRole") String primaryRole,
            @Param("roleCode") String roleCode,
            @Param("activityStatus") String activityStatus,
            @Param("filterDepartments") boolean filterDepartments,
            @Param("departmentTypes") List<String> departmentTypes,
            @Param("filterGrades") boolean filterGrades,
            @Param("grades") List<Short> grades,
            @Param("skillTagId") Long skillTagId,
            @Param("keywordPattern") String keywordPattern,
            @Param("keywordDepartmentTypes") List<String> keywordDepartmentTypes,
            Pageable pageable
    );
}
