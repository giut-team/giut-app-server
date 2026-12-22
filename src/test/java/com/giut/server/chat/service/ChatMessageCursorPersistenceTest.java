package com.giut.server.chat.service;

import com.giut.server.auth.security.JwtProvider;
import com.giut.server.chat.dto.response.ChatMessageListResponse;
import com.giut.server.chat.dto.request.SendChatMessageRequest;
import com.giut.server.chat.entity.ChatMessage;
import com.giut.server.chat.entity.ChatRoom;
import com.giut.server.chat.entity.ChatRoomMember;
import com.giut.server.chat.repository.ChatMessageRepository;
import com.giut.server.chat.repository.ChatRoomMemberRepository;
import com.giut.server.chat.repository.ChatRoomRepository;
import com.giut.server.global.exception.ForbiddenException;
import com.giut.server.user.entity.User;
import com.giut.server.user.repository.UserRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import java.util.concurrent.*;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.util.List;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:chat_cursor_test;MODE=MySQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.jpa.database-platform=org.hibernate.dialect.H2Dialect",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.flyway.enabled=false",
        "jwt.secret=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
        "DISCORD_ALERT_WEBHOOK_URL=",
        "DISCORD_SLOW_API_WEBHOOK_URL=",
        "logging.level.org.hibernate.SQL=OFF"
})
class ChatMessageCursorPersistenceTest {

    @Autowired
    private ChatService chatService;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private ChatRoomRepository chatRoomRepository;

    @Autowired
    private ChatRoomMemberRepository chatRoomMemberRepository;

    @Autowired
    private ChatMessageRepository chatMessageRepository;

    @Autowired
    private WebApplicationContext webContext;

    @Autowired
    private JwtProvider jwt;

    @Autowired private PlatformTransactionManager transactionManager;

    private User firstUser;
    private User secondUser;
    private User outsider;
    private ChatRoom chatRoom;
    private ChatRoomMember firstParticipant;
    private List<ChatMessage> savedMessages;

    @BeforeEach
    void setUp() {
        firstUser = userRepository.saveAndFlush(
                User.createOAuthUser(
                        "cursor-first@example.com",
                        "첫 번째 사용자",
                        User.OAuthProvider.KAKAO,
                        "cursor-first-oauth-id"
                )
        );

        firstUser.verifyUniversityEmail("cursor-first@uos.ac.kr");
        userRepository.saveAndFlush(firstUser);

        secondUser = userRepository.saveAndFlush(
                User.createOAuthUser(
                        "cursor-second@example.com",
                        "두 번째 사용자",
                        User.OAuthProvider.KAKAO,
                        "cursor-second-oauth-id"
                )
        );

        outsider = userRepository.saveAndFlush(
                User.createOAuthUser(
                        "cursor-outsider@example.com",
                        "외부 사용자",
                        User.OAuthProvider.KAKAO,
                        "cursor-outsider-oauth-id"
                )
        );

        chatRoom = chatRoomRepository.saveAndFlush(
                ChatRoom.createPersonalRoom(
                        firstUser.getId(),
                        secondUser.getId()
                )
        );

        firstParticipant = chatRoomMemberRepository.saveAndFlush(
                ChatRoomMember.join(
                        chatRoom.getId(),
                        firstUser.getId()
                )
        );

        chatRoomMemberRepository.saveAndFlush(
                ChatRoomMember.join(
                        chatRoom.getId(),
                        secondUser.getId()
                )
        );

        savedMessages = IntStream.rangeClosed(1, 100)
                .mapToObj(number -> ChatMessage.createText(
                        chatRoom.getId(),
                        number % 2 == 0
                                ? firstUser.getId()
                                : secondUser.getId(),
                        "메시지 " + number
                ))
                .toList();

        savedMessages = chatMessageRepository.saveAllAndFlush(savedMessages);
    }

    @AfterEach
    void cleanUp() {
        chatMessageRepository.deleteAll();
        chatRoomMemberRepository.deleteAll();
        chatRoomRepository.deleteAll();
        userRepository.deleteAll();
    }

