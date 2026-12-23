package com.giut.server.chat.dto.response;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

@Schema(description = "저장된 메시지 동기화 응답")
public record ChatSyncResponse(
        Long chatRoomId,
        List<ChatMessageResponse> messages,
        boolean hasNext,
        @Schema(description = "서버 동기화 요청에만 사용하는 커서. 빈 페이지에서도 유지됩니다.")
        Long syncCursor
) {
}
