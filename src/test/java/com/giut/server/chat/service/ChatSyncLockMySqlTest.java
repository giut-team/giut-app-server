package com.giut.server.chat.service;

import com.giut.server.chat.entity.ChatRoom;
import com.giut.server.chat.repository.ChatMessageRepository;
import com.giut.server.global.exception.ForbiddenException;
import com.giut.server.user.service.UserBlockService;
import com.giut.server.user.repository.UserBlockRepository;
import com.giut.server.chat.entity.ChatRoomMember;
import com.giut.server.chat.dto.request.SendChatMessageRequest;
import com.giut.server.chat.repository.ChatRoomMemberRepository;
import com.giut.server.user.entity.User;
import com.giut.server.user.repository.UserRepository;
import com.giut.server.global.exception.ResourceNotFoundException;
import org.springframework.dao.PessimisticLockingFailureException;
import com.giut.server.chat.repository.ChatRoomRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@EnabledIfEnvironmentVariable(named = "GIUT_CHAT_SYNC_MYSQL_TEST", matches = "true")
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:mysql://127.0.0.1:33495/giut_chat_sync_lock_test?createDatabaseIfNotExist=true&useSSL=false&allowPublicKeyRetrieval=true",
        "spring.datasource.username=root",
        "spring.datasource.password=",
        "spring.datasource.driver-class-name=com.mysql.cj.jdbc.Driver",
        "spring.jpa.database-platform=org.hibernate.dialect.MySQLDialect",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.flyway.enabled=false",
        "jwt.secret=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
        "DISCORD_ALERT_WEBHOOK_URL=",
        "DISCORD_SLOW_API_WEBHOOK_URL=",
        "app.ai-extraction.jobs.worker-enabled=false",
        "app.push.worker-enabled=false"
})
class ChatSyncLockMySqlTest {
    @Autowired DataSource dataSource;
    @Autowired ChatRoomRepository rooms;
    @Autowired ChatRoomMemberRepository members;
    @Autowired UserRepository users;
    @Autowired ChatService chatService;
    @Autowired ChatMessageCreator messageCreator;
    @Autowired ChatMessageRepository messages;
    @Autowired UserBlockService blockService;
    @Autowired UserBlockRepository blocks;
    private Long roomId;
    private User user;

    @BeforeEach
    void setUp() {
        String unique = UUID.randomUUID().toString();
        user = users.saveAndFlush(User.createOAuthUser(unique + "@example.com", "테스트",
                User.OAuthProvider.KAKAO, unique));
        roomId = rooms.saveAndFlush(ChatRoom.createPersonalRoom(user.getId(), user.getId() + 1)).getId();
        members.saveAndFlush(ChatRoomMember.join(roomId, user.getId()));
    }

    @AfterEach
    void cleanUp() {
        messages.deleteAll();
        blocks.deleteAll();
        members.deleteAll();
        rooms.deleteAll();
        users.deleteAll();
    }

