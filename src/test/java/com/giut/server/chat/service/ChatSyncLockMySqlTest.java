package com.giut.server.chat.service;

import com.giut.server.chat.entity.ChatRoom;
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
    private Long roomId;

    @BeforeEach
    void setUp() {
        roomId = rooms.saveAndFlush(ChatRoom.createPersonalRoom(
                Math.abs(UUID.randomUUID().getMostSignificantBits()), 1L)).getId();
    }

    @AfterEach
    void cleanUp() {
        rooms.deleteAll();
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
