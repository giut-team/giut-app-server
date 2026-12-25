package com.giut.server.notification.service;

import com.giut.server.notification.config.PushProperties;
import com.giut.server.notification.entity.Notification;
import com.giut.server.notification.entity.PushDevice;
import com.giut.server.notification.push.PushGateway;
import com.giut.server.notification.push.PushGateway.PushMessage;
import com.giut.server.notification.push.PushGateway.PushTicket;
import com.giut.server.notification.repository.NotificationRepository;
import com.giut.server.notification.repository.PushDeliveryRepository;
import com.giut.server.notification.repository.PushDeviceRepository;
import com.giut.server.notification.service.PushDeliveryStore.ClaimedPush;
import com.giut.server.user.entity.User;
import com.giut.server.user.repository.UserRepository;
import org.hibernate.resource.jdbc.spi.StatementInspector;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.Duration;
import java.util.Collections;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.LongAdder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.when;

/**
 * Opt-in 성능 측정: 루프백의 폐기 가능한 MySQL 스키마만 사용한다. 공유·운영 DB를 가리키게 바꾸지 않는다.
 * 실행: GIUT_PERF_MYSQL_TEST=true, 127.0.0.1:33397 root/giut-local-test, DB giut_push_benchmark.
 * 결과 Markdown 경로: GIUT_BENCH_OUT(없으면 출력만).
 *
 * <p>회원 {@value #MEMBERS}명(기기 1대씩)에게 알림을 한 번씩 보내는 대량 발송을 가정하고, 발송 작업자 스레드 1개의 처리량을 잰다.
 * Expo는 응답 지연만 흉내 내는 가짜 gateway로 바꾼다.
 * <ul>
 *   <li>단계별: 100건 한 묶음의 선점·결과 저장 시간과 SQL 실행 수.</li>
 *   <li>전체 흐름: 운영과 같은 2초 주기로 {@code scheduledDispatch}를 호출해 발송 대기를 모두 비우는 시간.
 *       컨텍스트의 자체 발송 주기는 poll-interval=1h로 막아 두고, 측정 시작 시점을 테스트가 정한다.</li>
 * </ul>
 * 로컬 MySQL은 네트워크 왕복이 거의 없으므로 운영(EC2→RDS) 값은 "SQL 수 × 가정한 왕복 시간"을 더해 예상치로만 계산한다.
 */
@EnabledIfEnvironmentVariable(named = "GIUT_PERF_MYSQL_TEST", matches = "true")
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:mysql://127.0.0.1:33397/giut_push_benchmark?useSSL=false&allowPublicKeyRetrieval=true"
                + "&createDatabaseIfNotExist=true",
        "spring.datasource.username=root", "spring.datasource.password=giut-local-test",
        "spring.datasource.driver-class-name=com.mysql.cj.jdbc.Driver",
        "spring.jpa.database-platform=org.hibernate.dialect.MySQLDialect",
        "spring.jpa.hibernate.ddl-auto=create-drop", "spring.flyway.enabled=false",
        "spring.jpa.show-sql=false", "jwt.secret=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
        "DISCORD_ALERT_WEBHOOK_URL=", "DISCORD_SLOW_API_WEBHOOK_URL=",
        "logging.level.org.hibernate.SQL=OFF", "logging.level.org.hibernate.orm.jdbc.bind=OFF",
        "app.ai-extraction.jobs.worker-enabled=false",
        "app.push.worker-enabled=true", "app.push.poll-interval=1h",
        "spring.jpa.properties.hibernate.session_factory.statement_inspector="
                + "com.giut.server.notification.service.PushDispatchMySqlBenchmarkTest$SqlCounter"
})
class PushDispatchMySqlBenchmarkTest {
    private static final int MEMBERS = 10_000;
    private static final int BREAKDOWN_BATCHES = 20;
    private static final long[] EXPO_DELAYS_MILLIS = {0, 300, 1_000};
    private static final double[] RDS_ROUND_TRIP_MILLIS = {0.5, 1.0};
    /** 운영 기본 poll-interval. 묶음 10개를 처리한 뒤 다음 주기까지 평균 절반을 쉰다고 본다. */
    private static final long PRODUCTION_POLL_MILLIS = 2_000;
    private static final int BATCHES_PER_TICK = 10;
    private static final long DRAIN_TIMEOUT_MILLIS = TimeUnit.MINUTES.toMillis(10);
    private static final String DISPATCH_THREAD = "push-dispatch";

