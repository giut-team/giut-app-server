package com.giut.server.team.controller;

import com.giut.server.global.dto.ResultDto;
import com.giut.server.team.dto.request.*;
import com.giut.server.team.dto.response.ApproveTeamApplicationResponse;
import com.giut.server.team.dto.response.CreateTeamResponse;
import com.giut.server.team.dto.response.TeamApplicationListResponse;
import com.giut.server.team.dto.response.TeamApplicationResponse;
import com.giut.server.team.dto.response.TeamDetailResponse;
import com.giut.server.team.dto.response.TeamMemberListResponse;
import com.giut.server.team.dto.response.TeamRecruitmentListResponse;
import com.giut.server.team.dto.response.MyTeamApplicationListResponse;
import com.giut.server.team.dto.response.MyTeamApplicationPageResponse;
import com.giut.server.team.entity.TeamApplication;
import java.time.Instant;
import com.giut.server.team.dto.response.MyTeamListResponse;
import com.giut.server.team.dto.response.TeamPageResponse;
import com.giut.server.team.service.TeamService;
import com.giut.server.team.service.TeamJoinService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.ExampleObject;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "Team", description = "팀 생성 및 관리")
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/teams")
public class TeamController {

    private final TeamService teamService;
    private final TeamJoinService teamJoinService;