    @Test
    void sharedReadersProceedTogetherAndWriterWaits() throws Exception {
        ExecutorService executor = Executors.newSingleThreadExecutor();
        try (Connection first = dataSource.getConnection(); Connection second = dataSource.getConnection()) {
            first.setAutoCommit(false);
            second.setAutoCommit(false);
            lockRoom(first, "SHARE");
            lockRoom(second, "SHARE");

            Future<?> writer = executor.submit(() -> {
                try (Connection connection = dataSource.getConnection()) {
                    connection.setAutoCommit(false);
                    lockRoom(connection, "UPDATE");
                    connection.commit();
                } catch (Exception exception) {
                    throw new IllegalStateException(exception);
                }
            });
            awaitDatabaseLockWait();
            assertThat(writer.isDone()).isFalse();
            first.commit();
            second.commit();
            writer.get(5, TimeUnit.SECONDS);
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void readerWaitsUntilWriterCommits() throws Exception {
        ExecutorService executor = Executors.newSingleThreadExecutor();
        try (Connection writer = dataSource.getConnection()) {
            writer.setAutoCommit(false);
            lockRoom(writer, "UPDATE");
            Future<?> reader = executor.submit(() -> {
                try (Connection connection = dataSource.getConnection()) {
                    connection.setAutoCommit(false);
                    lockRoom(connection, "SHARE");
                    connection.commit();
                } catch (Exception exception) {
                    throw new IllegalStateException(exception);
                }
            });
            awaitDatabaseLockWait();
            assertThat(reader.isDone()).isFalse();
            writer.commit();
            reader.get(5, TimeUnit.SECONDS);
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void syncFailsFastDuringClosureAndRejectsClosedRoomAfterCommit() throws Exception {
        try (Connection writer = dataSource.getConnection()) {
            writer.setAutoCommit(false);
            try (PreparedStatement statement = writer.prepareStatement(
                    "UPDATE chat_rooms SET status = 'CLOSED' WHERE id = ?")) {
                statement.setLong(1, roomId);
                assertThat(statement.executeUpdate()).isEqualTo(1);
            }
            long start = System.nanoTime();
            assertThatThrownBy(() -> chatService.syncMessages(user.getId(), roomId, 0L, 30))
                    .isInstanceOf(PessimisticLockingFailureException.class);
            assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(3));
            writer.commit();
            assertThatThrownBy(() -> chatService.syncMessages(user.getId(), roomId, 0L, 30))
                    .isInstanceOf(ResourceNotFoundException.class);
        }
    }

    @Test
    void messageSendFailsFastAndSameRequestSucceedsAfterLockRelease() throws Exception {
        SendChatMessageRequest request = new SendChatMessageRequest(UUID.randomUUID().toString(), "재시도");
        try (Connection holder = dataSource.getConnection()) {
            holder.setAutoCommit(false);
            lockRoom(holder, "UPDATE");
            long start = System.nanoTime();
            assertThatThrownBy(() -> chatService.sendMessage(user.getId(), roomId, request))
                    .isInstanceOf(PessimisticLockingFailureException.class);
            assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(3));
            holder.commit();
        }
        var first = chatService.sendMessage(user.getId(), roomId, request);
        var retry = chatService.sendMessage(user.getId(), roomId, request);
        assertThat(retry.messageId()).isEqualTo(first.messageId());
    }

    @Test
    void nonParticipantIsRejectedBeforeTryingToLockRoom() throws Exception {
        try (Connection holder = dataSource.getConnection()) {
            holder.setAutoCommit(false);
            lockRoom(holder, "UPDATE");
            assertThatThrownBy(() -> chatService.syncMessages(user.getId() + 10000, roomId, 0L, 30))
                    .isInstanceOf(ForbiddenException.class);
            holder.rollback();
        }
    }

    @Test
    void sendDoesNotPassConcurrentBlockOrPersistAfterBlock() throws Exception {
        String unique = UUID.randomUUID().toString();
        User other = users.saveAndFlush(User.createOAuthUser(unique + "@example.com", "상대",
                User.OAuthProvider.KAKAO, unique));
        members.saveAndFlush(ChatRoomMember.join(roomId, other.getId()));
        Long participantId = members.findByChatRoomIdAndUserId(roomId, user.getId()).orElseThrow().getId();
        String requestId = UUID.randomUUID().toString();
        try (Connection holder = dataSource.getConnection()) {
            holder.setAutoCommit(false);
            try (PreparedStatement statement = holder.prepareStatement("SELECT id FROM users WHERE id = ? FOR UPDATE")) {
                statement.setLong(1, user.getId());
                statement.executeQuery().close();
            }
            assertThatThrownBy(() -> messageCreator.create(roomId, user.getId(), participantId, requestId, "내용"))
                    .isInstanceOf(PessimisticLockingFailureException.class);
            holder.commit();
        }
        blockService.block(other.getId(), user.getId());
        assertThatThrownBy(() -> messageCreator.create(roomId, user.getId(), participantId, requestId, "내용"))
                .isInstanceOf(ForbiddenException.class);
        assertThat(messages.findBySenderIdAndClientMessageId(user.getId(), requestId)).isEmpty();
    }

    @Test
    void sendDoesNotPassConcurrentLeaveOrPersistAfterLeave() throws Exception {
        Long participantId = members.findByChatRoomIdAndUserId(roomId, user.getId()).orElseThrow().getId();
        String requestId = UUID.randomUUID().toString();
        try (Connection holder = dataSource.getConnection()) {
            holder.setAutoCommit(false);
            lockRoom(holder, "UPDATE");
            try (PreparedStatement statement = holder.prepareStatement(
                    "UPDATE chat_room_members SET left_at = CURRENT_TIMESTAMP WHERE id = ?")) {
                statement.setLong(1, participantId);
                statement.executeUpdate();
            }
            assertThatThrownBy(() -> messageCreator.create(roomId, user.getId(), participantId, requestId, "내용"))
                    .isInstanceOf(PessimisticLockingFailureException.class);
            holder.commit();
        }
        assertThatThrownBy(() -> messageCreator.create(roomId, user.getId(), participantId, requestId, "내용"))
                .isInstanceOf(ForbiddenException.class);
        assertThat(messages.findBySenderIdAndClientMessageId(user.getId(), requestId)).isEmpty();
    }

    private void lockRoom(Connection connection, String mode) throws Exception {
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT id FROM chat_rooms WHERE id = ? FOR " + mode)) {
            statement.setLong(1, roomId);
            try (ResultSet rows = statement.executeQuery()) {
                assertThat(rows.next()).isTrue();
            }
        }
    }

    private void awaitDatabaseLockWait() throws Exception {
        long deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();
        while (System.nanoTime() < deadline) {
            try (Connection connection = dataSource.getConnection();
                 PreparedStatement statement = connection.prepareStatement("""
                         SELECT COUNT(*) FROM performance_schema.data_lock_waits waits
                         JOIN performance_schema.data_locks requested
                           ON requested.ENGINE_LOCK_ID = waits.REQUESTING_ENGINE_LOCK_ID
                         WHERE requested.OBJECT_SCHEMA = DATABASE()
                           AND requested.OBJECT_NAME = 'chat_rooms'
                         """);
                 ResultSet rows = statement.executeQuery()) {
                rows.next();
                if (rows.getInt(1) > 0) return;
            }
            Thread.sleep(25);
        }
        throw new AssertionError("MySQL did not report a wait for a chat room lock");
    }
}
