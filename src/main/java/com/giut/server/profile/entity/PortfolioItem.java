package com.giut.server.profile.entity;

import com.giut.server.global.entity.BaseTimeEntity;

import com.giut.server.user.entity.User;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.ForeignKey;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.LocalDate;
import java.util.List;
import java.util.Objects;

@Entity
@Table(
        name = "portfolio_items",
        indexes = @Index(name = "idx_portfolio_items_user_showcase", columnList = "user_id, showcase_order")
)
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class PortfolioItem extends BaseTimeEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false, foreignKey = @ForeignKey(name = "fk_portfolio_items_user"))
    private User user;

    // 검색 조건으로 쓰지 않고 항목과 함께만 읽는 URL 목록이라 별도 테이블 없이 JSON 배열로 저장한다.
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "image_urls", columnDefinition = "json", nullable = false)
    private List<String> imageUrls;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "links", columnDefinition = "json", nullable = false)
    private List<String> links;

    @Column(nullable = false, length = 100)
    private String title;

    @Column(nullable = false, length = 200)
    private String caption;

    @Column(name = "project_start_date")
    private LocalDate projectStartDate;

    @Column(name = "project_end_date")
    private LocalDate projectEndDate;

    @Column(name = "team_size")
    private Integer teamSize;

    @Column(name = "markdown_content", nullable = false, columnDefinition = "text")
    private String markdownContent;

    @Column(name = "showcase_order", nullable = true)
    private Integer showcaseOrder;

    @Column(name = "is_representative", nullable = false)
    private boolean representative;

    public static PortfolioItem create(
            User user,
            List<String> imageUrls,
            List<String> links,
            String title,
            String caption,
            LocalDate projectStartDate,
            LocalDate projectEndDate,
            Integer teamSize,
            String markdownContent
    ) {
        PortfolioItem portfolioItem = new PortfolioItem();
        portfolioItem.user = user;
        portfolioItem.imageUrls = copyOrEmpty(imageUrls);
        portfolioItem.links = copyOrEmpty(links);
        portfolioItem.title = title;
        portfolioItem.caption = caption;
        portfolioItem.projectStartDate = projectStartDate;
        portfolioItem.projectEndDate = projectEndDate;
        portfolioItem.teamSize = teamSize;
        portfolioItem.markdownContent = markdownContent;
        return portfolioItem;
    }

    public void update(
            List<String> imageUrls,
            List<String> links,
            String title,
            String caption,
            LocalDate projectStartDate,
            LocalDate projectEndDate,
            Integer teamSize,
            String markdownContent
    ) {
        this.imageUrls = copyOrEmpty(imageUrls);
        this.links = copyOrEmpty(links);
        this.title = title;
        this.caption = caption;
        this.projectStartDate = projectStartDate;
        this.projectEndDate = projectEndDate;
        this.teamSize = teamSize;
        this.markdownContent = markdownContent;
    }

    public void changeShowcaseOrder(Integer showcaseOrder) {
        this.showcaseOrder = showcaseOrder;
        // 쇼케이스에서 빠지는데 대표 포트폴리오로 남아있는 모순을 막기 위해 같이 해제한다.
        if (showcaseOrder == null) {
            this.representative = false;
        }
    }

    public void makeRepresentative() {
        if (showcaseOrder == null) {
            throw new IllegalArgumentException("공개 프로필에 노출 중인 포트폴리오만 대표로 지정할 수 있습니다.");
        }
        this.representative = true;
    }

    public void clearRepresentative() {
        this.representative = false;
    }

    private static List<String> copyOrEmpty(List<String> values) {
        return List.copyOf(Objects.requireNonNullElse(values, List.of()));
    }
}
