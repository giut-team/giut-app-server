package com.giut.server.notification.controller;

import com.giut.server.notification.service.SystemNotificationService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/admin/notifications")
@SecurityRequirement(name = "JWT")
public class AdminNotificationController {
    private final SystemNotificationService notifications;

    @PostMapping
    @Operation(summary = "관리자 공지 알림 발송", description = "지정한 활성 사용자에게 공지를 보냅니다. 같은 requestId와 사용자 조합은 한 번만 생성합니다.")
    public Map<String, Integer> send(@Valid @RequestBody SystemNotificationRequest request) {
        return Map.of("createdCount", notifications.send(request.userIds(), request.title(), request.body(),
                request.actionPath(), request.requestId()));
    }

    public record SystemNotificationRequest(
            @NotEmpty @Size(max = 500) List<@NotNull @Positive Long> userIds,
            @NotBlank @Size(max = 120) String title,
            @NotBlank @Size(max = 1000) String body,
            @Size(max = 500) @Pattern(regexp = "^/(?!/).*") String actionPath,
            @NotBlank @Size(max = 100) @Pattern(regexp = "^[A-Za-z0-9._-]+$") String requestId
    ) {}
}
