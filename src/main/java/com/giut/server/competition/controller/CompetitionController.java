package com.giut.server.competition.controller;

import com.giut.server.global.dto.ResultDto;
import com.giut.server.global.dto.ScrapPageRequest;
import com.giut.server.global.swagger.SwaggerExamples;
import com.giut.server.competition.dto.request.CompetitionSearchRequest;
import com.giut.server.competition.dto.request.CompetitionPageRequest;
import com.giut.server.competition.dto.request.RecommendedCompetitionRequest;
import com.giut.server.competition.dto.response.CompetitionScrapResponse;
import com.giut.server.competition.dto.response.PublicCompetitionDetailResponse;
import com.giut.server.competition.dto.response.PublicCompetitionListResponse;
import com.giut.server.competition.dto.response.PublicCompetitionResponse;
import com.giut.server.competition.service.CompetitionRecommendationService;
import com.giut.server.competition.service.CompetitionService;
import com.giut.server.competition.service.CompetitionTop5Cache;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.ArraySchema;
import io.swagger.v3.oas.annotations.media.ExampleObject;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springdoc.core.annotations.ParameterObject;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "Competition", description = "공개 공모전 조회")
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/competitions")
public class CompetitionController {

    private final CompetitionService competitionService;
    private final CompetitionTop5Cache top5Cache;
    private final CompetitionRecommendationService competitionRecommendationService;

    @GetMapping
    @Operation(
            summary = "전체 공모전 조회",
            description = "마감 일시가 없거나 현재보다 미래인 PUBLISHED 공모전을 페이지 단위로 조회합니다. 마감된 공모전은 제외합니다. CLOSED 필터 결과는 현재 비어 있습니다. 관리자와 일반 사용자에게 동일하게 적용하며 DRAFT, REJECTED, ARCHIVED는 제외합니다. 관리자는 DRAFT를 관리자 공모전 목록에서 확인합니다. verified는 게시 상태와 무관하게 AUTO_VERIFIED 또는 MANUALLY_VERIFIED일 때만 true입니다. 키워드, 카테고리, 모집 상태, 신청 기간(from, to), 참가 형태(participation)는 모두 선택 필터이며 함께 보내면 AND 조건으로 적용됩니다. from과 to를 함께 보내면 신청 기간이 그 기간과 하루라도 겹치는 공모전만 조회합니다. teamCount는 RECRUITING 상태의 팀만 집계하며, 공모전 마감일과 무관합니다. sort로 정렬을 고릅니다: DEADLINE(마감 임박 순, 마감 일시가 없는 공모전은 맨 뒤), LATEST(최근 등록 순, 기본), VIEWS(조회수 순), SCRAPS(스크랩 순). 동률이면 최근 등록 순입니다."
    )
    @SecurityRequirement(name = "JWT")
    @ApiResponses({
            @ApiResponse(
                    responseCode = "200",
                    description = "공모전 목록 조회 성공",
                    content = @Content(
                            mediaType = "application/json",
                            schema = @Schema(implementation = PublicCompetitionListResponse.class),
                            examples = @ExampleObject(value = SwaggerExamples.COMPETITION_PAGE)
                    )
            ),
            @ApiResponse(responseCode = "400", description = "page, size 또는 필터 값 오류, from이 to보다 늦은 경우", content = @Content(mediaType = "application/json", schema = @Schema(implementation = ResultDto.class), examples = @ExampleObject(value = "{\"success\":false,\"message\":\"size는 20 이하여야 합니다.\",\"code\":400}"))),
            @ApiResponse(responseCode = "401", description = "인증 실패 또는 토큰 누락"),
            @ApiResponse(responseCode = "500", description = "서버 내부 오류")
    })
    public ResponseEntity<PublicCompetitionListResponse> getCompetitions(
            @Valid @ParameterObject @ModelAttribute CompetitionSearchRequest request,
            org.springframework.security.core.Authentication authentication
    ) {
        return ResponseEntity.ok(competitionService.getCompetitions(Long.valueOf(authentication.getName()), request));
    }

