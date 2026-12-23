package com.giut.server.chat.service;

import com.giut.server.chat.dto.response.ChatMessageResponse;
import com.giut.server.chat.entity.ChatMessage;
import com.giut.server.chat.entity.ChatRoomMember;
import com.giut.server.chat.security.ChatBlockPolicy;
import com.giut.server.global.exception.ForbiddenException;
import com.giut.server.user.repository.UserRepository;
import com.giut.server.chat.event.ChatMessageEvent;
import com.giut.server.chat.repository.ChatMessageRepository;
import com.giut.server.chat.repository.ChatRoomMemberRepository;
import com.giut.server.chat.repository.ChatRoomRepository;
import com.giut.server.chat.entity.ChatRoom;
import com.giut.server.global.exception.ResourceNotFoundException;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class ChatMessageCreator {

    private final ChatMessageRepository chatMessageRepository;
    private final ChatRoomRepository chatRoomRepository;
    private final ChatRoomMemberRepository chatRoomMemberRepository;
    private final ApplicationEventPublisher eventPublisher;
    private final UserRepository userRepository;
    private final ChatBlockPolicy chatBlockPolicy;

    @Transactional(propagation = Propagation.REQUIRES_NEW, isolation = Isolation.READ_COMMITTED)
    public ChatMessageResponse create(
            Long chatRoomId,
            Long senderId,
            Long participantId,
            String clientMessageId,
            String content
    ) {
        ChatRoom.Type type = chatRoomRepository.findTypeById(chatRoomId)
                .orElseThrow(() -> new ResourceNotFoundException("채팅방을 찾을 수 없습니다."));
        if (type == ChatRoom.Type.PERSONAL) {
            chatRoomMemberRepository.findFirstByChatRoomIdAndUserIdNot(chatRoomId, senderId)
                    .ifPresent(other -> {
                        // UserBlockService takes the same two user locks in ascending order.
                        lockUser(Math.min(senderId, other.getUserId()));
                        lockUser(Math.max(senderId, other.getUserId()));
                    });
        }
        ChatRoom room = chatRoomRepository.findByIdForUpdate(chatRoomId)
                .filter(candidate -> candidate.getStatus() == ChatRoom.Status.ACTIVE)
                .orElseThrow(() -> new ResourceNotFoundException("채팅방을 찾을 수 없습니다."));
        ChatRoomMember participant = chatRoomMemberRepository.findByChatRoomIdAndUserId(chatRoomId, senderId)
                .filter(member -> member.getLeftAt() == null && member.getId().equals(participantId))
                .orElseThrow(() -> new ForbiddenException("채팅방 참여자만 메시지를 이용할 수 있습니다."));
        chatBlockPolicy.requireRoomCanBeUsed(room, senderId);
        ChatMessage message = chatMessageRepository.saveAndFlush(
                ChatMessage.createText(
                        room.getId(),
                        senderId,
                        clientMessageId,
                        content
                )
        );

        chatRoomMemberRepository.updateLastReadMessageIdIfGreater(
                participant.getId(),
                message.getId()
        );

        ChatMessageResponse response = ChatMessageResponse.from(message);
        eventPublisher.publishEvent(new ChatMessageEvent(response));
        return response;
    }
    private void lockUser(Long userId) {
        userRepository.findByIdForChat(userId)
                .orElseThrow(() -> new ResourceNotFoundException("사용자를 찾을 수 없습니다."));
    }
}
