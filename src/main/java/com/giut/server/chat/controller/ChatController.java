package com.giut.server.chat.controller;

import com.giut.server.global.dto.ResultDto;
import com.giut.server.chat.dto.request.CreatePersonalChatRoomRequest;
import com.giut.server.chat.dto.request.SendChatMessageRequest;
import com.giut.server.chat.dto.response.ChatMessageListResponse;
import com.giut.server.chat.dto.response.ChatSyncResponse;
import com.giut.server.chat.dto.response.ChatMessageResponse;
import com.giut.server.chat.dto.response.ChatRoomResponse;
import com.giut.server.chat.dto.response.ChatRoomListResponse;
import com.giut.server.chat.dto.response.ChatRoomUnreadCountResponse;
import com.giut.server.chat.service.ChatService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.ExampleObject;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.persistence.LockTimeoutException;
import jakarta.persistence.PessimisticLockException;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.http.HttpHeaders;
import org.springframework.web.bind.annotation.ExceptionHandler;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "Chat", description = "채팅 메시지 관리")
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/chat-rooms")
public class ChatController {

    private final ChatService chatService;

    @GetMapping
    @Operation(
            summary = "내 채팅방 목록 조회",
            description = "현재 로그인한 사용자가 참여 중인 활성 개인 채팅방 목록을 조회합니다. 상대 사용자가 나갔더라도 본인이 참여 중이면 기존 방을 반환합니다."
    )
    @SecurityRequirement(name = "JWT")
    @ApiResponse(responseCode = "200", description = "채팅방 목록 조회 성공")
    public ResponseEntity<ChatRoomListResponse> getChatRooms(Authentication authentication) {
        Long userId = Long.valueOf(authentication.getName());
        return ResponseEntity.ok(chatService.getChatRooms(userId));
    }

