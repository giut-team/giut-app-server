package com.giut.server.chat.event;

import com.giut.server.chat.dto.response.ChatMessageResponse;
import com.giut.server.chat.entity.ChatMessage;
import com.giut.server.chat.entity.ChatRoom;
import com.giut.server.chat.entity.ChatRoomMember;
import com.giut.server.chat.repository.ChatMessageRepository;
import com.giut.server.chat.repository.ChatRoomMemberRepository;
import com.giut.server.chat.repository.ChatRoomRepository;
import com.giut.server.notification.entity.Notification;
import com.giut.server.notification.service.NotificationCommand;
import com.giut.server.notification.service.NotificationService;
import com.giut.server.team.repository.TeamRepository;
import com.giut.server.user.repository.UserRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.task.TaskExecutor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.util.List;
import java.util.Map;

/** 채팅방의 맨 첫 메시지를 보낸 사람을 뺀 참여자에게 푸시로 알린다. 알림함에는 남기지 않는다. */
@Slf4j
@Component
public class ChatFirstMessagePusher {

    private static final int MAX_CONTENT_LENGTH = 100;

    private final ChatMessageRepository messages;
    private final ChatRoomRepository rooms;
    private final ChatRoomMemberRepository members;
    private final UserRepository users;
    private final TeamRepository teams;
    private final NotificationService notifications;
    private final Clock clock;
    private final TransactionTemplate transactions;
    private final TaskExecutor executor;

    public ChatFirstMessagePusher(ChatMessageRepository messages, ChatRoomRepository rooms,
                                  ChatRoomMemberRepository members, UserRepository users, TeamRepository teams,
                                  NotificationService notifications, Clock clock, TransactionTemplate transactions,
                                  @Qualifier("chatPushExecutor") TaskExecutor executor) {
        this.messages = messages;
        this.rooms = rooms;
        this.members = members;
        this.users = users;
        this.teams = teams;
        this.notifications = notifications;
        this.clock = clock;
        this.transactions = transactions;
        this.executor = executor;
    }

    /** 저장은 뒤에서 하고 바로 돌아온다. 저장에 실패하면 그 푸시는 가지 않는다. */
    public void push(ChatMessageResponse message) {
        // 메시지를 삭제해도 같은 이벤트가 온다.
        if (message.status() != ChatMessage.Status.ACTIVE) {
            return;
        }
        executor.execute(() -> {
            try {
                transactions.executeWithoutResult(status -> saveIfFirst(message));
            } catch (RuntimeException exception) {
                log.warn("채팅 푸시 저장 실패. messageId={}, cause={}",
                        message.messageId(), exception.getClass().getSimpleName());
            }
        });
    }

    private void saveIfFirst(ChatMessageResponse message) {
        if (!messages.existsByChatRoomIdAndIdLessThan(message.chatRoomId(), message.messageId())) {
            notifications.createAll(commands(message), clock.instant());
        }
    }

    private List<NotificationCommand> commands(ChatMessageResponse message) {
        ChatRoom room = rooms.findById(message.chatRoomId()).orElseThrow();
        String sender = users.findById(message.senderId()).orElseThrow().getNickname();
        boolean teamRoom = room.getType() == ChatRoom.Type.TEAM;
        String title = teamRoom ? teams.findById(room.getTeamId()).orElseThrow().getName() : sender;
        String content = shorten(message.content());
        String body = teamRoom ? sender + ": " + content : content;
        // 알림을 저장하면 받는 회원 행이 잠기므로 다른 기능과 같이 회원 번호 순서로 저장한다.
        return members.findAllByChatRoomIdAndLeftAtIsNull(room.getId()).stream()
                .map(ChatRoomMember::getUserId)
                .filter(userId -> !userId.equals(message.senderId()))
                .sorted()
                .map(userId -> new NotificationCommand(userId, Notification.Type.CHAT_MESSAGE, title, body,
                        "/chat-rooms/" + room.getId(), Map.of("chatRoomId", room.getId()),
                        Notification.chatMessageKeyPrefix(message.senderId()) + message.messageId() + ":" + userId, true))
                .toList();
    }

    /** 이모지가 반으로 잘리지 않게 글자(코드 포인트) 단위로 자른다. */
    private static String shorten(String content) {
        return content.codePointCount(0, content.length()) <= MAX_CONTENT_LENGTH
                ? content : content.substring(0, content.offsetByCodePoints(0, MAX_CONTENT_LENGTH));
    }
}