    @Test
    void returnsLatestMessagesOnFirstRequest() {
        ChatMessageListResponse response = chatService.getMessages(
                firstUser.getId(),
                chatRoom.getId(),
                null,
                null,
                30
        );

        assertThat(response.messages()).hasSize(30);
        assertThat(response.hasNext()).isTrue();

        // 최신 30개를 화면 표시 순서인 오래된 순으로 반환
        assertThat(messageIds(response))
                .containsExactlyElementsOf(
                        savedMessages.subList(70, 100).stream()
                                .map(ChatMessage::getId)
                                .toList()
                );

        // 다음 요청에서는 71번째 메시지보다 과거 메시지를 조회
        assertThat(response.nextCursor())
                .isEqualTo(savedMessages.get(70).getId());
    }

    @Test
    void returnsMessagesOlderThanCursor() {
        Long cursor = savedMessages.get(70).getId();

        ChatMessageListResponse response = chatService.getMessages(
                firstUser.getId(),
                chatRoom.getId(),
                cursor,
                null,
                30
        );

        assertThat(response.messages()).hasSize(30);
        assertThat(response.hasNext()).isTrue();

        assertThat(messageIds(response))
                .containsExactlyElementsOf(
                        savedMessages.subList(40, 70).stream()
                                .map(ChatMessage::getId)
                                .toList()
                );

        assertThat(response.nextCursor())
                .isEqualTo(savedMessages.get(40).getId());
    }

    @Test
    void returnsNullCursorWhenNoOlderMessagesRemain() {
        Long cursor = savedMessages.get(10).getId();

        ChatMessageListResponse response = chatService.getMessages(
                firstUser.getId(),
                chatRoom.getId(),
                cursor,
                null,
                30
        );

        assertThat(response.messages()).hasSize(10);
        assertThat(response.hasNext()).isFalse();
        assertThat(response.nextCursor()).isNull();

        assertThat(messageIds(response))
                .containsExactlyElementsOf(
                        savedMessages.subList(0, 10).stream()
                                .map(ChatMessage::getId)
                                .toList()
                );
    }

    @Test
    void newMessageDoesNotChangeNextCursorResult() {
        ChatMessageListResponse firstPage = chatService.getMessages(
                firstUser.getId(),
                chatRoom.getId(),
                null,
                null,
                30
        );

        // 첫 페이지 조회 이후 새로운 메시지가 도착한 상황
        chatMessageRepository.saveAndFlush(
                ChatMessage.createText(
                        chatRoom.getId(),
                        secondUser.getId(),
                        "새로 도착한 메시지"
                )
        );

        ChatMessageListResponse secondPage = chatService.getMessages(
                firstUser.getId(),
                chatRoom.getId(),
                firstPage.nextCursor(),
                null,
                30
        );

        // 새 메시지가 추가돼도 두 번째 페이지는 기존 41~70번 범위를 반환
        assertThat(messageIds(secondPage))
                .containsExactlyElementsOf(
                        savedMessages.subList(40, 70).stream()
                                .map(ChatMessage::getId)
                                .toList()
                );
    }

    @Test
    void messageLookupDoesNotAutomaticallyMarkMessagesAsRead() {
        assertThat(firstParticipant.getLastReadMessageId()).isNull();

        chatService.getMessages(
                firstUser.getId(),
                chatRoom.getId(),
                null,
                null,
                30
        );

        ChatRoomMember participantAfterLookup =
                chatRoomMemberRepository.findById(
                        firstParticipant.getId()
                ).orElseThrow();

        assertThat(participantAfterLookup.getLastReadMessageId())
                .isNull();
    }

    @Test
    void nonParticipantCannotReadMessages() {
        assertThatThrownBy(() -> chatService.getMessages(
                outsider.getId(),
                chatRoom.getId(),
                null,
                null,
                30
        ))
                .isInstanceOf(ForbiddenException.class)
                .hasMessage("채팅방 참여자만 메시지를 이용할 수 있습니다.");
    }

