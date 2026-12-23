package com.giut.server.chat.repository;

import com.giut.server.chat.entity.ChatRoom;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.QueryHints;
import jakarta.persistence.QueryHint;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import jakarta.persistence.LockModeType;

import java.util.Optional;

public interface ChatRoomRepository extends JpaRepository<ChatRoom, Long> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @QueryHints(@QueryHint(name = "jakarta.persistence.lock.timeout", value = "0"))
    @Query("select room from ChatRoom room where room.id = :roomId")
    Optional<ChatRoom> findByIdForUpdate(@Param("roomId") Long roomId);

    @Lock(LockModeType.PESSIMISTIC_READ)
    @QueryHints(@QueryHint(name = "jakarta.persistence.lock.timeout", value = "0"))
    @Query("select room from ChatRoom room where room.id = :roomId")
    Optional<ChatRoom> findByIdForSync(@Param("roomId") Long roomId);

    @Query("select room.type from ChatRoom room where room.id = :roomId")
    Optional<ChatRoom.Type> findTypeById(@Param("roomId") Long roomId);

    Optional<ChatRoom> findByTeamIdAndType(Long teamId, ChatRoom.Type type);

    Optional<ChatRoom> findByPersonalChatKey(String personalChatKey);
}
