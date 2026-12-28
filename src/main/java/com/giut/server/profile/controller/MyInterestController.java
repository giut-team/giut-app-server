package com.giut.server.profile.controller;

import com.giut.server.profile.dto.response.MyInterestsResponse;
import com.giut.server.profile.service.UserProfileService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "My Interests", description = "내 관심 분야 조회")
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
}
