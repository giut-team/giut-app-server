package com.giut.server.user.controller;

import com.giut.server.team.service.TeamJoinService;
import com.giut.server.user.dto.response.BlockedUserListResponse;
import com.giut.server.user.dto.response.UserBlockResponse;
import com.giut.server.user.service.UserBlockService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Positive;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

@RestController
@RequiredArgsConstructor
@Validated
@Tag(name = "User Block", description = "사용자 차단. 프로필·추천·1:1 채팅과 팀장과의 팀 지원·초대에 적용됩니다.")
@SecurityRequirement(name = "JWT")
@RequestMapping("/api/users")
public class UserBlockController {
    private final UserBlockService service;
    private final TeamJoinService teamJoinService;

    @PostMapping("/{userId}/block")
    @Operation(summary = "사용자 차단", description = "서로의 공개 프로필·추천 접근과 팀장과의 팀 지원·초대를 제한합니다. 둘 중 한 명이 팀장인 팀에서 서로에게 보낸 대기 중인 지원·초대는 취소되며, 차단을 해제해도 돌아오지 않습니다. 본인 차단은 불가하며 중복 요청은 안전합니다. 기존 추천·메시지와 이미 합류한 팀은 그대로입니다. 공유 카드도 로그인한 사용자 기준으로 차단을 적용해 404를 반환합니다.")
    public ResponseEntity<UserBlockResponse> block(Authentication authentication, @PathVariable @Positive Long userId) {
        return response(teamJoinService.block(currentUserId(authentication), userId));
    }

    @DeleteMapping("/{userId}/block")
    @Operation(summary = "내가 한 사용자 차단 해제", description = "내 차단만 해제합니다. 상대방도 나를 차단했다면 제한은 유지됩니다.")
    public ResponseEntity<UserBlockResponse> unblock(Authentication authentication, @PathVariable @Positive Long userId) {
        return response(service.unblock(currentUserId(authentication), userId));
    }

    @GetMapping("/{userId}/block")
    @Operation(summary = "내 차단 여부 조회", description = "내가 이 사용자를 차단했는지만 반환하며 상대의 차단 여부는 노출하지 않습니다.")
    public ResponseEntity<UserBlockResponse> status(Authentication authentication, @PathVariable @Positive Long userId) {
        return response(service.getStatus(currentUserId(authentication), userId));
    }

    @GetMapping("/me/blocks")
    @Operation(summary = "내가 차단한 사용자 목록", description = "page는 0부터, 페이지당 20명. 최근 차단순으로 조회합니다.")
    public ResponseEntity<BlockedUserListResponse> list(Authentication authentication, @RequestParam(defaultValue = "0") @Min(0) int page) {
        return response(service.getBlockedUsers(currentUserId(authentication), page));
    }

    private Long currentUserId(Authentication authentication) { return Long.valueOf(authentication.getName()); }
    // 차단 여부·목록은 사용자별 민감 정보라 중간 캐시·브라우저 캐시에 남지 않게 매번 no-store.
    private <T> ResponseEntity<T> response(T body) { return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body); }
}
