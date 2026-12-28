package com.giut.server.profile.entity;

import com.giut.server.competition.entity.Competition;
import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.Locale;

@Entity @Table(name = "profile_tags", uniqueConstraints = {
        @UniqueConstraint(name = "uk_profile_tags_type_name", columnNames = {"tag_type", "normalized_name"}),
        @UniqueConstraint(name = "uk_profile_tags_competition_category", columnNames = "competition_category")}) @Getter @NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ProfileTag {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Enumerated(EnumType.STRING) @Column(name = "tag_type", nullable = false, length = 20)
    private TagType tagType;

    @Column(nullable = false, length = 80)
    private String name;

    @Column(name = "normalized_name", nullable = false, length = 80)
    private String normalizedName;

    /** 관심 분야(INTEREST)가 가리키는 공모전 카테고리. 기술 스택(SKILL)은 null이다(V48). */
    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "competition_category", length = 40)
    private Competition.Category competitionCategory;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    public static ProfileTag create(TagType tagType, String name, String normalizedName) {
        ProfileTag tag = new ProfileTag();
        tag.tagType = tagType;
        tag.name = name;
        tag.normalizedName = normalizedName;
        return tag;
    }

    public static ProfileTag createInterest(Competition.Category category) {
        String name = category.getDisplayName();
        ProfileTag tag = create(TagType.INTEREST, name, name.toLowerCase(Locale.ROOT));
        tag.competitionCategory = category;
        return tag;
    }

    @PrePersist void onCreate() {
        if (createdAt == null) createdAt = Instant.now();
    }

    public enum TagType { SKILL, INTEREST }
}
