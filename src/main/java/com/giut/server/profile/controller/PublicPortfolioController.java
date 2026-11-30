package com.giut.server.profile.controller;

import com.giut.server.global.dto.ResultDto;
import com.giut.server.global.swagger.SwaggerExamples;
import com.giut.server.profile.dto.common.PortfolioItemDto;
import com.giut.server.profile.dto.response.PortfolioItemListResponse;
import com.giut.server.profile.service.UserProfileService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.ExampleObject;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "Portfolio", description = "내 프로필 포트폴리오 관리 및 공개 포트폴리오 조회")
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/profile")
public class PublicPortfolioController {

    private final UserProfileService userProfileService;

    @GetMapping("/{userId}/portfolio-items")
    @Operation(
            summary = "공개 포트폴리오 목록 조회",
            description = "공개 프로필에 노출하도록 선택한 포트폴리오만 노출 순서대로 조회합니다. 최대 6개가 반환되며, 숨김 처리된 포트폴리오는 포함되지 않습니다."
    )
    @SecurityRequirement(name = "JWT")
    @ApiResponses({
            @ApiResponse(
                    responseCode = "200",
                    description = "공개 포트폴리오 목록 조회 성공",
                    content = @Content(
                            mediaType = "application/json",
                            schema = @Schema(implementation = PortfolioItemListResponse.class),
                            examples = @ExampleObject(value = "{\"portfolioItems\":[{\"id\":15,\"imageUrl\":\"https://cdn.giut.com/portfolio/esg.png\",\"imageUrls\":[\"https://cdn.giut.com/portfolio/esg.png\"],\"links\":[\"https://github.com/giut-team/data-contest\"],\"title\":\"ESG 캠페인 팀 회의\",\"caption\":\"일정 정리와 회의록 작성을 맡았어요.\",\"projectStartDate\":\"2025-09-01\",\"projectEndDate\":\"2025-12-31\",\"teamSize\":5,\"roles\":[{\"code\":\"BACKEND_DEVELOPER\",\"name\":\"백엔드 개발자\"},{\"code\":\"DATA_ANALYST\",\"name\":\"데이터 분석\"}],\"markdownContent\":\"## 프로젝트 소개\\n\\n회의 일정과 산출물을 관리했습니다.\",\"skillTags\":[{\"id\":1,\"type\":\"SKILL\",\"name\":\"Python\"}],\"showcaseOrder\":1,\"representative\":true}]}")
                    )
            ),
            @ApiResponse(
                    responseCode = "400",
                    description = "userId 형식 오류",
                    content = @Content(mediaType = "application/json", schema = @Schema(implementation = ResultDto.class), examples = @ExampleObject(value = "{\"success\":false,\"message\":\"MethodArgumentTypeMismatchException : userId는 숫자여야 합니다.\",\"code\":400}"))
            ),
            @ApiResponse(
                    responseCode = "401",
                    description = "인증 실패 또는 토큰 누락",
                    content = @Content(mediaType = "application/json", schema = @Schema(implementation = ResultDto.class), examples = @ExampleObject(value = "{\"success\":false,\"message\":\"인증이 필요합니다.\",\"code\":401}"))
            ),
            @ApiResponse(
                    responseCode = "404",
                    description = "공개 프로필을 찾을 수 없음",
                    content = @Content(mediaType = "application/json", schema = @Schema(implementation = ResultDto.class), examples = @ExampleObject(value = "{\"success\":false,\"message\":\"Resource not Found : 공개 프로필을 찾을 수 없습니다.\",\"code\":404}"))
            ),
            @ApiResponse(
                    responseCode = "500",
                    description = "서버 내부 오류",
                    content = @Content(mediaType = "application/json", schema = @Schema(implementation = ResultDto.class), examples = @ExampleObject(value = "{\"success\":false,\"message\":\"Internal server error\",\"code\":500}"))
            )
    })
    public ResponseEntity<PortfolioItemListResponse> getPublicPortfolioItems(
            @PathVariable Long userId, Authentication authentication
    ) {
        return ResponseEntity.ok(userProfileService.getPublicPortfolioItems(Long.valueOf(authentication.getName()), userId));
    }

    @GetMapping("/{userId}/portfolio-items/{portfolioItemId}")
    @Operation(
            summary = "공개 포트폴리오 단건 조회",
            description = "공개 프로필에 노출하도록 선택한 포트폴리오 항목 하나를 조회합니다. 공개 목록 조회와 같은 조건을 적용하며, "
                    + "차단 관계·비공개 프로필·비활성 회원·숨긴 항목·없는 항목은 모두 404입니다."
    )
    @SecurityRequirement(name = "JWT")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "조회 성공", content = @Content(mediaType = "application/json", schema = @Schema(implementation = PortfolioItemDto.class), examples = @ExampleObject(value = SwaggerExamples.PORTFOLIO_ITEM))),
            @ApiResponse(responseCode = "400", description = "userId 또는 portfolioItemId 형식 오류", content = @Content(mediaType = "application/json", schema = @Schema(implementation = ResultDto.class))),
            @ApiResponse(responseCode = "401", description = "인증 실패 또는 토큰 누락", content = @Content(mediaType = "application/json", schema = @Schema(implementation = ResultDto.class))),
            @ApiResponse(responseCode = "404", description = "공개 프로필 또는 공개 포트폴리오 항목을 찾을 수 없음", content = @Content(mediaType = "application/json", schema = @Schema(implementation = ResultDto.class))),
            @ApiResponse(responseCode = "500", description = "서버 내부 오류", content = @Content(mediaType = "application/json", schema = @Schema(implementation = ResultDto.class)))
    })
    public ResponseEntity<PortfolioItemDto> getPublicPortfolioItem(
            @PathVariable Long userId, @PathVariable Long portfolioItemId, Authentication authentication
    ) {
        return ResponseEntity.ok(userProfileService.getPublicPortfolioItem(
                Long.valueOf(authentication.getName()), userId, portfolioItemId
        ));
    }
}
