package com.giut.server.profile.dto.request;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.giut.server.profile.dto.common.PortfolioItemDto;
import com.giut.server.profile.dto.common.ProfileCodeNameResponse;
import com.giut.server.profile.entity.PortfolioItem;
import com.giut.server.profile.dto.request.UpsertPortfolioItemRequest;
import jakarta.validation.Validation;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class UpsertPortfolioItemRequestTest {

    private final ObjectMapper objectMapper = new ObjectMapper()
            .enable(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES);

    @Test
    void createRequestWithoutRepresentativeDeserializes() throws Exception {
        UpsertPortfolioItemRequest request = objectMapper.readValue("""
                {
                  "imageUrls": ["https://example.com/image.png"],
                  "title": "프로젝트",
                  "caption": "설명",
                  "roles": ["BACKEND_DEVELOPER", "DATA_ANALYST"],
                  "markdownContent": "## 소개",
                  "skillTagIds": [1]
                }
                """, UpsertPortfolioItemRequest.class);

        assertThat(request.title()).isEqualTo("프로젝트");
        assertThat(request.roles()).containsExactly("BACKEND_DEVELOPER", "DATA_ANALYST");
        assertThat(request.skillTagIds()).containsExactly(1L);
        try (var factory = Validation.buildDefaultValidatorFactory()) {
            assertThat(factory.getValidator().validate(request)).isEmpty();
        }
    }

    @Test
    void rolesAreRequired() throws Exception {
        String json = """
                {
                  "imageUrls": ["https://example.com/image.png"],
                  "title": "프로젝트",
                  "caption": "설명",
                  "markdownContent": "## 소개"
                }
                """;
        UpsertPortfolioItemRequest missingRoles = objectMapper.readValue(json, UpsertPortfolioItemRequest.class);
        UpsertPortfolioItemRequest emptyRoles = objectMapper.readValue(
                json.replace("\"markdownContent\"", "\"roles\": [], \"markdownContent\""),
                UpsertPortfolioItemRequest.class
        );

        try (var factory = Validation.buildDefaultValidatorFactory()) {
            assertThat(factory.getValidator().validate(missingRoles))
                    .anySatisfy(violation -> assertThat(violation.getPropertyPath().toString()).isEqualTo("roles"));
            assertThat(factory.getValidator().validate(emptyRoles))
                    .anySatisfy(violation -> assertThat(violation.getPropertyPath().toString()).isEqualTo("roles"));
        }
    }

    @Test
    void imagesAndLinksAreOptionalAndLimited() throws Exception {
        String json = """
                {
                  "title": "프로젝트",
                  "caption": "설명",
                  "roles": ["BACKEND_DEVELOPER"],
                  "markdownContent": "## 소개"
                }
                """;
        UpsertPortfolioItemRequest withoutImagesAndLinks = objectMapper.readValue(json, UpsertPortfolioItemRequest.class);
        UpsertPortfolioItemRequest tooMany = objectMapper.readValue(json.replace("\"title\"", """
                "imageUrls": ["https://a.com/1.png", "https://a.com/2.png", "https://a.com/3.png", "https://a.com/4.png"],
                "links": ["https://a.com/1", "https://a.com/2", "https://a.com/3", "https://a.com/4", "https://a.com/5", "https://a.com/6"],
                "title\""""), UpsertPortfolioItemRequest.class);
        UpsertPortfolioItemRequest invalidUrls = objectMapper.readValue(json.replace("\"title\"", """
                "imageUrls": ["ftp://a.com/1.png"],
                "links": [""],
                "title\""""), UpsertPortfolioItemRequest.class);

        try (var factory = Validation.buildDefaultValidatorFactory()) {
            var validator = factory.getValidator();
            assertThat(validator.validate(withoutImagesAndLinks)).isEmpty();
            assertThat(validator.validate(tooMany))
                    .extracting(violation -> violation.getPropertyPath().toString())
                    .containsExactlyInAnyOrder("imageUrls", "links");
            assertThat(validator.validate(invalidUrls))
                    .extracting(violation -> violation.getPropertyPath().toString())
                    .contains("imageUrls[0].<list element>", "links[0].<list element>");
        }
    }

    @Test
    void responseImageUrlIsFirstImageOrNull() {
        PortfolioItem withImages = PortfolioItem.create(
                null, List.of("https://example.com/1.png", "https://example.com/2.png"), List.of("https://example.com"),
                "프로젝트", "설명", null, null, null, "## 소개"
        );
        PortfolioItem withoutImages = PortfolioItem.create(
                null, null, null, "프로젝트", "설명", null, null, null, "## 소개"
        );

        PortfolioItemDto first = PortfolioItemDto.from(withImages, List.of(), List.of());
        PortfolioItemDto empty = PortfolioItemDto.from(withoutImages, List.of(), List.of());

        assertThat(first.imageUrl()).isEqualTo("https://example.com/1.png");
        assertThat(first.imageUrls()).containsExactly("https://example.com/1.png", "https://example.com/2.png");
        assertThat(first.links()).containsExactly("https://example.com");
        assertThat(empty.imageUrl()).isNull();
        assertThat(empty.imageUrls()).isEmpty();
        assertThat(empty.links()).isEmpty();
    }

    @Test
    void responseStillIncludesFalseRepresentative() throws Exception {
        PortfolioItem portfolioItem = PortfolioItem.create(
                null, List.of("https://example.com/image.png"), List.of(), "프로젝트", "설명",
                null, null, null, "## 소개"
        );
        PortfolioItemDto response = PortfolioItemDto.from(
                portfolioItem, List.of(), List.of(new ProfileCodeNameResponse("BACKEND_DEVELOPER", "백엔드 개발자"))
        );

        assertThat(response.representative()).isFalse();
        assertThat(response.roles()).extracting(ProfileCodeNameResponse::code).containsExactly("BACKEND_DEVELOPER");
        assertThat(objectMapper.writeValueAsString(response)).contains("\"representative\":false");
    }
}
