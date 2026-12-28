package com.giut.server.profile.controller;

import com.giut.server.global.dto.ResultDto;
import com.giut.server.profile.dto.request.UpdateMyInterestsRequest;
import com.giut.server.profile.dto.response.MyInterestsResponse;
import com.giut.server.profile.entity.UserProfile;
import com.giut.server.profile.service.UserProfileService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "My Interests", description = "내 관심 분야 조회와 저장")
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/users/me/interests")
public class MyInterestController {

    private final UserProfileService userProfileService;

    @GetMapping
    @Operation(summary = "내 관심 분야 조회", description = "관심 분야 선택지, 내가 고른 관심 분야, 고를 수 있는 최대 개수를 조회합니다. 프로필의 관심 분야와 같은 값입니다.")
    @SecurityRequirement(name = "JWT")
    @ApiResponse(responseCode = "200", description = "조회 성공")
    public MyInterestsResponse getMyInterests(Authentication authentication) {
        return userProfileService.getMyInterests(Long.valueOf(authentication.getName()));
    }

    @PutMapping
    @Operation(summary = "내 관심 분야 저장", description = "관심 분야만 보낸 목록으로 바꿉니다. 0개부터 최대 " + UserProfile.MAX_INTERESTS + "개까지 고를 수 있습니다. 최대 개수는 바뀔 수 있으므로 조회 응답의 maxCount를 씁니다. 기술 스택과 역할은 바꾸지 않습니다.")
    @SecurityRequirement(name = "JWT")
    @ApiResponse(responseCode = "200", description = "저장 성공")
    @ApiResponse(responseCode = "400", description = "최대 개수 초과, 중복 또는 없는 관심 분야", content = @Content(mediaType = "application/json", schema = @Schema(implementation = ResultDto.class)))
    @ApiResponse(responseCode = "404", description = "프로필을 등록하지 않음", content = @Content(mediaType = "application/json", schema = @Schema(implementation = ResultDto.class)))
    public MyInterestsResponse updateMyInterests(
            Authentication authentication,
            @Valid @RequestBody UpdateMyInterestsRequest request
    ) {
        return userProfileService.updateMyInterests(
                Long.valueOf(authentication.getName()), request.interestTagIds());
    }
}