    @Test
    void syncKeepsServerCursorOnFinalAndEmptyPagesAndRejectsOutsiders() throws Exception {
        long cursor = savedMessages.get(96).getId();
        var first = chatService.syncMessages(firstUser.getId(), chatRoom.getId(), cursor, 2);
        assertThat(first.messages()).extracting(message -> message.messageId())
                .containsExactly(savedMessages.get(97).getId(), savedMessages.get(98).getId());
        assertThat(first.hasNext()).isTrue();
        var last = chatService.syncMessages(firstUser.getId(), chatRoom.getId(), first.syncCursor(), 2);
        assertThat(last.messages()).extracting(message -> message.messageId())
                .containsExactly(savedMessages.getLast().getId());
        assertThat(last.hasNext()).isFalse();
        var empty = chatService.syncMessages(firstUser.getId(), chatRoom.getId(), last.syncCursor(), 2);
        assertThat(empty.messages()).isEmpty();
        assertThat(empty.syncCursor()).isEqualTo(last.syncCursor());
        assertThatThrownBy(() -> chatService.syncMessages(outsider.getId(), chatRoom.getId(), 0L, 2))
                .isInstanceOf(ForbiddenException.class);
        MockMvc mvc = MockMvcBuilders.webAppContextSetup(webContext).apply(springSecurity()).build();
        mvc.perform(get("/api/chat-rooms/" + chatRoom.getId() + "/messages/sync")
                        .header("Authorization", "Bearer " + jwt.generateAccessToken(firstUser))
                        .param("afterMessageId", cursor + "").param("size", "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.hasNext").value(true))
                .andExpect(jsonPath("$.syncCursor").value(savedMessages.get(98).getId().intValue()));
    }

