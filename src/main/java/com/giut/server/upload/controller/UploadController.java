package com.giut.server.upload.controller;

import com.giut.server.upload.dto.request.PresignedUrlRequest;
import com.giut.server.upload.dto.response.PresignedUrlResponse;
import com.giut.server.upload.service.UploadService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.headers.Header;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "Upload", description = "이미지 업로드")
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/uploads")
public class UploadController {

    private final UploadService uploadService;

    @PostMapping("/presigned-url")
    @Operation(summary = "이미지 업로드 URL 발급", description = "사진마다 한 번씩 호출합니다. 회원마다 첫 발급부터 24시간 동안 30번까지 받을 수 있고, 프로필과 포트폴리오를 합산합니다. 사진을 올리지 않아도 발급한 횟수로 셉니다. 받은 uploadUrl에 같은 Content-Type과 크기의 파일을 PUT으로 올린 뒤, imageUrl을 프로필이나 포트폴리오 저장 API에 넣습니다. S3에 올릴 때는 기웃 API에 쓰는 Authorization 헤더를 넣지 않습니다.")
    @SecurityRequirement(name = "JWT")
    @ApiResponse(responseCode = "200", description = "발급 성공")
    @ApiResponse(responseCode = "429", description = "24시간 발급 횟수 초과: Retry-After 초 후 재요청 가능",
            headers = @Header(name = "Retry-After", description = "다시 발급받을 수 있을 때까지 남은 초", schema = @Schema(type = "integer", example = "86400")))
    @ApiResponse(responseCode = "503", description = "이미지 업로드 미설정")
    public ResponseEntity<PresignedUrlResponse> createPresignedUrl(
            Authentication authentication,
            @Valid @RequestBody PresignedUrlRequest request
    ) {
        Long memberId = Long.valueOf(authentication.getName());
        return ResponseEntity.ok(uploadService.createPresignedUrl(memberId, request));
    }
}
