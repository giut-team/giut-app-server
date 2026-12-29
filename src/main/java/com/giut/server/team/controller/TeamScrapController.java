package com.giut.server.team.controller;

import com.giut.server.team.dto.response.TeamScrapResponse;
import com.giut.server.team.dto.response.TeamPageResponse;
import com.giut.server.team.service.TeamService;
import com.giut.server.global.dto.ScrapPageRequest;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.validation.Valid;
import org.springdoc.core.annotations.ParameterObject;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import com.giut.server.team.service.TeamScrapService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "Team", description = "팀 생성 및 관리")
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/teams")
public class TeamScrapController {

    private final TeamScrapService teamScrapService;
    private final TeamService teamService;

    @GetMapping("/scraps/me")
    @Operation(summary = "내가 스크랩한 팀 목록", description = "로그인한 사용자가 스크랩한 팀을 최근 스크랩 순으로 조회합니다. 모집 마감된 팀은 포함하고 삭제된 팀과 삭제된 공모전의 팀은 제외합니다. page는 0부터, size는 기본 10·최대 20입니다.")
    @SecurityRequirement(name = "JWT")
    @ApiResponse(responseCode = "200", description = "내 팀 스크랩 목록 조회 성공")
    public ResponseEntity<TeamPageResponse> getMyScrappedTeams(
            Authentication authentication, @Valid @ParameterObject @ModelAttribute ScrapPageRequest request) {
        return ResponseEntity.ok(teamService.getMyScrappedTeams(Long.valueOf(authentication.getName()), request));
    }

    @PostMapping("/{teamId}/scrap")
    @Operation(summary = "팀 스크랩 추가", description = "팀을 내 스크랩에 저장합니다.")
    @SecurityRequirement(name = "JWT")
    @ApiResponse(responseCode = "404", description = "팀을 찾을 수 없거나 삭제된 팀 또는 삭제된 공모전의 팀")
    public ResponseEntity<TeamScrapResponse> scrap(
            Authentication authentication,
            @PathVariable Long teamId
    ) {
        return ResponseEntity.ok(teamScrapService.scrap(Long.valueOf(authentication.getName()), teamId));
    }

    @DeleteMapping("/{teamId}/scrap")
    @Operation(summary = "팀 스크랩 삭제", description = "팀을 내 스크랩에서 제거합니다.")
    @SecurityRequirement(name = "JWT")
    public ResponseEntity<TeamScrapResponse> removeScrap(
            Authentication authentication,
            @PathVariable Long teamId
    ) {
        return ResponseEntity.ok(teamScrapService.removeScrap(Long.valueOf(authentication.getName()), teamId));
    }
}
