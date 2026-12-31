package com.giut.server.chat.event;

import com.giut.server.chat.dto.request.SendChatMessageRequest;
import com.giut.server.chat.dto.response.ChatMessageResponse;
import com.giut.server.chat.entity.ChatRoom;
import com.giut.server.chat.entity.ChatRoomMember;
import com.giut.server.chat.repository.ChatRoomMemberRepository;
import com.giut.server.chat.repository.ChatRoomRepository;
import com.giut.server.chat.service.ChatService;
import com.giut.server.chat.service.PersonalChatRoomCreator;
import com.giut.server.competition.entity.Competition;
import com.giut.server.competition.repository.CompetitionRepository;
import com.giut.server.notification.entity.Notification;
import com.giut.server.notification.repository.NotificationRepository;
import com.giut.server.notification.service.NotificationService;
import com.giut.server.team.entity.Team;
import com.giut.server.team.repository.TeamRepository;
import com.giut.server.user.entity.User;
import com.giut.server.user.repository.UserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:chat_first_message_push;MODE=MySQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.username=sa", "spring.datasource.password=",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.jpa.database-platform=org.hibernate.dialect.H2Dialect",
        "spring.jpa.hibernate.ddl-auto=create-drop", "spring.flyway.enabled=false",
        "jwt.secret=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
        "DISCORD_ALERT_WEBHOOK_URL=", "DISCORD_SLOW_API_WEBHOOK_URL=",
        "app.ai-extraction.jobs.worker-enabled=false", "app.push.worker-enabled=false"
})
class ChatFirstMessagePushPersistenceTest {

    @Autowired ChatService chat;
    @Autowired ChatRoomRepository rooms;
    @Autowired ChatRoomMemberRepository members;
    @Autowired UserRepository users;
    @Autowired CompetitionRepository competitions;
    @Autowired TeamRepository teams;
    @Autowired NotificationRepository notifications;
    @Autowired NotificationService notificationService;
    @Autowired PersonalChatRoomCreator personalRooms;
    @Autowired @Qualifier("chatPushExecutor") ThreadPoolTaskExecutor pushExecutor;

    @Test
    void onlyTheVeryFirstPersonalMessageIsPushedEvenIfItWasDeleted() throws Exception {
        User sender = user("민재");
        User recipient = user("서연");
        ChatRoom room = personalRooms.create(sender.getId(), recipient.getId());

        var first = send(sender, room, "😀".repeat(101));
        chat.deleteMessage(sender.getId(), room.getId(), first.messageId());
        send(sender, room, "두 번째");
        send(recipient, room, "답장");

        assertThat(pushesOf(room)).singleElement().satisfies(push -> {
            assertThat(push.getUser().getId()).isEqualTo(recipient.getId());
            assertThat(push.getTitle()).isEqualTo("민재");
            assertThat(push.getBody()).isEqualTo("😀".repeat(100));
            assertThat(push.getPayload()).isEqualTo("{\"chatRoomId\":" + room.getId() + "}");
        });
        assertThat(notificationService.unreadCount(recipient.getId())).isZero();
    }

    @Test
    void firstTeamMessageIsPushedToEveryoneStillInTheRoomExceptTheSender() throws Exception {
        User sender = user("민재");
        User teammate = user("서연");
        User left = user("지훈");
        Competition competition = competitions.saveAndFlush(Competition.create("공모전",
                Competition.Category.WEB_MOBILE_IT, "주최", "대학생", "소개", null, null,
                Competition.PublicationStatus.PUBLISHED, Competition.VerificationStatus.MANUALLY_VERIFIED, sender));
        Team team = teams.saveAndFlush(Team.create(competition, sender, "기웃팀", null, Team.ActivityMode.ONLINE,
                (short) 5, (short) 1, Team.MeetingPlace.ANYWHERE));
        ChatRoom room = rooms.saveAndFlush(ChatRoom.createTeamRoom(team.getId()));
        join(room, sender);
        join(room, teammate);
        ChatRoomMember leftMember = join(room, left);
        leftMember.leave();
        members.saveAndFlush(leftMember);

        send(sender, room, "내일 회의 어때?");

        assertThat(pushesOf(room)).singleElement().satisfies(push -> {
            assertThat(push.getUser().getId()).isEqualTo(teammate.getId());
            assertThat(push.getTitle()).isEqualTo("기웃팀");
            assertThat(push.getBody()).isEqualTo("민재: 내일 회의 어때?");
        });
    }

    private ChatMessageResponse send(User sender, ChatRoom room, String content) {
        return chat.sendMessage(sender.getId(), room.getId(),
                new SendChatMessageRequest(UUID.randomUUID().toString(), content));
    }

    private List<Notification> pushesOf(ChatRoom room) throws Exception {
        // 작업 스레드가 하나라, 빈 작업이 끝나면 앞의 푸시 저장도 모두 끝난 것이다.
        pushExecutor.submit(() -> { }).get(10, TimeUnit.SECONDS);
        return notifications.findAll().stream()
                .filter(notification -> ("/chat-rooms/" + room.getId()).equals(notification.getActionPath())).toList();
    }

    private ChatRoomMember join(ChatRoom room, User user) {
        return members.saveAndFlush(ChatRoomMember.join(room.getId(), user.getId()));
    }

    private User user(String nickname) {
        String id = UUID.randomUUID().toString();
        return users.saveAndFlush(User.createOAuthUser(id + "@example.com", nickname, User.OAuthProvider.KAKAO, id));
    }
}
