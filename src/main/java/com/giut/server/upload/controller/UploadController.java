package com.giut.server.upload.controller;

import com.giut.server.upload.dto.request.PresignedUrlRequest;
import com.giut.server.upload.dto.response.PresignedUrlResponse;
import com.giut.server.upload.service.UploadService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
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
    @Operation(summary = "이미지 업로드 URL 발급", description = "사진마다 한 번씩 호출합니다. 받은 uploadUrl에 같은 Content-Type과 크기의 파일을 PUT으로 올린 뒤, imageUrl을 프로필이나 포트폴리오 저장 API에 넣습니다. S3에 올릴 때는 기웃 API에 쓰는 Authorization 헤더를 넣지 않습니다.")
    @SecurityRequirement(name = "JWT")
    @ApiResponse(responseCode = "200", description = "발급 성공")
    @ApiResponse(responseCode = "503", description = "이미지 업로드 미설정")
    public ResponseEntity<PresignedUrlResponse> createPresignedUrl(@Valid @RequestBody PresignedUrlRequest request) {
        return ResponseEntity.ok(uploadService.createPresignedUrl(request));
    }
}
