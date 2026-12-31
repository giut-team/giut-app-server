package com.giut.server.chat.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

@Configuration(proxyBeanMethods = false)
public class ChatPushConfig {

    /** 메시지를 보낸 요청이 DB 연결을 쥔 채 푸시 저장을 기다리지 않게 따로 처리한다. */
    @Bean(defaultCandidate = false)
    ThreadPoolTaskExecutor chatPushExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(1);
        executor.setMaxPoolSize(1);
        executor.setQueueCapacity(256);
        executor.setThreadNamePrefix("chat-push-");
        // 배포로 서버가 내려갈 때 대기 중인 푸시를 저장하고 끝낸다.
        executor.setWaitForTasksToCompleteOnShutdown(true);
        executor.setAwaitTerminationSeconds(5);
        return executor;
    }
}