    @GetMapping("/scraps/me")
    @Operation(summary = "내가 스크랩한 공모전 목록", description = "로그인한 사용자가 스크랩한 게시 공모전을 최근 스크랩 순으로 조회합니다. 모집이 끝난 공모전도 포함하고, 게시 취소된 공모전은 제외합니다. page는 0부터, size는 기본 10·최대 20입니다.")
    @SecurityRequirement(name = "JWT")
    @ApiResponse(responseCode = "200", description = "내 공모전 스크랩 목록 조회 성공")
    public ResponseEntity<PublicCompetitionListResponse> getMyScrappedCompetitions(
            Authentication authentication, @Valid @ParameterObject @ModelAttribute ScrapPageRequest request) {
        return ResponseEntity.ok(competitionService.getMyScrappedCompetitions(
                Long.valueOf(authentication.getName()), request));
    }

    @GetMapping("/top5")
    @Operation(summary = "인기 공모전 Top 5 조회", description = "마감 일시가 없거나 현재보다 미래인 게시 공모전 중 0.3 × LOG(1 + 조회수) + 0.7 × LOG(1 + 스크랩 수) 점수가 높은 상위 5개를 조회합니다. 인기 순위 후보 10개를 10분 간격으로 갱신하고 요청 시 마감 또는 게시 취소된 항목을 제외한 상위 5개를 반환합니다. 유효한 후보가 5개보다 적으면 다음 갱신 전까지 5개 미만일 수 있습니다. scrapped와 scrapCount는 요청 시점에 조회하며, 순위는 다음 캐시 갱신 때 바뀝니다. 점수가 같으면 조회수가 높은 공모전을 우선합니다. verified는 AUTO_VERIFIED 또는 MANUALLY_VERIFIED일 때만 true입니다.")
    @SecurityRequirement(name = "JWT")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "인기 공모전 조회 성공", content = @Content(mediaType = "application/json", array = @ArraySchema(schema = @Schema(implementation = PublicCompetitionResponse.class)), examples = @ExampleObject(value = SwaggerExamples.COMPETITION_LIST))),
            @ApiResponse(responseCode = "401", description = "인증 실패 또는 토큰 누락"),
            @ApiResponse(responseCode = "500", description = "서버 내부 오류")
    })
    public ResponseEntity<java.util.List<PublicCompetitionResponse>> getTop5Competitions(
            org.springframework.security.core.Authentication authentication) {
        return ResponseEntity.ok(top5Cache.getPublishedTop5(Long.valueOf(authentication.getName())));
    }

    @GetMapping("/closing-soon")
    @Operation(summary = "마감 임박 공모전 조회", description = "현재 모집 중이며 마감 시각이 조회 시점부터 7일 이내인 게시 공모전을 페이지 단위로 마감 임박 순, 같은 시각이면 ID 내림차순으로 조회합니다. page는 0부터 시작하며 size는 기본 10, 최대 20입니다. 선택한 category는 페이지를 나누기 전에 적용됩니다. verified는 AUTO_VERIFIED 또는 MANUALLY_VERIFIED일 때만 true입니다.")
    @SecurityRequirement(name = "JWT")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "마감 임박 공모전 조회 성공", content = @Content(mediaType = "application/json", schema = @Schema(implementation = PublicCompetitionListResponse.class), examples = @ExampleObject(value = SwaggerExamples.COMPETITION_PAGE))),
            @ApiResponse(responseCode = "400", description = "page 또는 size 오류"),
            @ApiResponse(responseCode = "401", description = "인증 실패 또는 토큰 누락"),
            @ApiResponse(responseCode = "500", description = "서버 내부 오류")
    })
    public ResponseEntity<PublicCompetitionListResponse> getClosingSoonCompetitions(
            @Valid @ParameterObject @ModelAttribute CompetitionPageRequest request,
            org.springframework.security.core.Authentication authentication) {
        return ResponseEntity.ok(competitionService.getClosingSoonCompetitions(
                Long.valueOf(authentication.getName()), request));
    }

    @GetMapping("/recommended")
    @Operation(summary = "추천 공모전 조회", description = "내가 고른 관심 분야의 게시 공모전을 조회수 순, 조회수가 같으면 최근 등록 순으로 조회합니다. 고른 관심 분야가 없거나 프로필이 없으면 전체 공모전에서 조회합니다. 마감된 공모전은 제외합니다. 고른 관심 분야에 공모전이 적어도 다른 분야로 채우지 않습니다. page는 0부터 시작하며 size는 기본 10, 최대 20입니다. 관심 분야는 PUT /api/users/me/interests로 저장합니다.")
    @SecurityRequirement(name = "JWT")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "추천 공모전 조회 성공", content = @Content(mediaType = "application/json", schema = @Schema(implementation = PublicCompetitionListResponse.class), examples = @ExampleObject(value = SwaggerExamples.COMPETITION_PAGE))),
            @ApiResponse(responseCode = "400", description = "page 또는 size 오류"),
            @ApiResponse(responseCode = "401", description = "인증 실패 또는 토큰 누락"),
            @ApiResponse(responseCode = "500", description = "서버 내부 오류")
    })
    public ResponseEntity<PublicCompetitionListResponse> getRecommendedCompetitions(
            @Valid @ParameterObject @ModelAttribute RecommendedCompetitionRequest request,
            org.springframework.security.core.Authentication authentication) {
        return ResponseEntity.ok(competitionRecommendationService.getRecommendedCompetitions(
                Long.valueOf(authentication.getName()), request));
    }

    @GetMapping("/{competitionId}")
    @Operation(summary = "공모전 상세 조회", description = "게시된 공모전의 상세 정보, URL과 모집 중인 팀 정보를 조회합니다. verified는 게시 상태와 무관하게 AUTO_VERIFIED 또는 MANUALLY_VERIFIED일 때만 true입니다. teams에는 RECRUITING 상태의 팀만 포함됩니다. teamCount는 상태와 무관한 전체 팀 수이고, recruitingTeamCount는 teams 목록과 같은 RECRUITING 팀 수로 서로 다를 수 있습니다. 팀 조회와 집계는 공모전 마감일과 무관합니다. 조회수는 이 요청마다 1 증가합니다.")
    @SecurityRequirement(name = "JWT")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "공모전 상세 조회 성공", content = @Content(mediaType = "application/json", schema = @Schema(implementation = PublicCompetitionDetailResponse.class), examples = @ExampleObject(value = SwaggerExamples.COMPETITION_DETAIL))),
            @ApiResponse(responseCode = "401", description = "인증 실패 또는 토큰 누락"),
            @ApiResponse(responseCode = "404", description = "공개된 공모전을 찾을 수 없음"),
            @ApiResponse(responseCode = "500", description = "서버 내부 오류")
    })
    public ResponseEntity<PublicCompetitionDetailResponse> getCompetition(
            @PathVariable Long competitionId,
            org.springframework.security.core.Authentication authentication
    ) {
        return ResponseEntity.ok(competitionService.getPublishedCompetition(
                Long.valueOf(authentication.getName()),
                competitionId
        ));
    }

    @PostMapping("/{competitionId}/scrap")
    @Operation(summary = "공모전 스크랩 추가", description = "현재 사용자의 공모전 스크랩에 추가합니다. 이미 스크랩한 경우에도 성공으로 처리합니다.")
    @SecurityRequirement(name = "JWT")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "스크랩 추가 성공", content = @Content(mediaType = "application/json", schema = @Schema(implementation = CompetitionScrapResponse.class))),
            @ApiResponse(responseCode = "401", description = "인증 실패 또는 토큰 누락"),
            @ApiResponse(responseCode = "404", description = "공개된 공모전을 찾을 수 없음"),
            @ApiResponse(responseCode = "500", description = "서버 내부 오류")
    })
    public ResponseEntity<CompetitionScrapResponse> scrapCompetition(
            @PathVariable Long competitionId,
            org.springframework.security.core.Authentication authentication
    ) {
        return ResponseEntity.ok(competitionService.scrapCompetition(
                Long.valueOf(authentication.getName()),
                competitionId
        ));
    }

    @DeleteMapping("/{competitionId}/scrap")
    @Operation(summary = "공모전 스크랩 삭제", description = "현재 사용자의 공모전 스크랩에서 삭제합니다. 스크랩하지 않은 경우에도 성공으로 처리합니다.")
    @SecurityRequirement(name = "JWT")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "스크랩 삭제 성공", content = @Content(mediaType = "application/json", schema = @Schema(implementation = CompetitionScrapResponse.class))),
            @ApiResponse(responseCode = "401", description = "인증 실패 또는 토큰 누락"),
            @ApiResponse(responseCode = "404", description = "공개된 공모전을 찾을 수 없음"),
            @ApiResponse(responseCode = "500", description = "서버 내부 오류")
    })
    public ResponseEntity<CompetitionScrapResponse> removeCompetitionScrap(
            @PathVariable Long competitionId,
            org.springframework.security.core.Authentication authentication
    ) {
        return ResponseEntity.ok(competitionService.removeCompetitionScrap(
                Long.valueOf(authentication.getName()),
                competitionId
        ));
    }
}