    @Autowired UserRepository users;
    @Autowired NotificationRepository notifications;
    @Autowired PushDeviceRepository devices;
    @Autowired PushDeliveryRepository deliveries;
    @Autowired NotificationService notificationService;
    @Autowired PushDeliveryStore store;
    @Autowired PushDispatchWorker worker;
    @Autowired PushProperties properties;
    @Autowired TransactionTemplate transactions;
    @Autowired JdbcTemplate jdbc;
    @MockitoBean PushGateway gateway;

    private volatile long expoDelayMillis;
    private final AtomicLong ticketIds = new AtomicLong();
    private final Map<Long, LongAdder> fakeDeliveries = new ConcurrentHashMap<>();
    private final List<Long> queueAgesMillis = Collections.synchronizedList(new ArrayList<>());
    private volatile Instant enqueuedAt;

    @AfterEach
    void cleanUp() {
        deliveries.deleteAllInBatch();
        notifications.deleteAllInBatch();
        devices.deleteAllInBatch();
        users.deleteAllInBatch();
    }

    @Test
    void measurePushDispatchThroughputOnMySql() throws Exception {
        when(gateway.send(anyList())).thenAnswer(invocation -> fakeExpo(invocation.getArgument(0)));
        List<Long> memberIds = seedMembers();
        int batchSize = properties.batchSize();

        StringBuilder report = new StringBuilder();
        report.append("## 푸시 발송 처리량 (MySQL ").append(jdbc.queryForObject("SELECT VERSION()", String.class))
                .append(")\n\n- 회원 ").append(MEMBERS).append("명, 기기 1대씩, 알림 1건씩 = 발송 대기 ").append(MEMBERS)
                .append("건\n- 발송 작업자 스레드 1개, 묶음 크기 ").append(batchSize)
                .append("건, Expo는 응답 지연만 흉내 내는 가짜 gateway\n")
                .append("- 대기 시간: 모든 건에 공통으로 적용한 생성 요청 시각부터 가짜 Expo 호출 시작까지 (생성·선점 처리 포함)\n")
                .append("- SQL 수는 Hibernate statement 수이며 JdbcTemplate 검증 쿼리는 제외\n\n");

        Breakdown breakdown = measureBreakdown(memberIds, batchSize, report);
        report.append("\n### 전체 흐름: 발송 대기 ").append(MEMBERS).append("건을 비우는 시간 (2초 주기)\n\n")
                .append("| Expo 지연 | 시간(s) | 처리량(건/s) | SQL 수 | 대기 p95(ms) | 중복 | 실패 |\n|---:|---:|---:|---:|---:|---:|---:|\n");
        for (long delay : EXPO_DELAYS_MILLIS) {
            report.append(measureDrain(memberIds, delay));
        }
        appendProjection(report, breakdown, batchSize);

        System.out.println("BENCH_RESULT\n" + report);
        String out = System.getenv("GIUT_BENCH_OUT");
        if (out != null && !out.isBlank()) {
            Files.writeString(Path.of(out), report.toString());
        }
    }

    private Breakdown measureBreakdown(List<Long> memberIds, int batchSize, StringBuilder report) {
        createPending(memberIds, "breakdown", report);
        double[] claimMs = new double[BREAKDOWN_BATCHES];
        double[] recordMs = new double[BREAKDOWN_BATCHES];
        long claimSql = 0;
        long recordSql = 0;
        for (int i = 0; i < BREAKDOWN_BATCHES; i++) {
            SqlCounter.reset();
            long t0 = System.nanoTime();
            List<ClaimedPush> claimed = store.claim(batchSize, Instant.now());
            long t1 = System.nanoTime();
            claimSql += SqlCounter.ofCurrentThread();
            assertThat(claimed).hasSize(batchSize);

            List<PushTicket> tickets = okTickets(claimed.size());
            SqlCounter.reset();
            long t2 = System.nanoTime();
            store.recordTickets(claimed, tickets, Instant.now());
            long t3 = System.nanoTime();
            recordSql += SqlCounter.ofCurrentThread();

            claimMs[i] = (t1 - t0) / 1e6;
            recordMs[i] = (t3 - t2) / 1e6;
        }
        double claimSqlPerBatch = (double) claimSql / BREAKDOWN_BATCHES;
        double recordSqlPerBatch = (double) recordSql / BREAKDOWN_BATCHES;
        report.append("\n### 단계별: ").append(batchSize).append("건 한 묶음 ").append(BREAKDOWN_BATCHES).append("회\n\n")
                .append("| 단계 | 중앙값(ms) | p95(ms) | 평균(ms) | 묶음당 SQL 수 |\n|---|---:|---:|---:|---:|\n")
                .append(stats("선점 `claim`", claimMs, claimSqlPerBatch))
                .append(stats("결과 저장 `recordTickets`", recordMs, recordSqlPerBatch));
        clearNotifications();
        return new Breakdown(mean(claimMs) + mean(recordMs), claimSqlPerBatch + recordSqlPerBatch);
    }

