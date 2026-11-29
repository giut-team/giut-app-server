package com.giut.server.profile.seed;

import org.springframework.stereotype.Component;

import java.util.List;

@Component
public class DefaultProfileTagCatalog {

    // Keep the existing interest defaults from db/seed/profile_tags.sql.
    public List<String> interests() {
        return List.of("IT/과학", "데이터", "창업", "환경/ESG", "문화/예술");
    }
}
