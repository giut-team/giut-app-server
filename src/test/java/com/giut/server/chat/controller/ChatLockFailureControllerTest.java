package com.giut.server.chat.controller;

import com.giut.server.chat.service.ChatService;
import org.junit.jupiter.api.Test;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class ChatLockFailureControllerTest {

    @Test
    void lockFailuresReturnRetryableResponseForSyncAndSend() throws Exception {
        ChatService service = mock(ChatService.class);
        when(service.syncMessages(anyLong(), anyLong(), anyLong(), anyInt()))
                .thenThrow(new CannotAcquireLockException("lock timeout"));
        when(service.sendMessage(anyLong(), anyLong(), any()))
                .thenThrow(new CannotAcquireLockException("lock timeout"));
        var mvc = MockMvcBuilders.standaloneSetup(new ChatController(service)).build();
        var authentication = new UsernamePasswordAuthenticationToken("1", null);

        mvc.perform(get("/api/chat-rooms/5/messages/sync").principal(authentication))
                .andExpect(status().isServiceUnavailable())
                .andExpect(header().string("Retry-After", "1"))
                .andExpect(jsonPath("$.code").value(503));
        mvc.perform(post("/api/chat-rooms/5/messages").principal(authentication)
                        .contentType("application/json")
                        .content("""
                                {"clientMessageId":"550e8400-e29b-41d4-a716-446655440000","content":"안녕하세요"}
                                """))
                .andExpect(status().isServiceUnavailable())
                .andExpect(header().string("Retry-After", "1"))
                .andExpect(jsonPath("$.code").value(503));
    }
}