    @Test
    void syncRejectsNegativeCursorAndSkipsDeletedMessages() throws Exception {
        long cursor = savedMessages.get(96).getId();
        ChatMessage deleted = savedMessages.get(98);
        deleted.delete();
        chatMessageRepository.saveAndFlush(deleted);
        var response = chatService.syncMessages(firstUser.getId(), chatRoom.getId(), cursor, 1000);
        assertThat(response.messages()).extracting(message -> message.messageId())
                .containsExactly(savedMessages.get(97).getId(), savedMessages.getLast().getId());
        assertThat(response.syncCursor()).isEqualTo(savedMessages.getLast().getId());
        MockMvc mvc = MockMvcBuilders.webAppContextSetup(webContext).apply(springSecurity()).build();
        mvc.perform(get("/api/chat-rooms/" + chatRoom.getId() + "/messages/sync")
                        .header("Authorization", "Bearer " + jwt.generateAccessToken(firstUser))
                        .param("afterMessageId", "-1"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void syncRejectsClosedChatRoom() {
        chatRoom.close();
        chatRoomRepository.saveAndFlush(chatRoom);
        assertThatThrownBy(() -> chatService.syncMessages(firstUser.getId(), chatRoom.getId(), 0L, 30))
                .isInstanceOf(com.giut.server.global.exception.ResourceNotFoundException.class);
    }

    @Test
    void syncAppliesMaximumPageSize() {
        ChatMessage extra = chatMessageRepository.saveAndFlush(
                ChatMessage.createText(chatRoom.getId(), secondUser.getId(), "101번째 메시지"));
        var response = chatService.syncMessages(firstUser.getId(), chatRoom.getId(), 0L, 1000);
        assertThat(response.messages()).hasSize(100);
        assertThat(response.hasNext()).isTrue();
        assertThat(response.syncCursor()).isEqualTo(savedMessages.getLast().getId());
        var next = chatService.syncMessages(firstUser.getId(), chatRoom.getId(), response.syncCursor(), 1000);
        assertThat(next.messages()).extracting(message -> message.messageId()).containsExactly(extra.getId());
        assertThat(next.hasNext()).isFalse();
    }

    @Test
    void syncWaitsForAnInFlightRoomWriterBeforeAdvancingCursor() throws Exception {
        long prior = savedMessages.getLast().getId();
        CountDownLatch inserted = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            Future<Long> writer = executor.submit(() -> new TransactionTemplate(transactionManager).execute(status -> {
                chatRoomRepository.findByIdForUpdate(chatRoom.getId()).orElseThrow();
                ChatMessage message = chatMessageRepository.saveAndFlush(
                        ChatMessage.createText(chatRoom.getId(), secondUser.getId(), "커밋 대기"));
                inserted.countDown();
                try {
                    if (!release.await(5, TimeUnit.SECONDS)) throw new IllegalStateException("timeout");
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(exception);
                }
                return message.getId();
            }));
            assertThat(inserted.await(5, TimeUnit.SECONDS)).isTrue();
            Future<com.giut.server.chat.dto.response.ChatSyncResponse> sync = executor.submit(
                    () -> chatService.syncMessages(firstUser.getId(), chatRoom.getId(), prior, 30));
            assertThatThrownBy(() -> sync.get(200, TimeUnit.MILLISECONDS)).isInstanceOf(TimeoutException.class);
            release.countDown();
            long committedId = writer.get(5, TimeUnit.SECONDS);
            var result = sync.get(5, TimeUnit.SECONDS);
            assertThat(result.syncCursor()).isEqualTo(committedId);
            assertThat(result.messages()).extracting(message -> message.messageId()).containsExactly(committedId);
        } finally {
            release.countDown();
            executor.shutdownNow();
        }
    }

    @Test
    void messageSendRetriesAfterRoomLockIsReleased() throws Exception {
        CountDownLatch locked = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            Future<?> holder = executor.submit(() -> new TransactionTemplate(transactionManager).execute(status -> {
                chatRoomRepository.findByIdForUpdate(chatRoom.getId()).orElseThrow();
                locked.countDown();
                try {
                    if (!release.await(5, TimeUnit.SECONDS)) throw new IllegalStateException("timeout");
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(exception);
                }
                return null;
            }));
            assertThat(locked.await(5, TimeUnit.SECONDS)).isTrue();
            SendChatMessageRequest request = new SendChatMessageRequest(
                    java.util.UUID.randomUUID().toString(), "새 메시지");
            Future<com.giut.server.chat.dto.response.ChatMessageResponse> sender = executor.submit(
                    () -> chatService.sendMessage(firstUser.getId(), chatRoom.getId(), request));
            assertThatThrownBy(() -> sender.get(5, TimeUnit.SECONDS))
                    .hasCauseInstanceOf(org.springframework.dao.PessimisticLockingFailureException.class);
            release.countDown();
            holder.get(5, TimeUnit.SECONDS);
            var message = chatService.sendMessage(firstUser.getId(), chatRoom.getId(), request);
            assertThat(chatService.sendMessage(firstUser.getId(), chatRoom.getId(), request).messageId())
                    .isEqualTo(message.messageId());
            var sync = chatService.syncMessages(secondUser.getId(), chatRoom.getId(), savedMessages.getLast().getId(), 30);
            assertThat(sync.messages()).extracting(item -> item.messageId()).containsExactly(message.messageId());
        } finally {
            release.countDown();
            executor.shutdownNow();
        }
    }

    @Test
    void reconnectPaginatesForwardWithoutGapsAndDoesNotMarkAsRead() {
        long cursor = savedMessages.get(94).getId();

        ChatMessageListResponse first = chatService.getMessages(firstUser.getId(), chatRoom.getId(), null, cursor, 2);
        assertThat(messageIds(first)).containsExactlyElementsOf(idsBetween(95, 97));
        assertThat(first.nextCursor()).isEqualTo(savedMessages.get(96).getId());
        assertThat(first.hasNext()).isTrue();

        ChatMessageListResponse second = chatService.getMessages(
                firstUser.getId(), chatRoom.getId(), null, first.nextCursor(), 2);
        assertThat(messageIds(second)).containsExactlyElementsOf(idsBetween(97, 99));
        assertThat(second.nextCursor()).isEqualTo(savedMessages.get(98).getId());
        assertThat(second.hasNext()).isTrue();

        ChatMessageListResponse last = chatService.getMessages(
                firstUser.getId(), chatRoom.getId(), null, second.nextCursor(), 2);
        assertThat(messageIds(last)).containsExactly(savedMessages.getLast().getId());
        assertThat(last.nextCursor()).isNull();
        assertThat(last.hasNext()).isFalse();
        assertThat(chatRoomMemberRepository.findById(firstParticipant.getId()).orElseThrow().getLastReadMessageId())
                .isNull();
    }

    @Test
    void reconnectSkipsDeletedMessagesAndMessagesFromAnotherRoom() {
        long cursor = savedMessages.get(96).getId();
        ChatMessage deleted = savedMessages.get(98);
        deleted.delete();
        chatMessageRepository.saveAndFlush(deleted);
        ChatRoom otherRoom = chatRoomRepository.saveAndFlush(
                ChatRoom.createPersonalRoom(firstUser.getId(), outsider.getId()));
        chatMessageRepository.saveAndFlush(ChatMessage.createText(otherRoom.getId(), outsider.getId(), "다른 채팅방"));

        ChatMessageListResponse response = chatService.getMessages(
                firstUser.getId(), chatRoom.getId(), null, cursor, 30);

        assertThat(messageIds(response)).containsExactly(savedMessages.get(97).getId(), savedMessages.getLast().getId());
        assertThat(response.hasNext()).isFalse();
    }

    @Test
    void reconnectFromZeroStartsAtTheEarliestMessageAndLatestCursorReturnsAnEmptyPage() {
        ChatMessageListResponse first = chatService.getMessages(firstUser.getId(), chatRoom.getId(), null, 0L, 2);
        assertThat(messageIds(first)).containsExactlyElementsOf(idsBetween(0, 2));
        assertThat(first.hasNext()).isTrue();

        ChatMessageListResponse empty = chatService.getMessages(
                firstUser.getId(), chatRoom.getId(), null, savedMessages.getLast().getId(), 2);
        assertThat(empty.messages()).isEmpty();
        assertThat(empty.hasNext()).isFalse();
        assertThat(empty.nextCursor()).isNull();
    }

    @Test
    void reconnectHttpEndpointBindsCursorAndRejectsConflictingOrNegativeCursors() throws Exception {
        MockMvc mvc = MockMvcBuilders.webAppContextSetup(webContext).apply(springSecurity()).build();
        String url = "/api/chat-rooms/" + chatRoom.getId() + "/messages";
        String bearer = "Bearer " + jwt.generateAccessToken(firstUser);
        String cursor = savedMessages.get(94).getId().toString();

        mvc.perform(get(url).header("Authorization", bearer).param("afterMessageId", cursor).param("size", "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.messages.length()").value(2))
                .andExpect(jsonPath("$.messages[0].messageId").value(savedMessages.get(95).getId().intValue()))
                .andExpect(jsonPath("$.nextCursor").value(savedMessages.get(96).getId().intValue()))
                .andExpect(jsonPath("$.hasNext").value(true));
        mvc.perform(get(url).header("Authorization", bearer)
                        .param("afterMessageId", cursor).param("beforeMessageId", cursor))
                .andExpect(status().isBadRequest());
        mvc.perform(get(url).header("Authorization", bearer).param("afterMessageId", "-1"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void openApiDocumentsBothCursorDirections() throws Exception {
        MockMvc mvc = MockMvcBuilders.webAppContextSetup(webContext).apply(springSecurity()).build();
        String operation = "$.paths['/api/chat-rooms/{chatRoomId}/messages'].get";
        String examples = operation + ".responses['200'].content['application/json'].examples";

        mvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath(operation + ".parameters[?(@.name == 'beforeMessageId')]").isNotEmpty())
                .andExpect(jsonPath(operation + ".parameters[?(@.name == 'afterMessageId')]").isNotEmpty())
                .andExpect(jsonPath(examples + ".latestOrBefore.value.nextCursor").value(71))
                .andExpect(jsonPath(examples + ".afterReconnect.value.nextCursor").value(128));
    }

    private List<Long> idsBetween(int start, int end) {
        return savedMessages.subList(start, end).stream().map(ChatMessage::getId).toList();
    }

    private List<Long> messageIds(ChatMessageListResponse response) {
        return response.messages().stream()
                .map(message -> message.messageId())
                .toList();
    }
}