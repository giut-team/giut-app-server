package com.giut.server.profile.seed;

import com.giut.server.competition.entity.Competition;
import com.giut.server.profile.entity.ProfileTag;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

class InterestTagSqlTest {

    private static final Pattern INTEREST_ROW = Pattern.compile("\\('INTEREST', '([^']+)', '([^']+)', '([^']+)'");

    /** 카테고리를 추가하거나 이름을 바꾸면 새 DB를 채우는 SQL의 관심 분야도 함께 바꿔야 한다. */
    @Test
    void seedInterestsMatchCompetitionCategories() throws Exception {
        String sql = new ClassPathResource("db/seed/profile_tags.sql").getContentAsString(StandardCharsets.UTF_8);
        List<String> rows = INTEREST_ROW.matcher(sql).results()
                .map(row -> row.group(1) + "|" + row.group(2) + "|" + row.group(3)).toList();

        assertThat(rows).containsExactlyElementsOf(Arrays.stream(Competition.Category.values())
                .map(ProfileTag::createInterest)
                .map(tag -> tag.getName() + "|" + tag.getNormalizedName() + "|" + tag.getCompetitionCategory())
                .toList());
    }
}