    @GetMapping
    @Operation(summary = "공모전별 모집 중인 팀 목록 조회", description = "공모전 ID로 모집 중인 팀을 최신순으로 조회합니다. 삭제된 공모전의 팀은 제외하며 현재 사용자의 북마크 여부를 포함합니다.")
    @SecurityRequirement(name = "JWT")
    @ApiResponse(responseCode = "200", description = "팀 목록 조회 성공")
    public ResponseEntity<TeamPageResponse> getRecruitingTeams(
            Authentication authentication,
            @RequestParam Long competitionId,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "10") int size
    ) {
        Long userId = Long.valueOf(authentication.getName());
        return ResponseEntity.ok(teamService.getRecruitingTeams(userId, competitionId, page, size));
    }

    @GetMapping("/me")
    @Operation(
            summary = "내 소속 팀 목록 조회",
            description = "내 소속 팀과 공모전 이름을 조회합니다. 팀장인 팀의 pendingApplicationCount는 활성 사용자가 제출한 미처리 지원서 수입니다."
    )
    @SecurityRequirement(name = "JWT")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "내 소속 팀 목록 조회 성공"),
            @ApiResponse(responseCode = "401", description = "인증 실패 또는 토큰 누락")
    })
    public ResponseEntity<MyTeamListResponse> getMyTeams(Authentication authentication) {
        Long userId = Long.valueOf(authentication.getName());
        return ResponseEntity.ok(teamService.getMyTeams(userId));
    }

    @GetMapping("/applications/me")
    @Operation(summary = "내 팀 참가 신청 조회",
            description = "내가 제출한 지원서, 처리 상태, 주간 투자 가능 시간, 회의 가능 시간대와 팀 요약을 최신순으로 조회합니다. 받은 합류 제안은 GET /api/teams/invitations/me에서 조회합니다.")
    @SecurityRequirement(name = "JWT")
    @ApiResponse(responseCode = "200", description = "내 신청 목록 조회 성공")
    public ResponseEntity<MyTeamApplicationListResponse> getMyApplications(Authentication authentication) {
        Long userId = Long.valueOf(authentication.getName());
        return ResponseEntity.ok(teamService.getMyApplications(userId));
    }

    @GetMapping("/invitations/me")
    @Operation(summary = "내가 받은 팀 합류 제안 조회", description = "나에게 온 팀 합류 제안과 처리 상태를 최신순으로 조회합니다.")
    @SecurityRequirement(name = "JWT")
    @ApiResponse(responseCode = "200", description = "받은 합류 제안 조회 성공")
    @ApiResponse(responseCode = "401", description = "인증 실패 또는 토큰 누락")
    public ResponseEntity<MyTeamApplicationListResponse> getMyInvitations(Authentication authentication) {
        Long userId = Long.valueOf(authentication.getName());
        return ResponseEntity.ok(teamService.getMyInvitations(userId));
    }

    @GetMapping("/applications/me/page")
    @Operation(summary = "내 팀 지원 이력 페이지 조회",
            description = "최신순 조회. 다음 페이지는 응답의 nextCursorAt과 nextCursorId를 함께 전달합니다. size는 1~100이며 기본값은 20입니다.")
    @SecurityRequirement(name = "JWT")
    public ResponseEntity<MyTeamApplicationPageResponse> getMyApplicationsPage(
            Authentication authentication, @RequestParam(defaultValue = "20") int size,
            @RequestParam(required = false) Instant cursorAt, @RequestParam(required = false) Long cursorId) {
        return ResponseEntity.ok(teamService.getMyApplicationPage(
                Long.valueOf(authentication.getName()), TeamApplication.Type.APPLICATION, size, cursorAt, cursorId));
    }

    @GetMapping("/invitations/me/page")
    @Operation(summary = "받은 팀 합류 제안 이력 페이지 조회",
            description = "최신순 조회. 다음 페이지는 응답의 nextCursorAt과 nextCursorId를 함께 전달합니다. size는 1~100이며 기본값은 20입니다.")
    @SecurityRequirement(name = "JWT")
    public ResponseEntity<MyTeamApplicationPageResponse> getMyInvitationsPage(
            Authentication authentication, @RequestParam(defaultValue = "20") int size,
            @RequestParam(required = false) Instant cursorAt, @RequestParam(required = false) Long cursorId) {
        return ResponseEntity.ok(teamService.getMyApplicationPage(
                Long.valueOf(authentication.getName()), TeamApplication.Type.INVITATION, size, cursorAt, cursorId));
    }

    @PostMapping
    @Operation(
            summary = "팀 생성",
            description = "대회에 참여할 팀을 생성합니다. 새 화면에서는 leaderRoleCode가 필수이며, 온라인은 협업 도구, 오프라인은 회의 장소, 혼합은 둘 다 필요합니다. 두 신규 필드 없이 회의 장소를 보내는 기존 클라이언트 요청도 지원합니다. 팀장은 팀원으로 자동 등록되며, 같은 공모전에 모집 중인 팀을 동시에 두 개 이상 만들 수 없습니다. 공모전 모집 마감 시각과 같거나 지난 뒤에는 새 팀을 만들 수 없습니다."
    )
    @SecurityRequirement(name = "JWT")
    @ApiResponses({
            @ApiResponse(
                    responseCode = "201",
                    description = "팀 생성 성공",
                    content = @Content(
                            mediaType = "application/json",
                            schema = @Schema(implementation = CreateTeamResponse.class),
                            examples = @ExampleObject(value = "{\"teamId\":1,\"competitionId\":1,\"leaderUserId\":12,\"leaderRoleCode\":\"BACKEND_DEVELOPER\",\"collaborationTools\":[\"DISCORD\"],\"name\":\"기웃 백엔드팀\",\"status\":\"RECRUITING\",\"createdAt\":\"2026-09-08T10:30:00Z\",\"applicationQuestions\":[{\"questionId\":1,\"question\":\"이 팀에 지원한 이유를 알려주세요.\",\"required\":true,\"displayOrder\":1}]}")
                    )
            ),
            @ApiResponse(
                    responseCode = "400",
                    description = "유효하지 않은 요청값",
                    content = @Content(mediaType = "application/json", schema = @Schema(implementation = ResultDto.class), examples = @ExampleObject(value = "{\"success\":false,\"message\":\"팀 이름은 필수입니다.\",\"code\":400}"))
            ),
            @ApiResponse(
                    responseCode = "401",
                    description = "인증 실패 또는 토큰 누락",
                    content = @Content(mediaType = "application/json", schema = @Schema(implementation = ResultDto.class), examples = @ExampleObject(value = "{\"success\":false,\"message\":\"인증이 필요합니다.\",\"code\":401}"))
            ),
            @ApiResponse(
                    responseCode = "404",
                    description = "팀장 또는 대회를 찾을 수 없음",
                    content = @Content(mediaType = "application/json", schema = @Schema(implementation = ResultDto.class), examples = @ExampleObject(value = "{\"success\":false,\"message\":\"Resource not Found : 대회를 찾을 수 없습니다.\",\"code\":404}"))
            ),
            @ApiResponse(
                    responseCode = "409",
                    description = "공모전 모집이 마감됐거나 같은 공모전에 이미 모집 중인 팀이 있음",
                    content = @Content(
                            mediaType = "application/json",
                            schema = @Schema(implementation = ResultDto.class),
                            examples = {
                                    @ExampleObject(
                                            name = "competitionClosed",
                                            summary = "공모전 모집 마감",
                                            value = "{\"success\":false,\"message\":\"모집이 마감된 공모전에는 팀을 생성할 수 없습니다.\",\"code\":409}"
                                    ),
                                    @ExampleObject(
                                            name = "duplicateRecruitingTeam",
                                            summary = "동일 공모전의 모집 중인 팀 중복",
                                            value = "{\"success\":false,\"message\":\"이 공모전에 이미 모집 중인 팀이 있습니다.\",\"code\":409}"
                                    )
                            }
                    )
            ),
            @ApiResponse(
                    responseCode = "500",
                    description = "서버 내부 오류",
                    content = @Content(mediaType = "application/json", schema = @Schema(implementation = ResultDto.class), examples = @ExampleObject(value = "{\"success\":false,\"message\":\"Internal server error\",\"code\":500}"))
            )
    })
    public ResponseEntity<CreateTeamResponse> createTeam(
            Authentication authentication,
            @Valid @RequestBody CreateTeamRequest request
    ) {
        Long userId = Long.valueOf(authentication.getName());
        return ResponseEntity.status(HttpStatus.CREATED).body(teamService.createTeam(userId, request));
    }

    @PutMapping("/{teamId}")
    @Operation(
            summary = "팀 정보 수정",
            description = "팀장이 팀 이름, 소개, 활동 방식, 최대 팀원 수, 주간 회의 횟수, 협업 도구와 회의 장소를 수정합니다. leaderRoleCode를 보내면 팀장의 담당 분야도 변경합니다. 온라인은 협업 도구, 오프라인은 회의 장소, 혼합은 둘 다 필요합니다."
    )
    @SecurityRequirement(name = "JWT")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "팀 정보 수정 성공"),
            @ApiResponse(responseCode = "400", description = "유효하지 않은 요청값"),
            @ApiResponse(responseCode = "401", description = "인증 실패 또는 토큰 누락"),
            @ApiResponse(responseCode = "403", description = "팀장이 아닌 사용자의 수정 요청"),
            @ApiResponse(responseCode = "404", description = "팀을 찾을 수 없음"),
            @ApiResponse(responseCode = "409", description = "최대 팀원 수가 현재 팀원 수보다 작거나 활성 팀장 정보가 없음")
    })
    public ResponseEntity<TeamDetailResponse> updateTeam(
            Authentication authentication,
            @PathVariable Long teamId,
            @Valid @RequestBody UpdateTeamRequest request
    ) {
        Long userId = Long.valueOf(authentication.getName());
        return ResponseEntity.ok(teamService.updateTeam(userId, teamId, request));
    }

    @DeleteMapping("/{teamId}")
    @Operation(
            summary = "팀 삭제",
            description = "팀장이 팀을 삭제합니다. 팀은 ARCHIVED 상태로 보관되며 대기 중인 참가 신청은 취소됩니다."
    )
    @SecurityRequirement(name = "JWT")
    @ApiResponses({
            @ApiResponse(responseCode = "204", description = "팀 삭제 성공"),
            @ApiResponse(responseCode = "401", description = "인증 실패 또는 토큰 누락"),
            @ApiResponse(responseCode = "403", description = "팀장이 아닌 사용자의 삭제 요청"),
            @ApiResponse(responseCode = "409", description = "다른 팀원이 있는 참가 확정 팀은 삭제할 수 없음 또는 다른 요청과 겹침"),
            @ApiResponse(responseCode = "404", description = "팀을 찾을 수 없음")
    })
    public ResponseEntity<Void> deleteTeam(
            Authentication authentication,
            @PathVariable Long teamId
    ) {
        Long userId = Long.valueOf(authentication.getName());
        teamJoinService.deleteTeam(userId, teamId);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/{teamId}")
    @Operation(
            summary = "팀 상세 조회",
            description = "팀의 기본 정보, 팀장 담당 분야, 협업 도구, 현재 팀원 수, 모집 상태, 지원서 질문과 북마크 여부를 조회합니다."
    )
    @SecurityRequirement(name = "JWT")
    @ApiResponses({
            @ApiResponse(
                    responseCode = "200",
                    description = "팀 상세 조회 성공",
                    content = @Content(
                            mediaType = "application/json",
                            schema = @Schema(implementation = TeamDetailResponse.class),
                            examples = @ExampleObject(value = "{\"teamId\":1,\"competitionId\":1,\"leaderUserId\":12,\"leaderRoleCode\":\"BACKEND_DEVELOPER\",\"collaborationTools\":[\"DISCORD\"],\"name\":\"기웃 백엔드팀\",\"description\":\"서울시립대 학생 공모전 팀입니다.\",\"activityMode\":\"HYBRID\",\"maxMemberCount\":4,\"currentMemberCount\":2,\"status\":\"RECRUITING\",\"weeklyMeetingCount\":1,\"meetingPlace\":\"CAMPUS\",\"recruitments\":[{\"recruitmentId\":1,\"roleCode\":\"BACKEND_DEVELOPER\",\"requiredCount\":1,\"filledCount\":0}],\"createdAt\":\"2026-09-08T10:30:00Z\",\"participationConfirmedAt\":null,\"applicationQuestions\":[{\"questionId\":1,\"question\":\"이 팀에 지원한 이유를 알려주세요.\",\"required\":true,\"displayOrder\":1}],\"scrapped\":true}")
                    )
            ),
            @ApiResponse(responseCode = "401", description = "인증 실패 또는 토큰 누락"),
            @ApiResponse(responseCode = "404", description = "팀을 찾을 수 없음 또는 삭제된 공모전의 팀에 활성 팀원이 아닌 사용자가 접근")
    })
    public ResponseEntity<TeamDetailResponse> getTeamDetail(
            Authentication authentication,
            @PathVariable Long teamId
    ) {
        Long userId = Long.valueOf(authentication.getName());
        return ResponseEntity.ok(teamService.getTeamDetail(teamId, userId));
    }

    @GetMapping("/{teamId}/members")
    @Operation(
            summary = "팀원 목록 조회",
            description = "팀에 소속된 활성 팀원의 이름, 팀 내 권한, 담당 역할과 상위 포지션을 조회합니다. 기존 팀원은 담당 역할이 비어 있을 수 있습니다."
    )
    @SecurityRequirement(name = "JWT")
    @ApiResponses({
            @ApiResponse(
                    responseCode = "200",
                    description = "팀원 목록 조회 성공",
                    content = @Content(
                            mediaType = "application/json",
                            schema = @Schema(implementation = TeamMemberListResponse.class),
                            examples = @ExampleObject(value = "{\"teamId\":1,\"members\":[{\"teamMemberId\":1,\"userId\":12,\"nickname\":\"팀장\",\"role\":\"LEADER\",\"roleCode\":\"BACKEND_DEVELOPER\",\"roleName\":\"백엔드 개발자\",\"primaryRole\":\"DEVELOPMENT\",\"primaryRoleName\":\"개발\",\"status\":\"ACTIVE\",\"joinedAt\":\"2026-09-08T10:30:00Z\"}]}")
                    )
            ),
            @ApiResponse(responseCode = "401", description = "인증 실패 또는 토큰 누락"),
            @ApiResponse(responseCode = "404", description = "팀을 찾을 수 없음 또는 삭제된 공모전의 팀에 활성 팀원이 아닌 사용자가 접근")
    })
    public ResponseEntity<TeamMemberListResponse> getTeamMembers(
            Authentication authentication, @PathVariable Long teamId
    ) {
        return ResponseEntity.ok(teamService.getTeamMembers(teamId, Long.valueOf(authentication.getName())));
    }

    @GetMapping("/{teamId}/recruitments")
    @Operation(
            summary = "팀 모집 분야 목록 조회",
            description = "팀에서 모집 중인 분야와 분야별 필요 인원 및 현재 충원 인원을 조회합니다."
    )
    @SecurityRequirement(name = "JWT")
    @ApiResponses({
            @ApiResponse(
                    responseCode = "200",
                    description = "팀 모집 분야 목록 조회 성공",
                    content = @Content(
                            mediaType = "application/json",
                            schema = @Schema(implementation = TeamRecruitmentListResponse.class),
                            examples = @ExampleObject(value = "{\"teamId\":1,\"recruitments\":[{\"recruitmentId\":1,\"roleCode\":\"BACKEND_DEVELOPER\",\"requiredCount\":1,\"filledCount\":0},{\"recruitmentId\":2,\"roleCode\":\"FRONTEND_DEVELOPER\",\"requiredCount\":2,\"filledCount\":1}]}")
                    )
            ),
            @ApiResponse(responseCode = "401", description = "인증 실패 또는 토큰 누락"),
            @ApiResponse(responseCode = "404", description = "팀을 찾을 수 없음 또는 삭제된 공모전의 팀에 활성 팀원이 아닌 사용자가 접근")
    })
    public ResponseEntity<TeamRecruitmentListResponse> getTeamRecruitments(
            Authentication authentication, @PathVariable Long teamId
    ) {
        return ResponseEntity.ok(teamService.getTeamRecruitments(teamId, Long.valueOf(authentication.getName())));
    }

    @PostMapping("/{teamId}/applications")
    @Operation(
            summary = "팀 참가 신청",
            description = "지원 분야, 지원서 답변, 주간 투자 가능 시간과 선택한 회의 가능 시간대를 제출합니다. 이미 팀원인 사용자나 승인 대기 중인 신청이 있는 사용자는 신청할 수 없습니다. 지원이 거절되면 24시간 이후에 같은 팀에 다시 지원할 수 있습니다."
    )
    @SecurityRequirement(name = "JWT")
    @ApiResponses({
            @ApiResponse(
                    responseCode = "201",
                    description = "팀 참가 신청 성공",
                    content = @Content(
                            mediaType = "application/json",
                            schema = @Schema(implementation = TeamApplicationResponse.class),
                            examples = @ExampleObject(value = "{\"applicationId\":1,\"teamId\":1,\"userId\":15,\"roleCode\":\"BACKEND_DEVELOPER\",\"assignedRoleCode\":null,\"rejectionReason\":null,\"message\":\"백엔드 개발로 참여하고 싶습니다.\",\"status\":\"PENDING\",\"appliedAt\":\"2026-09-08T10:40:00Z\",\"decidedAt\":null,\"team\":null,\"applicantNickname\":null,\"weeklyAvailableHours\":20,\"meetingTimeSlots\":[\"MORNING\",\"EVENING\"],\"answers\":[{\"questionId\":1,\"question\":\"이 팀에 지원한 이유를 알려주세요.\",\"answer\":\"서울시 공공데이터를 다뤄본 경험이 있습니다.\",\"displayOrder\":1}]}")
                    )
            ),
            @ApiResponse(responseCode = "400", description = "잘못된 지원 분야, 답변 또는 시간 정보"),
            @ApiResponse(responseCode = "403", description = "팀장과 차단한 사이"),
            @ApiResponse(
                    responseCode = "409",
                    description = "모집 중이 아니거나 이미 참여/신청 중인 팀, 또는 지원이 거절된 지 24시간이 지나지 않음",
                    content = @Content(mediaType = "application/json", schema = @Schema(implementation = ResultDto.class), examples = @ExampleObject(value = "{\"success\":false,\"message\":\"이미 승인 대기 중인 참가 신청이 있습니다.\",\"code\":409}"))
            ),
            @ApiResponse(
                    responseCode = "401",
                    description = "인증 실패 또는 토큰 누락",
                    content = @Content(mediaType = "application/json", schema = @Schema(implementation = ResultDto.class), examples = @ExampleObject(value = "{\"success\":false,\"message\":\"인증이 필요합니다.\",\"code\":401}"))
            ),
            @ApiResponse(
                    responseCode = "404",
                    description = "신청자 또는 팀을 찾을 수 없거나 삭제된 공모전의 팀",
                    content = @Content(mediaType = "application/json", schema = @Schema(implementation = ResultDto.class), examples = @ExampleObject(value = "{\"success\":false,\"message\":\"Resource not Found : 팀을 찾을 수 없습니다.\",\"code\":404}"))
            )
    })
    public ResponseEntity<TeamApplicationResponse> applyTeam(
            Authentication authentication,
            @PathVariable Long teamId,
            @Valid @RequestBody ApplyTeamRequest request
    ) {
        Long userId = Long.valueOf(authentication.getName());
        return ResponseEntity.status(HttpStatus.CREATED).body(teamService.applyTeam(userId, teamId, request));
    }

    @GetMapping("/{teamId}/applications")
    @Operation(
            summary = "팀 참가 신청 목록 조회",
            description = "팀장이 활성 사용자의 승인 대기 지원서와 지원자 닉네임, 주간 투자 가능 시간, 회의 가능 시간대를 조회합니다. 팀장이 보낸 합류 제안은 제외합니다."
    )
    @SecurityRequirement(name = "JWT")
    @ApiResponses({
            @ApiResponse(
                    responseCode = "200",
                    description = "팀 참가 신청 목록 조회 성공",
                    content = @Content(
                            mediaType = "application/json",
                            schema = @Schema(implementation = TeamApplicationListResponse.class),
                            examples = @ExampleObject(value = "{\"teamId\":1,\"applications\":[{\"applicationId\":1,\"teamId\":1,\"userId\":15,\"applicantNickname\":\"김민재\",\"team\":null,\"roleCode\":\"BACKEND_DEVELOPER\",\"message\":\"백엔드 개발로 참여하고 싶습니다.\",\"status\":\"PENDING\",\"appliedAt\":\"2026-09-08T10:40:00Z\",\"decidedAt\":null,\"weeklyAvailableHours\":20,\"meetingTimeSlots\":[\"MORNING\",\"EVENING\"],\"answers\":[{\"questionId\":1,\"question\":\"이 팀에 지원한 이유를 알려주세요.\",\"answer\":\"서울시 공공데이터를 다뤄본 경험이 있습니다.\",\"displayOrder\":1}]}]}")
                    )
            ),
            @ApiResponse(
                    responseCode = "403",
                    description = "팀장이 아닌 사용자의 조회 요청",
                    content = @Content(mediaType = "application/json", schema = @Schema(implementation = ResultDto.class), examples = @ExampleObject(value = "{\"success\":false,\"message\":\"팀장만 팀을 관리할 수 있습니다.\",\"code\":403}"))
            ),
            @ApiResponse(
                    responseCode = "401",
                    description = "인증 실패 또는 토큰 누락",
                    content = @Content(mediaType = "application/json", schema = @Schema(implementation = ResultDto.class), examples = @ExampleObject(value = "{\"success\":false,\"message\":\"인증이 필요합니다.\",\"code\":401}"))
            ),
            @ApiResponse(
                    responseCode = "404",
                    description = "팀을 찾을 수 없음",
                    content = @Content(mediaType = "application/json", schema = @Schema(implementation = ResultDto.class), examples = @ExampleObject(value = "{\"success\":false,\"message\":\"Resource not Found : 팀을 찾을 수 없습니다.\",\"code\":404}"))
            )
    })
    public ResponseEntity<TeamApplicationListResponse> getPendingApplications(
            Authentication authentication,
            @PathVariable Long teamId
    ) {
        Long userId = Long.valueOf(authentication.getName());
        return ResponseEntity.ok(teamService.getPendingApplications(userId, teamId));
    }

    @DeleteMapping("/{teamId}/applications/{applicationId}")
    @Operation(summary = "팀 참가 신청 취소", description = "신청자가 자신의 승인 대기 중인 참가 신청을 취소합니다.")
    @SecurityRequirement(name = "JWT")
    @ApiResponse(responseCode = "204", description = "신청 취소 성공")
    @ApiResponse(responseCode = "409", description = "참가 신청이 아닌 합류 제안의 번호")
    public ResponseEntity<Void> cancelApplication(
            Authentication authentication,
            @PathVariable Long teamId,
            @PathVariable Long applicationId
    ) {
        Long userId = Long.valueOf(authentication.getName());
        teamService.cancelApplication(userId, teamId, applicationId);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/{teamId}/leader/{newLeaderUserId}")
    @Operation(summary = "팀장 위임", description = "참가 확정된 팀의 팀장이 활성 팀원에게 팀장 권한을 넘깁니다.")
    @SecurityRequirement(name = "JWT")
    @ApiResponse(responseCode = "204", description = "팀장 위임 성공")
    @ApiResponse(responseCode = "403", description = "팀장 권한 필요")
    @ApiResponse(responseCode = "404", description = "팀 또는 사용자를 찾을 수 없음")
    @ApiResponse(responseCode = "409", description = "참가 미확정 팀이거나 활성 팀장 또는 위임 대상 팀원이 아님")
    public ResponseEntity<Void> transferLeadership(
            Authentication authentication, @PathVariable Long teamId, @PathVariable Long newLeaderUserId
    ) {
        teamJoinService.transferLeadership(Long.valueOf(authentication.getName()), teamId, newLeaderUserId);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/{teamId}/leave")
    @Operation(summary = "팀 탈퇴", description = "일반 팀원이 자신이 속한 팀에서 탈퇴합니다. 참가 확정된 팀에서는 탈퇴할 수 없습니다.")
    @SecurityRequirement(name = "JWT")
    @ApiResponse(responseCode = "204", description = "팀 탈퇴 성공")
    @ApiResponse(responseCode = "404", description = "팀 또는 본인의 활성 팀원 정보를 찾을 수 없음")
    @ApiResponse(responseCode = "409", description = "팀장이거나 참가가 확정된 팀에서는 탈퇴할 수 없음")
    public ResponseEntity<Void> leaveTeam(Authentication authentication, @PathVariable Long teamId) {
        teamService.leaveTeam(Long.valueOf(authentication.getName()), teamId);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/{teamId}/confirm-participation")
    @Operation(summary = "공모전 참가 확정", description = "팀장이 현재 인원으로 참가를 확정하고 팀 모집을 마감합니다. 대기 중인 참가 신청과 합류 제안을 취소하며, 재요청해도 최초 확정 시각을 유지합니다.")
    @SecurityRequirement(name = "JWT")
    @ApiResponse(responseCode = "200", description = "참가 확정 성공")
    @ApiResponse(responseCode = "403", description = "팀장 권한 필요")
    @ApiResponse(responseCode = "404", description = "팀을 찾을 수 없거나 삭제된 공모전의 팀")
    @ApiResponse(responseCode = "409", description = "다른 요청과 겹침")
    public ResponseEntity<TeamDetailResponse> confirmParticipation(
            Authentication authentication, @PathVariable Long teamId
    ) {
        return ResponseEntity.ok(teamJoinService.confirmParticipation(Long.valueOf(authentication.getName()), teamId));
    }

    @PatchMapping("/{teamId}/close")
    @Operation(summary = "팀 모집 마감", description = "팀장이 팀의 모집 상태를 CLOSED로 변경합니다. 모집 마감만으로 공모전 참가가 확정되지는 않습니다.")
    @SecurityRequirement(name = "JWT")
    @ApiResponse(responseCode = "200", description = "모집 마감 성공")
    public ResponseEntity<TeamDetailResponse> closeRecruitment(
            Authentication authentication,
            @PathVariable Long teamId
    ) {
        Long userId = Long.valueOf(authentication.getName());
        return ResponseEntity.ok(teamService.closeRecruitment(userId, teamId));
    }

    @PostMapping("/{teamId}/applications/{applicationId}/approve")
    @Operation(
            summary = "팀 참가 신청 승인",
            description = "팀장이 합류 분야를 지정하여 신청을 승인합니다. 해당 분야 정원과 팀 전체 정원을 확인합니다."
    )
    @SecurityRequirement(name = "JWT")
    @ApiResponses({
            @ApiResponse(
                    responseCode = "200",
                    description = "팀 참가 신청 승인 성공",
                    content = @Content(
                            mediaType = "application/json",
                            schema = @Schema(implementation = ApproveTeamApplicationResponse.class),
                            examples = @ExampleObject(value = "{\"applicationId\":1,\"teamId\":1,\"userId\":15,\"status\":\"APPROVED\",\"roleCode\":\"BACKEND_DEVELOPER\",\"teamMemberId\":3}")
                    )
            ),
            @ApiResponse(
                    responseCode = "409",
                    description = "정원 마감 또는 이미 참여 중인 사용자",
                    content = @Content(mediaType = "application/json", schema = @Schema(implementation = ResultDto.class), examples = @ExampleObject(value = "{\"success\":false,\"message\":\"팀 정원이 마감되었습니다.\",\"code\":409}"))
            ),
            @ApiResponse(responseCode = "403", description = "팀장이 아닌 사용자의 승인 요청 또는 신청자와 차단한 사이"),
            @ApiResponse(
                    responseCode = "401",
                    description = "인증 실패 또는 토큰 누락",
                    content = @Content(mediaType = "application/json", schema = @Schema(implementation = ResultDto.class), examples = @ExampleObject(value = "{\"success\":false,\"message\":\"인증이 필요합니다.\",\"code\":401}"))
            ),
            @ApiResponse(
                    responseCode = "404",
                    description = "팀 또는 승인 대기 중인 신청 내역을 찾을 수 없거나 삭제된 공모전의 팀",
                    content = @Content(mediaType = "application/json", schema = @Schema(implementation = ResultDto.class), examples = @ExampleObject(value = "{\"success\":false,\"message\":\"Resource not Found : 승인 대기 중인 참가 신청을 찾을 수 없습니다.\",\"code\":404}"))
            )
    })
    public ResponseEntity<ApproveTeamApplicationResponse> approveApplication(
            Authentication authentication,
            @PathVariable Long teamId,
            @PathVariable Long applicationId,
            @Valid @RequestBody ApproveTeamApplicationRequest request
    ) {
        Long userId = Long.valueOf(authentication.getName());
        return ResponseEntity.ok(teamJoinService.approveApplication(userId, teamId, applicationId, request.roleCode()));
    }

    @PostMapping("/{teamId}/applications/{applicationId}/reject")
    @Operation(
            summary = "팀 참가 신청 거절",
            description = "팀장이 승인 대기 중인 참가 신청을 거절합니다. 거절 사유는 선택적으로 전달할 수 있습니다."
    )
    @SecurityRequirement(name = "JWT")
    @ApiResponses({
            @ApiResponse(
                    responseCode = "200",
                    description = "팀 참가 신청 거절 성공",
                    content = @Content(
                            mediaType = "application/json",
                            schema = @Schema(implementation = TeamApplicationResponse.class),
                            examples = @ExampleObject(value = "{\"applicationId\":1,\"teamId\":1,\"userId\":15,\"message\":\"백엔드 개발로 참여하고 싶습니다.\",\"status\":\"REJECTED\",\"appliedAt\":\"2026-09-08T10:40:00Z\",\"decidedAt\":\"2026-09-08T10:45:00Z\",\"answers\":[{\"questionId\":1,\"question\":\"이 팀에 지원한 이유를 알려주세요.\",\"answer\":\"서울시 공공데이터를 다뤄본 경험이 있습니다.\",\"displayOrder\":1}]}")
                    )
            ),
            @ApiResponse(
                    responseCode = "409",
                    description = "참가 신청이 아닌 합류 제안의 번호",
                    content = @Content(mediaType = "application/json", schema = @Schema(implementation = ResultDto.class), examples = @ExampleObject(value = "{\"success\":false,\"message\":\"참가 신청이 아닙니다.\",\"code\":409}"))
            ),
            @ApiResponse(
                    responseCode = "403",
                    description = "팀장이 아닌 사용자의 처리 요청",
                    content = @Content(mediaType = "application/json", schema = @Schema(implementation = ResultDto.class), examples = @ExampleObject(value = "{\"success\":false,\"message\":\"팀장만 팀을 관리할 수 있습니다.\",\"code\":403}"))
            ),
            @ApiResponse(
                    responseCode = "401",
                    description = "인증 실패 또는 토큰 누락",
                    content = @Content(mediaType = "application/json", schema = @Schema(implementation = ResultDto.class), examples = @ExampleObject(value = "{\"success\":false,\"message\":\"인증이 필요합니다.\",\"code\":401}"))
            ),
            @ApiResponse(
                    responseCode = "404",
                    description = "팀 또는 승인 대기 중인 신청 내역을 찾을 수 없음",
                    content = @Content(mediaType = "application/json", schema = @Schema(implementation = ResultDto.class), examples = @ExampleObject(value = "{\"success\":false,\"message\":\"Resource not Found : 승인 대기 중인 참가 신청을 찾을 수 없습니다.\",\"code\":404}"))
            )
    })
    public ResponseEntity<TeamApplicationResponse> rejectApplication(
            Authentication authentication,
            @PathVariable Long teamId,
            @PathVariable Long applicationId,
            @Valid @RequestBody(required = false) RejectTeamApplicationRequest request
    ) {
        Long userId = Long.valueOf(authentication.getName());
        return ResponseEntity.ok(teamService.rejectApplication(
                userId, teamId, applicationId, request == null ? null : request.reason()
        ));
    }

    @PostMapping("/{teamId}/invitations")
    @Operation(summary = "팀 합류 제안", description = "팀장이 모집 중인 역할과 대상 회원을 지정하고 선택 메시지를 보냅니다. 마감된 모집 분야는 제안할 수 없습니다.")
    @ApiResponse(responseCode = "201", description = "합류 제안 생성 성공")
    @SecurityRequirement(name = "JWT")
    @ApiResponse(responseCode = "403", description = "팀장이 아닌 사용자의 요청 또는 대상자와 차단한 사이")
    @ApiResponse(responseCode = "404", description = "팀 또는 제안 대상자를 찾을 수 없거나 삭제된 공모전의 팀")
    public ResponseEntity<TeamApplicationResponse> inviteUser(
            Authentication authentication,
            @PathVariable Long teamId,
            @Valid @RequestBody CreateTeamInvitationRequest request
    ) {
        Long leaderUserId = Long.valueOf(authentication.getName());

        return ResponseEntity.status(HttpStatus.CREATED).body(
                teamService.inviteUser(
                        leaderUserId,
                        teamId,
                        request.inviteeUserId(),
                        request.roleCode(),
                        request.message()
                )
        );
    }

    @PostMapping("/{teamId}/invitations/{invitationId}/accept")
    @Operation(summary = "팀 합류 제안 수락", description = "제안을 받은 회원이 수락합니다. 팀과 모집 분야 정원을 다시 확인합니다.")
    @ApiResponse(responseCode = "200", description = "합류 제안 수락 성공")
    @ApiResponse(responseCode = "409", description = "정원 마감 또는 다른 요청과 잠금 충돌")
    @SecurityRequirement(name = "JWT")
    @ApiResponse(responseCode = "403", description = "본인에게 온 제안이 아니거나 팀장과 차단한 사이")
    @ApiResponse(responseCode = "404", description = "팀 또는 대기 중인 합류 제안을 찾을 수 없거나 삭제된 공모전의 팀")
    public ResponseEntity<ApproveTeamApplicationResponse> acceptInvitation(
            Authentication authentication,
            @PathVariable Long teamId,
            @PathVariable Long invitationId
    ) {
        Long userId = Long.valueOf(authentication.getName());

        return ResponseEntity.ok(
                teamJoinService.acceptInvitation(
                        userId, teamId, invitationId
                )
        );
    }

    @PostMapping("/{teamId}/invitations/{invitationId}/reject")
    @Operation(summary = "팀 합류 제안 거절")
    @SecurityRequirement(name = "JWT")
    public ResponseEntity<TeamApplicationResponse> rejectInvitation(
            Authentication authentication,
            @PathVariable Long teamId,
            @PathVariable Long invitationId
    ) {
        Long userId = Long.valueOf(authentication.getName());

        return ResponseEntity.ok(
                teamService.rejectInvitation(
                        userId, teamId, invitationId
                )
        );
    }

    @GetMapping("/{teamId}/invitations")
    @Operation(
            summary = "팀장이 보낸 합류 제안 조회",
            description = "해당 팀의 팀장이 보낸 모든 합류 제안을 최신순으로 조회합니다."
    )
    @SecurityRequirement(name = "JWT")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "제안 목록 조회 성공"),
            @ApiResponse(responseCode = "401", description = "인증 실패"),
            @ApiResponse(responseCode = "403", description = "팀장이 아닌 사용자"),
            @ApiResponse(responseCode = "404", description = "팀을 찾을 수 없음")
    })
    public ResponseEntity<TeamApplicationListResponse> getSentInvitations(
            Authentication authentication,
            @PathVariable Long teamId
    ) {
        Long leaderUserId = Long.valueOf(authentication.getName());

        return ResponseEntity.ok(
                teamService.getSentInvitations(leaderUserId, teamId)
        );
    }
}