    private String measureDrain(List<Long> memberIds, long delayMillis) throws InterruptedException {
        fakeDeliveries.clear();
        queueAgesMillis.clear();
        createPending(memberIds, "drain-" + delayMillis, null);
        expoDelayMillis = delayMillis;
        SqlCounter.reset();
        ScheduledExecutorService schedule = Executors.newSingleThreadScheduledExecutor();
        long start = System.nanoTime();
        try {
            // 운영의 @Scheduled(initialDelay=poll-interval, fixedDelay=poll-interval)와 같은 방식으로 호출한다.
            schedule.scheduleWithFixedDelay(worker::scheduledDispatch, PRODUCTION_POLL_MILLIS, PRODUCTION_POLL_MILLIS,
                    TimeUnit.MILLISECONDS);
            long deadline = System.currentTimeMillis() + DRAIN_TIMEOUT_MILLIS;
            while (unfinished() > 0) {
                assertThat(System.currentTimeMillis()).as("발송 대기가 제한 시간 안에 비워져야 한다").isLessThan(deadline);
                Thread.sleep(50);
            }
        } finally {
            schedule.shutdownNow();
        }
        double seconds = (System.nanoTime() - start) / 1e9;
        long workerSql = SqlCounter.ofThread(DISPATCH_THREAD);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM push_deliveries WHERE status = 'SENT'", Long.class))
                .as("모든 발송이 성공으로 끝나야 처리량이 의미가 있다").isEqualTo(MEMBERS);
        long failures = jdbc.queryForObject("SELECT COUNT(*) FROM push_deliveries WHERE status = 'FAILED'", Long.class);
        long duplicates = fakeDeliveries.values().stream().mapToLong(count -> Math.max(0, count.sum() - 1)).sum();
        assertThat(fakeDeliveries).hasSize(MEMBERS);
        assertThat(queueAgesMillis).hasSize(MEMBERS);
        assertThat(duplicates).as("가짜 Expo 중복 요청").isZero();
        assertThat(failures).as("최종 실패 건수").isZero();
        List<Long> sortedAges = new ArrayList<>(queueAgesMillis);
        Collections.sort(sortedAges);
        long ageP95 = sortedAges.get((int) Math.ceil(sortedAges.size() * .95) - 1);
        clearNotifications();
        return String.format("| %d ms | %.1f | %.0f | %d | %d | %d | %d |%n",
                delayMillis, seconds, MEMBERS / seconds, workerSql, ageP95, duplicates, failures);
    }

    private void appendProjection(StringBuilder report, Breakdown breakdown, int batchSize) {
        report.append("\n### 운영 예상 (계산값, 측정 아님)\n\n")
                .append("묶음 시간 = 로컬 측정 ").append(String.format("%.1f", breakdown.localMillis()))
                .append("ms + SQL ").append(String.format("%.0f", breakdown.sqlCount()))
                .append("회 × RDS 왕복 + Expo 응답 지연. 묶음 ").append(BATCHES_PER_TICK)
                .append("개마다 다음 주기까지 평균 ").append(PRODUCTION_POLL_MILLIS / 2).append("ms를 쉰다고 본다.\n\n")
                .append("| RDS 왕복 | Expo 응답 지연 | 묶음 시간(ms) | 처리량(건/s) | 1만 건 소요(s) |\n|---:|---:|---:|---:|---:|\n");
        for (double roundTrip : RDS_ROUND_TRIP_MILLIS) {
            for (long delay : EXPO_DELAYS_MILLIS) {
                double batchMillis = breakdown.localMillis() + breakdown.sqlCount() * roundTrip + delay;
                double cycleMillis = BATCHES_PER_TICK * batchMillis + PRODUCTION_POLL_MILLIS / 2.0;
                double perSecond = BATCHES_PER_TICK * batchSize / (cycleMillis / 1000);
                report.append(String.format("| %.1f ms | %d ms | %.0f | %.0f | %.0f |%n",
                        roundTrip, delay, batchMillis, perSecond, MEMBERS / perSecond));
            }
        }
    }

