package com.giut.server.notification.service;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutorCompletionService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.LockSupport;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Isolated SQL experiment, not the production worker. Fixed localhost DB and opt-in only. */
@EnabledIfEnvironmentVariable(named = "GIUT_PUSH_COMPARE_MYSQL_TEST", matches = "true")
class PushClaimMySqlComparisonTest {
    private static final String ROOT = "jdbc:mysql://127.0.0.1:33397/?useSSL=false&allowPublicKeyRetrieval=true";
    private static final String DB = "jdbc:mysql://127.0.0.1:33397/giut_push_compare_test?useSSL=false&allowPublicKeyRetrieval=true";
    private static final String PASSWORD = "giut-local-test";
    private static final int RECORDS = 10_000;
    private static final int BATCH = 100;
    private static final int CANDIDATES = 400;
    private static final long ASSUMED_RTT_NANOS = TimeUnit.MILLISECONDS.toNanos(1);

    @Test
    void compareIndividualAndTenIdLocksWithOneAndFourWorkers() throws Exception {
        try (Connection c = connect(ROOT); Statement s = c.createStatement()) {
            s.execute("CREATE DATABASE IF NOT EXISTS giut_push_compare_test");
        }
        try (Connection c = connect(DB); Statement s = c.createStatement()) {
            s.execute("DROP TABLE IF EXISTS benchmark_claims");
            s.execute("CREATE TABLE benchmark_claims (id BIGINT PRIMARY KEY, status VARCHAR(20) NOT NULL, next_attempt_at DATETIME(6) NOT NULL, INDEX idx_due(status,next_attempt_at,id)) ENGINE=InnoDB");
        }
        try {
            for (int workers : new int[]{1, 4}) {
                for (int lockSize : new int[]{1, 10}) {
                    seed();
                    Result result = run(workers, lockSize);
                    System.out.printf("CLAIM_COMPARE workers=%d lockSize=%d rows=%d seconds=%.3f rowsPerSec=%.1f sql=%d elapsedP95Ms=%.1f duplicate=%d%n",
                            workers, lockSize, result.claimed, result.seconds, result.claimed / result.seconds,
                            result.sql, result.p95Millis, result.duplicates);
                    assertThat(result.claimed).isEqualTo(RECORDS);
                    assertThat(result.duplicates).isZero();
                    try (Connection c = connect(DB); Statement s = c.createStatement();
                         ResultSet rs = s.executeQuery("SELECT COUNT(*) FROM benchmark_claims WHERE status='SENT'")) {
                        rs.next();
                        assertThat(rs.getInt(1)).isEqualTo(RECORDS);
                    }
                }
            }
        } finally {
            try (Connection c = connect(DB); Statement s = c.createStatement()) {
                s.execute("DROP TABLE IF EXISTS benchmark_claims");
            }
        }
    }

    @Test
    void primaryKeyBatchCanLockUnrelatedRowWhenOptimizerScansIndex() throws Exception {
        try (Connection c = connect(ROOT); Statement s = c.createStatement()) {
            s.execute("CREATE DATABASE IF NOT EXISTS giut_push_compare_test");
        }
        try (Connection owner = connect(DB); Connection other = connect(DB); Statement setup = owner.createStatement()) {
            setup.execute("DROP TABLE IF EXISTS benchmark_lock_scope");
            setup.execute("CREATE TABLE benchmark_lock_scope (id BIGINT PRIMARY KEY) ENGINE=InnoDB");
            setup.execute("INSERT INTO benchmark_lock_scope VALUES (1), (2), (3)");
            owner.setAutoCommit(false);
            other.setAutoCommit(false);
            try {
                try (Statement explain = owner.createStatement(); ResultSet plan = explain.executeQuery(
                        "EXPLAIN SELECT id FROM benchmark_lock_scope FORCE INDEX(PRIMARY) WHERE id IN (1,2) ORDER BY id FOR UPDATE SKIP LOCKED")) {
                    assertThat(plan.next()).isTrue();
                    String access = plan.getString("type");
                    long rows = plan.getLong("rows");
                    System.out.printf("LOCK_SCOPE_PLAN access=%s rows=%d%n", access, rows);
                    Assumptions.assumeTrue(("index".equalsIgnoreCase(access) || "ALL".equalsIgnoreCase(access)) && rows >= 3,
                            "Optimizer did not choose a full scan of the three-row index; this reproduction is not applicable");
                }
                try (Statement first = owner.createStatement();
                     ResultSet locked = first.executeQuery("SELECT id FROM benchmark_lock_scope FORCE INDEX(PRIMARY) WHERE id IN (1,2) ORDER BY id FOR UPDATE SKIP LOCKED")) {
                    while (locked.next()) { /* keep locks until rollback */ }
                }
                // With this small table MySQL 8.4 can scan the whole primary index even with FORCE INDEX.
                assertThatThrownBy(() -> {
                    try (Statement second = other.createStatement()) {
                        second.executeQuery("SELECT id FROM benchmark_lock_scope WHERE id=3 FOR UPDATE NOWAIT");
                    }
                }).isInstanceOf(SQLException.class).satisfies(error ->
                        assertThat(((SQLException) error).getErrorCode()).isEqualTo(3572));
            } finally {
                try {
                    other.rollback();
                } finally {
                    try {
                        owner.rollback();
                    } finally {
                        setup.execute("DROP TABLE IF EXISTS benchmark_lock_scope");
                    }
                }
            }
        }
    }