    @PostMapping("/personal")
    @Operation(
            summary = "개인 채팅방 생성",
            description = "현재 로그인한 사용자와 상대 사용자 사이의 개인 채팅방을 생성합니다. 기존 채팅방이 있으면 메시지 이력을 유지한 같은 방을 반환하고, 요청자가 나간 상태라면 요청자만 재입장시킵니다. 상대 사용자는 자동으로 재입장시키지 않습니다."
    )
    @SecurityRequirement(name = "JWT")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "기존 개인 채팅방 조회 성공"),
            @ApiResponse(
                    responseCode = "201",
                    description = "개인 채팅방 생성 성공",
                    content = @Content(
                            mediaType = "application/json",
                            schema = @Schema(implementation = ChatRoomResponse.class),
                            examples = @ExampleObject(value = "{\"chatRoomId\":5,\"type\":\"PERSONAL\",\"status\":\"ACTIVE\",\"targetUserId\":15,\"created\":true,\"createdAt\":\"2026-09-08T11:10:00Z\"}")
                    )
            ),
            @ApiResponse(
                    responseCode = "400",
                    description = "자기 자신과의 채팅방 생성 요청",
                    content = @Content(mediaType = "application/json", schema = @Schema(implementation = ResultDto.class), examples = @ExampleObject(value = "{\"success\":false,\"message\":\"자기 자신과는 개인 채팅방을 만들 수 없습니다.\",\"code\":400}"))
            ),
            @ApiResponse(
                    responseCode = "401",
                    description = "인증 실패 또는 토큰 누락",
                    content = @Content(mediaType = "application/json", schema = @Schema(implementation = ResultDto.class), examples = @ExampleObject(value = "{\"success\":false,\"message\":\"인증이 필요합니다.\",\"code\":401}"))
            ),
            @ApiResponse(
                    responseCode = "403",
                    description = "두 사용자 사이에 차단 관계가 있어 채팅방을 생성할 수 없음",
                    content = @Content(mediaType = "application/json", schema = @Schema(implementation = ResultDto.class), examples = @ExampleObject(value = "{\"success\":false,\"message\":\"해당 사용자와 상호작용할 수 없습니다.\",\"code\":403}"))
            ),
            @ApiResponse(
                    responseCode = "404",
                    description = "사용자 또는 상대 사용자를 찾을 수 없음",
                    content = @Content(mediaType = "application/json", schema = @Schema(implementation = ResultDto.class), examples = @ExampleObject(value = "{\"success\":false,\"message\":\"Resource not Found : 상대 사용자를 찾을 수 없습니다.\",\"code\":404}"))
            )
    })
    public ResponseEntity<ChatRoomResponse> createPersonalChatRoom(
            Authentication authentication,
            @Valid @RequestBody CreatePersonalChatRoomRequest request
    ) {
        Long userId = Long.valueOf(authentication.getName());
        ChatRoomResponse response = chatService.createPersonalChatRoom(userId, request);
        HttpStatus status = response.created() ? HttpStatus.CREATED : HttpStatus.OK;
        return ResponseEntity.status(status).body(response);
    }

    @PostMapping("/{chatRoomId}/messages")
    @Operation(
            summary = "채팅 메시지 전송",
            description = "채팅방 참여자가 텍스트 메시지를 전송합니다. clientMessageId가 같은 재시도 요청에는 기존 메시지를 반환하며 중복 저장하거나 다시 실시간 전송하지 않습니다. 최초 저장 성공 후 활성 참여자의 /user/queue/chat-rooms/{chatRoomId} 구독에 실시간 전달합니다."
    )
    @SecurityRequirement(name = "JWT")
    @ApiResponses({
            @ApiResponse(
                    responseCode = "201",
                    description = "메시지 전송 성공",
                    content = @Content(
                            mediaType = "application/json",
                            schema = @Schema(implementation = ChatMessageResponse.class),
                            examples = @ExampleObject(value = "{\"messageId\":1,\"chatRoomId\":5,\"senderId\":12,\"clientMessageId\":\"550e8400-e29b-41d4-a716-446655440000\",\"content\":\"안녕하세요. 팀 채팅 테스트입니다.\",\"messageType\":\"TEXT\",\"status\":\"ACTIVE\",\"createdAt\":\"2026-09-08T11:00:00Z\"}")
                    )
            ),
            @ApiResponse(
                    responseCode = "400",
                    description = "유효하지 않은 요청값",
                    content = @Content(mediaType = "application/json", schema = @Schema(implementation = ResultDto.class), examples = @ExampleObject(value = "{\"success\":false,\"message\":\"클라이언트 메시지 ID는 UUID 형식이어야 합니다.\",\"code\":400}"))
            ),
            @ApiResponse(
                    responseCode = "403",
                    description = "채팅방 참여자가 아니거나 상대 사용자와 차단 관계임",
                    content = @Content(mediaType = "application/json", schema = @Schema(implementation = ResultDto.class), examples = @ExampleObject(value = "{\"success\":false,\"message\":\"채팅방 참여자만 메시지를 이용할 수 있습니다.\",\"code\":403}"))
            ),
            @ApiResponse(
                    responseCode = "401",
                    description = "인증 실패 또는 토큰 누락",
                    content = @Content(mediaType = "application/json", schema = @Schema(implementation = ResultDto.class), examples = @ExampleObject(value = "{\"success\":false,\"message\":\"인증이 필요합니다.\",\"code\":401}"))
            ),
            @ApiResponse(
                    responseCode = "404",
                    description = "채팅방을 찾을 수 없음",
                    content = @Content(mediaType = "application/json", schema = @Schema(implementation = ResultDto.class), examples = @ExampleObject(value = "{\"success\":false,\"message\":\"Resource not Found : 채팅방을 찾을 수 없습니다.\",\"code\":404}"))
            ),
            @ApiResponse(responseCode = "503",
                    description = "잠금 경합으로 일시적으로 처리할 수 없음. 동일 clientMessageId로 재시도"),
            @ApiResponse(
                    responseCode = "409",
                    description = "동일한 clientMessageId를 다른 채팅방 또는 내용에 재사용함",
                    content = @Content(mediaType = "application/json", schema = @Schema(implementation = ResultDto.class), examples = @ExampleObject(value = "{\"success\":false,\"message\":\"동일한 clientMessageId를 다른 메시지에 재사용할 수 없습니다.\",\"code\":409}"))
            )
    })
    public ResponseEntity<ChatMessageResponse> sendMessage(
            Authentication authentication,
            @PathVariable Long chatRoomId,
            @Valid @RequestBody SendChatMessageRequest request
    ) {
        Long userId = Long.valueOf(authentication.getName());
        return ResponseEntity.status(HttpStatus.CREATED).body(chatService.sendMessage(userId, chatRoomId, request));
    }

    @GetMapping("/{chatRoomId}")
    @Operation(
            summary = "채팅방 상세 조회",
            description = "현재 로그인한 사용자가 참여 중인 개인 채팅방의 상세 정보를 조회합니다."
    )
    @SecurityRequirement(name = "JWT")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "채팅방 상세 조회 성공"),
            @ApiResponse(responseCode = "403", description = "채팅방 참여자가 아니거나 상대 사용자와 차단 관계임"),
            @ApiResponse(responseCode = "404", description = "채팅방을 찾을 수 없음")
    })
    public ResponseEntity<ChatRoomResponse> getChatRoom(
            Authentication authentication,
            @PathVariable Long chatRoomId
    ) {
        Long userId = Long.valueOf(authentication.getName());
        return ResponseEntity.ok(chatService.getChatRoom(userId, chatRoomId));
    }

    @DeleteMapping("/{chatRoomId}")
    @Operation(
            summary = "채팅방 나가기",
            description = "현재 로그인한 사용자를 채팅방 참여자에서 제외합니다. 채팅방과 메시지 데이터는 삭제하지 않으며, 남아 있는 상대 사용자의 채팅방 목록에는 기존 방이 유지됩니다."
    )
    @SecurityRequirement(name = "JWT")
    @ApiResponses({
            @ApiResponse(responseCode = "204", description = "채팅방 나가기 성공"),
            @ApiResponse(responseCode = "403", description = "채팅방 참여자가 아니거나 이미 나간 사용자"),
            @ApiResponse(responseCode = "404", description = "채팅방을 찾을 수 없음")
    })
    public ResponseEntity<Void> leaveChatRoom(
            Authentication authentication,
            @PathVariable Long chatRoomId
    ) {
        Long userId = Long.valueOf(authentication.getName());
        chatService.leaveChatRoom(userId, chatRoomId);
        return ResponseEntity.noContent().build();
    }

    @PatchMapping("/{chatRoomId}/read")
    @Operation(
            summary = "채팅방 읽음 처리",
            description = "요청한 messageId가 현재 마지막 읽은 메시지 ID보다 클 때만 읽음 위치를 갱신합니다. 같은 ID나 더 작은 ID를 보내도 204를 반환합니다."
    )
    @SecurityRequirement(name = "JWT")
    @ApiResponses({
            @ApiResponse(responseCode = "204", description = "읽음 처리 성공"),
            @ApiResponse(responseCode = "400", description = "messageId 누락 또는 형식 오류"),
            @ApiResponse(responseCode = "401", description = "인증 실패 또는 토큰 누락"),
            @ApiResponse(responseCode = "403", description = "채팅방 참여자가 아니거나 상대 사용자와 차단 관계임"),
            @ApiResponse(responseCode = "404", description = "채팅방 또는 해당 채팅방의 메시지를 찾을 수 없음")
    })
    public ResponseEntity<Void> markChatRoomAsRead(
            Authentication authentication,
            @PathVariable Long chatRoomId,
            @RequestParam Long messageId
    ) {
        Long userId = Long.valueOf(authentication.getName());
        chatService.markChatRoomAsRead(userId, chatRoomId, messageId);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/{chatRoomId}/unread-count")
    @Operation(
            summary = "읽지 않은 메시지 수 조회",
            description = "현재 로그인한 사용자가 아직 읽지 않은 상대방의 메시지 수를 조회합니다."
    )
    @SecurityRequirement(name = "JWT")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "읽지 않은 메시지 수 조회 성공"),
            @ApiResponse(responseCode = "403", description = "채팅방 참여자가 아니거나 상대 사용자와 차단 관계임"),
            @ApiResponse(responseCode = "404", description = "채팅방을 찾을 수 없음")
    })
    public ResponseEntity<ChatRoomUnreadCountResponse> getUnreadMessageCount(
            Authentication authentication,
            @PathVariable Long chatRoomId
    ) {
        Long userId = Long.valueOf(authentication.getName());
        return ResponseEntity.ok(chatService.getUnreadMessageCount(userId, chatRoomId));
    }

    @GetMapping("/{chatRoomId}/messages")
    @Operation(
            summary = "채팅 메시지 커서 목록 조회",
            description = """
                커서가 없으면 최신 메시지를 조회합니다. beforeMessageId는 해당 ID보다 오래된 메시지를 조회합니다.
                재연결 뒤 afterMessageId를 보내면 해당 ID보다 큰 활성 메시지를 오래된 순서부터 조회합니다.
                두 커서는 함께 보낼 수 없습니다. 마지막으로 받은 메시지가 없다면 afterMessageId에 0을 사용할 수 있습니다.
                최신·과거 조회의 nextCursor는 반환한 메시지 중 가장 작은 ID이며, 다음 beforeMessageId로 사용합니다.
                재연결 조회의 nextCursor는 반환한 메시지 중 가장 큰 ID이며, 다음 afterMessageId로 사용합니다.
                hasNext가 false이면 nextCursor는 null입니다. 조회 결과는 ID 오름차순이며 읽음 위치는 PATCH /read로 갱신합니다.
                """
    )
    @SecurityRequirement(name = "JWT")
    @ApiResponses({
            @ApiResponse(
                    responseCode = "200",
                    description = "메시지 목록 조회 성공",
                    content = @Content(
                            mediaType = "application/json",
                            schema = @Schema(implementation = ChatMessageListResponse.class),
                            examples = {
                                    @ExampleObject(name = "latestOrBefore", summary = "최신·과거 조회 다음 커서 71", value = """
                                            {"chatRoomId":5,"nextCursor":71,"size":2,"hasNext":true,"messages":[
                                              {"messageId":71,"chatRoomId":5,"senderId":12,"clientMessageId":null,"content":"안녕하세요.","messageType":"TEXT","status":"ACTIVE","createdAt":"2026-11-03T01:00:00Z"},
                                              {"messageId":72,"chatRoomId":5,"senderId":13,"clientMessageId":"550e8400-e29b-41d4-a716-446655440000","content":"반갑습니다.","messageType":"TEXT","status":"ACTIVE","createdAt":"2026-11-03T01:00:01Z"}
                                            ]}
                                            """),
                                    @ExampleObject(name = "afterReconnect", summary = "재연결 조회 다음 커서 128", value = """
                                            {"chatRoomId":5,"nextCursor":128,"size":2,"hasNext":true,"messages":[
                                              {"messageId":126,"chatRoomId":5,"senderId":12,"clientMessageId":"550e8400-e29b-41d4-a716-446655440001","content":"회의 일정 공유합니다.","messageType":"TEXT","status":"ACTIVE","createdAt":"2026-11-03T01:01:00Z"},
                                              {"messageId":128,"chatRoomId":5,"senderId":12,"clientMessageId":"550e8400-e29b-41d4-a716-446655440002","content":"확인 부탁드립니다.","messageType":"TEXT","status":"ACTIVE","createdAt":"2026-11-03T01:01:01Z"}
                                            ]}
                                            """)
                            }
                    )
            ),
            @ApiResponse(
                    responseCode = "400",
                    description = "두 커서 동시 사용, beforeMessageId가 0 이하, afterMessageId가 음수 또는 요청 값 형식 오류",
                    content = @Content(mediaType = "application/json", schema = @Schema(implementation = ResultDto.class), examples = @ExampleObject(value = "{\"success\":false,\"message\":\"메시지 커서는 1 이상이어야 합니다.\",\"code\":400}"))
            ),
            @ApiResponse(
                    responseCode = "403",
                    description = "채팅방 참여자가 아니거나 상대 사용자와 차단 관계임",
                    content = @Content(mediaType = "application/json", schema = @Schema(implementation = ResultDto.class), examples = @ExampleObject(value = "{\"success\":false,\"message\":\"채팅방 참여자만 메시지를 이용할 수 있습니다.\",\"code\":403}"))
            ),
            @ApiResponse(
                    responseCode = "401",
                    description = "인증 실패 또는 토큰 누락",
                    content = @Content(mediaType = "application/json", schema = @Schema(implementation = ResultDto.class), examples = @ExampleObject(value = "{\"success\":false,\"message\":\"인증이 필요합니다.\",\"code\":401}"))
            ),
            @ApiResponse(
                    responseCode = "404",
                    description = "채팅방을 찾을 수 없음",
                    content = @Content(mediaType = "application/json", schema = @Schema(implementation = ResultDto.class), examples = @ExampleObject(value = "{\"success\":false,\"message\":\"Resource not Found : 채팅방을 찾을 수 없습니다.\",\"code\":404}"))
            )
    })
    public ResponseEntity<ChatMessageListResponse> getMessages(
            Authentication authentication,
            @PathVariable Long chatRoomId,
            @Parameter(description = "이 ID보다 오래된 메시지를 조회합니다. 첫 조회에서는 생략합니다.", example = "71")
            @RequestParam(required = false) Long beforeMessageId,
            @Parameter(description = "이 ID 이후 메시지를 오래된 순서부터 조회합니다. beforeMessageId와 함께 사용할 수 없습니다.", example = "125")
            @RequestParam(required = false) Long afterMessageId,
            @Parameter(description = "한 번에 조회할 메시지 수", example = "30")
            @RequestParam(defaultValue = "30") int size
    ) {
        Long userId = Long.valueOf(authentication.getName());

        return ResponseEntity.ok(
                chatService.getMessages(
                        userId,
                        chatRoomId,
                        beforeMessageId,
                        afterMessageId,
                        size
                )
        );
    }

    @ExceptionHandler({
            PessimisticLockingFailureException.class,
            LockTimeoutException.class,
            PessimisticLockException.class
    })
    public ResponseEntity<ResultDto> handleChatLockFailure(Exception exception) {
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).header(HttpHeaders.RETRY_AFTER, "1")
                .body(ResultDto.builder().success(false)
                        .message("채팅 요청이 잠시 지연되고 있습니다. 잠시 후 다시 시도해 주세요.")
                        .code(503).build());
    }

    @GetMapping("/{chatRoomId}/messages/sync")
    @ApiResponse(responseCode = "503", description = "잠금 경합으로 일시적으로 처리할 수 없음. Retry-After를 참고해 재시도")
    @Operation(summary = "채팅 메시지 동기화",
            description = "서버 동기화 커서 이후의 활성 메시지를 오래된 순서로 조회합니다. "
                    + "처음에는 afterMessageId=0을 사용하고 이후 응답의 syncCursor를 사용합니다. "
                    + "WebSocket으로 받은 messageId는 동기화 커서로 사용하지 않습니다. "
                    + "잠금 충돌 시 503과 Retry-After를 반환하므로 마지막 동기화 커서로 재시도합니다.")
    @SecurityRequirement(name = "JWT")
    public ResponseEntity<ChatSyncResponse> syncMessages(
            Authentication authentication, @PathVariable Long chatRoomId,
            @RequestParam(defaultValue = "0") Long afterMessageId,
            @RequestParam(defaultValue = "30") int size) {
        return ResponseEntity.ok(chatService.syncMessages(
                Long.valueOf(authentication.getName()), chatRoomId, afterMessageId, size));
    }

    @DeleteMapping("/{chatRoomId}/messages/{messageId}")
    @Operation(
            summary = "채팅 메시지 삭제",
            description = "현재 로그인한 사용자가 보낸 메시지를 삭제합니다. 실제 데이터는 삭제하지 않고 삭제 상태로 변경합니다."
    )
    @SecurityRequirement(name = "JWT")
    @ApiResponses({
            @ApiResponse(responseCode = "204", description = "메시지 삭제 성공"),
            @ApiResponse(responseCode = "403", description = "채팅방 참여자가 아니거나, 상대 사용자와 차단 관계이거나, 본인이 보낸 메시지가 아님"),
            @ApiResponse(responseCode = "404", description = "채팅방 또는 해당 채팅방의 메시지를 찾을 수 없음")
    })
    public ResponseEntity<Void> deleteMessage(
            Authentication authentication,
            @PathVariable Long chatRoomId,
            @PathVariable Long messageId
    ) {
        Long userId = Long.valueOf(authentication.getName());
        chatService.deleteMessage(userId, chatRoomId, messageId);
        return ResponseEntity.noContent().build();
    }
}