    private List<Long> seedMembers() {
        Instant now = Instant.now();
        List<User> members = new ArrayList<>(MEMBERS);
        for (int i = 0; i < MEMBERS; i++) {
            members.add(User.createOAuthUser("push-bench-" + i + "@example.com", "벤치" + i, User.OAuthProvider.KAKAO,
                    "push-bench-" + i));
        }
        List<User> saved = users.saveAll(members);
        List<PushDevice> memberDevices = new ArrayList<>(MEMBERS);
        for (User member : saved) {
            memberDevices.add(PushDevice.register(member, "bench-install-" + member.getId(),
                    "ExponentPushToken[bench-" + member.getId() + "]", PushDevice.Platform.ANDROID, null, now));
        }
        devices.saveAll(memberDevices);
        return saved.stream().map(User::getId).toList();
    }

    /** 대량 발송 한 번을 원인 트랜잭션 하나로 만든다. report가 있으면 그 생성 시간도 적는다. */
    private void createPending(List<Long> memberIds, String run, StringBuilder report) {
        List<NotificationCommand> commands = memberIds.stream()
                .map(id -> new NotificationCommand(id, Notification.Type.SYSTEM, "새 공모전 소식", "관심 분야 공모전이 열렸어요.",
                        "/competitions/1", Map.of("competitionId", 1), run + "-" + id))
                .toList();
        SqlCounter.reset();
        long start = System.nanoTime();
        enqueuedAt = Instant.now();
        Integer created = transactions.execute(status -> notificationService.createAll(commands, enqueuedAt));
        double seconds = (System.nanoTime() - start) / 1e9;
        assertThat(created).isEqualTo(MEMBERS);
        if (report != null) {
            report.append(String.format("- 알림 %d건과 발송 대기 생성(`createAll`, 원인 트랜잭션 1개): %.1fs, SQL %d회%n",
                    MEMBERS, seconds, SqlCounter.ofCurrentThread()));
        }
    }

    private void clearNotifications() {
        deliveries.deleteAllInBatch();
        notifications.deleteAllInBatch();
    }

    private long unfinished() {
        return jdbc.queryForObject("SELECT COUNT(*) FROM push_deliveries WHERE status IN ('PENDING', 'SENDING')",
                Long.class);
    }

    private List<PushTicket> fakeExpo(List<PushMessage> messages) throws InterruptedException {
        long age = Math.max(0, Duration.between(enqueuedAt, Instant.now()).toMillis());
        for (PushMessage message : messages) {
            Long notificationId = ((Number) message.data().get("notificationId")).longValue();
            fakeDeliveries.computeIfAbsent(notificationId, ignored -> new LongAdder()).increment();
            queueAgesMillis.add(age);
        }
        if (expoDelayMillis > 0) {
            Thread.sleep(expoDelayMillis);
        }
        return okTickets(messages.size());
    }

    private List<PushTicket> okTickets(int count) {
        List<PushTicket> tickets = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            tickets.add(PushTicket.ok("bench-ticket-" + ticketIds.incrementAndGet()));
        }
        return tickets;
    }

    private static String stats(String name, double[] ms, double sqlPerBatch) {
        double[] sorted = ms.clone();
        Arrays.sort(sorted);
        double median = sorted[sorted.length / 2];
        double p95 = sorted[(int) Math.ceil(sorted.length * 0.95) - 1];
        return String.format("| %s | %.1f | %.1f | %.1f | %.0f |%n", name, median, p95, mean(ms), sqlPerBatch);
    }

    private static double mean(double[] values) {
        return Arrays.stream(values).average().orElse(0);
    }

    private record Breakdown(double localMillis, double sqlCount) {
    }

    /** Hibernate가 실행하는 SQL을 스레드 이름별로 센다. JdbcTemplate으로 실행한 SQL은 세지 않는다. */
    public static final class SqlCounter implements StatementInspector {
        private static final Map<String, LongAdder> BY_THREAD = new ConcurrentHashMap<>();

        @Override
        public String inspect(String sql) {
            BY_THREAD.computeIfAbsent(Thread.currentThread().getName(), name -> new LongAdder()).increment();
            return sql;
        }

        static void reset() {
            BY_THREAD.clear();
        }

        static long ofCurrentThread() {
            return ofThread(Thread.currentThread().getName());
        }

        static long ofThread(String name) {
            LongAdder adder = BY_THREAD.get(name);
            return adder == null ? 0 : adder.sum();
        }
    }
}