    private static void seed() throws Exception {
        try (Connection c = connect(DB); Statement s = c.createStatement()) {
            s.executeUpdate("DELETE FROM benchmark_claims");
            try (PreparedStatement insert = c.prepareStatement("INSERT INTO benchmark_claims VALUES (?, 'PENDING', NOW(6))")) {
                for (int i = 1; i <= RECORDS; i++) {
                    insert.setInt(1, i);
                    insert.addBatch();
                    if (i % 500 == 0) insert.executeBatch();
                }
            }
        }
    }

    private static Result run(int workers, int lockSize) throws Exception {
        var pool = Executors.newFixedThreadPool(workers);
        var start = new CountDownLatch(1);
        var total = new AtomicInteger();
        var sql = new AtomicLong();
        List<Long> claimed = Collections.synchronizedList(new ArrayList<>());
        List<Long> ages = Collections.synchronizedList(new ArrayList<>());
        long started = System.nanoTime();
        try {
            List<Callable<Void>> tasks = new ArrayList<>();
            for (int i = 0; i < workers; i++) {
                tasks.add(() -> {
                    start.await();
                    try (Connection c = connect(DB)) {
                        c.setTransactionIsolation(Connection.TRANSACTION_REPEATABLE_READ);
                        c.setAutoCommit(false);
                        while (total.get() < RECORDS && !Thread.currentThread().isInterrupted()) {
                            List<Long> candidates = new ArrayList<>();
                            pause();
                            sql.incrementAndGet();
                            try (PreparedStatement q = c.prepareStatement("SELECT id FROM benchmark_claims WHERE status='PENDING' AND next_attempt_at <= NOW(6) ORDER BY next_attempt_at,id LIMIT " + CANDIDATES);
                                 ResultSet rs = q.executeQuery()) {
                                while (rs.next()) candidates.add(rs.getLong(1));
                            }
                            List<Long> thisBatch = new ArrayList<>();
                            for (int offset = 0; offset < candidates.size() && thisBatch.size() < BATCH; offset += lockSize) {
                                int end = Math.min(candidates.size(), offset + Math.min(lockSize, BATCH - thisBatch.size()));
                                List<Long> ids = candidates.subList(offset, end);
                                String placeholders = IntStream.range(0, ids.size()).mapToObj(x -> "?").collect(Collectors.joining(","));
                                pause();
                                sql.incrementAndGet();
                                try (PreparedStatement q = c.prepareStatement("SELECT id,status FROM benchmark_claims FORCE INDEX(PRIMARY) WHERE id IN (" + placeholders + ") ORDER BY id FOR UPDATE SKIP LOCKED")) {
                                    for (int n = 0; n < ids.size(); n++) q.setLong(n + 1, ids.get(n));
                                    try (ResultSet rs = q.executeQuery()) {
                                        while (rs.next()) if ("PENDING".equals(rs.getString(2))) thisBatch.add(rs.getLong(1));
                                    }
                                }
                            }
                            for (Long id : thisBatch) {
                                pause();
                                sql.incrementAndGet();
                                try (PreparedStatement update = c.prepareStatement("UPDATE benchmark_claims SET status='SENT' WHERE id=?")) {
                                    update.setLong(1, id);
                                    assertThat(update.executeUpdate()).isEqualTo(1);
                                }
                            }
                            c.commit();
                            long age = System.nanoTime() - started;
                            for (Long id : thisBatch) { claimed.add(id); ages.add(age); }
                            total.addAndGet(thisBatch.size());
                            if (thisBatch.isEmpty()) Thread.sleep(1);
                        }
                    }
                    return null;
                });
            }
            var completion = new ExecutorCompletionService<Void>(pool);
            tasks.forEach(completion::submit);
            start.countDown();
            for (int i = 0; i < workers; i++) {
                var finished = completion.poll(5, TimeUnit.MINUTES);
                if (finished == null) throw new java.util.concurrent.TimeoutException("push comparison workers timed out");
                finished.get();
            }
            double seconds = (System.nanoTime() - started) / 1e9;
            Set<Long> unique = new HashSet<>(claimed);
            List<Long> sorted = new ArrayList<>(ages);
            Collections.sort(sorted);
            return new Result(claimed.size(), sql.get(), seconds,
                    sorted.get((int) Math.ceil(sorted.size() * .95) - 1) / 1e6,
                    claimed.size() - unique.size());
        } finally {
            pool.shutdownNow();
            if (!pool.awaitTermination(30, TimeUnit.SECONDS)) {
                throw new IllegalStateException("push comparison workers did not stop");
            }
        }
    }

    private static void pause() { LockSupport.parkNanos(ASSUMED_RTT_NANOS); }
    private static Connection connect(String url) throws Exception { return DriverManager.getConnection(url, "root", PASSWORD); }
    private record Result(int claimed, long sql, double seconds, double p95Millis, int duplicates) {}
}
