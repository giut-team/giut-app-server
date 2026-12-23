package com.giut.server.chat.event;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.task.TaskExecutor;
import org.springframework.data.redis.connection.Message;
import org.springframework.data.redis.connection.MessageListener;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.listener.ChannelTopic;
import org.springframework.util.StringUtils;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

import java.util.UUID;

@Slf4j
public class RedisChatMessageRelay implements MessageListener {

    private final String nodeId = UUID.randomUUID().toString();
    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;
    private final ChannelTopic topic;
    private final ChatMessageBroadcaster broadcaster;
    private final TaskExecutor publishExecutor;
    private final Counter publishRejected;
    private final Counter publishFailed;
    private final Counter receiveInvalid;
    private final Counter receiveFailed;

    public RedisChatMessageRelay(StringRedisTemplate redisTemplate, ObjectMapper objectMapper,
            ChannelTopic topic, ChatMessageBroadcaster broadcaster, TaskExecutor publishExecutor,
            MeterRegistry meterRegistry) {
        this.redisTemplate = redisTemplate;
        this.objectMapper = objectMapper;
        this.topic = topic;
        this.broadcaster = broadcaster;
        this.publishExecutor = publishExecutor;
        this.publishRejected = meterRegistry.counter("giut.chat.redis.publish.rejected");
        this.publishFailed = meterRegistry.counter("giut.chat.redis.publish.failed");
        this.receiveInvalid = meterRegistry.counter("giut.chat.redis.receive.invalid");
        this.receiveFailed = meterRegistry.counter("giut.chat.redis.receive.failed");
    }

    public void publish(ChatMessageEvent event) {
        try {
            publishExecutor.execute(() -> publishToRedis(event));
        } catch (org.springframework.core.task.TaskRejectedException exception) {
            publishRejected.increment();
            throw exception;
        }
    }

    private void publishToRedis(ChatMessageEvent event) {
        try {
            RedisEvent redisEvent = new RedisEvent(nodeId, event);
            redisTemplate.convertAndSend(topic.getTopic(), objectMapper.writeValueAsString(redisEvent));
        } catch (RuntimeException exception) {
            // The origin already delivered locally. An ambiguous publish must not be retried.
            publishFailed.increment();
            log.warn("채팅 Redis 발행 실패. messageId={}, cause={}",
                    event.message().messageId(), exception.getClass().getSimpleName());
        }
    }

    @Override
    public void onMessage(Message message, byte[] pattern) {
        RedisEvent redisEvent;
        try {
            redisEvent = objectMapper.readValue(message.getBody(), RedisEvent.class);
        } catch (JacksonException exception) {
            receiveInvalid.increment();
            log.warn("채팅 Redis 이벤트 역직렬화 실패. cause={}", exception.getClass().getSimpleName());
            return;
        }
        if (redisEvent == null || !StringUtils.hasText(redisEvent.origin()) || redisEvent.event() == null
                || redisEvent.event().message() == null || redisEvent.event().message().chatRoomId() == null
                || redisEvent.event().message().messageId() == null) {
            receiveInvalid.increment();
            log.warn("채팅 Redis 이벤트에 필수 정보가 없습니다.");
            return;
        }
        if (nodeId.equals(redisEvent.origin())) {
            return;
        }
        try {
            broadcaster.broadcast(redisEvent.event());
        } catch (RuntimeException exception) {
            receiveFailed.increment();
            log.warn("채팅 Redis 수신 이벤트 전달 실패. messageId={}, cause={}",
                    redisEvent.event().message().messageId(), exception.getClass().getSimpleName());
        }
    }

    record RedisEvent(String origin, ChatMessageEvent event) {
    }
}
