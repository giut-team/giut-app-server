package com.giut.server.global.apicheck;

import com.giut.server.auth.security.JwtProvider;
import com.giut.server.chat.repository.ChatRoomMemberRepository;
import com.giut.server.competition.entity.Competition;
import com.giut.server.competition.entity.CompetitionScrap;
import com.giut.server.notification.entity.Notification;
import com.giut.server.performance.PerformanceDataSeedService;
import com.giut.server.performance.PerformanceSeedProperties;
import com.giut.server.performance.PerformanceSeedResult;
import com.giut.server.profile.entity.ActivityHistory;
import com.giut.server.profile.entity.PortfolioItem;
import com.giut.server.profile.entity.UserProfile;
import com.giut.server.team.entity.Team;
import com.giut.server.team.entity.TeamScrap;
import com.giut.server.team.repository.TeamRepository;
import com.giut.server.user.entity.User;
import com.giut.server.user.entity.UserBlock;
import com.giut.server.user.repository.UserRepository;
import jakarta.persistence.EntityManager;
import jakarta.servlet.Filter;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.core.Ordered;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Schemathesis로 조회 API를 호출해 500이 나는 요청을 찾는다. 바뀐 파일과 같은 도메인의 API만 검사한다.
 * 실행: RUN_API_CHECK=true, 127.0.0.1:33397 root/giut-local-test의 폐기용 MySQL, uvx. Gradle은 환경변수가 바뀐 것을
 * 모르므로 --rerun을 붙인다.
 * API_CHECK_CHANGED_FILES(줄마다 파일 하나)가 없으면 전체를 검사한다. 공유·운영 DB를 가리키게 바꾸지 않는다.
 */
@EnabledIfEnvironmentVariable(named = "RUN_API_CHECK", matches = "true")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "server.address=127.0.0.1",
        "spring.datasource.url=jdbc:mysql://127.0.0.1:33397/giut_api_check_test?useSSL=false&allowPublicKeyRetrieval=true&createDatabaseIfNotExist=true",
        "spring.datasource.username=root", "spring.datasource.password=giut-local-test",
        "spring.datasource.driver-class-name=com.mysql.cj.jdbc.Driver",
        "spring.jpa.database-platform=org.hibernate.dialect.MySQLDialect",
        "spring.jpa.hibernate.ddl-auto=create-drop", "spring.flyway.enabled=false",
        "spring.jpa.show-sql=false", "jwt.secret=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
        "jwt.expiration-time=3600000", "jwt.refresh-expiration-time=1209600000",
        "DISCORD_ALERT_WEBHOOK_URL=", "DISCORD_SLOW_API_WEBHOOK_URL=",
        "DISCORD_PROFILE_REPORT_WEBHOOK_URL=", "DISCORD_EXTRACTION_FAILURE_WEBHOOK_URL=",
        "app.ai-extraction.jobs.worker-enabled=false", "app.push.worker-enabled=false",
        "app.chat.redis.enabled=false", "logging.level.org.hibernate.SQL=OFF"
})
class ApiSchemaCheckTest {

    private static final String SCHEMATHESIS = "schemathesis@4.36.5";
    private static final Path WORK = Path.of("build", "reports", "api-check").toAbsolutePath();
    /** 바뀌었을 때 자기 API만 검사할 도메인. 회원(user)이나 공통 코드처럼 여러 도메인이 쓰는 패키지는 넣지 않는다. */
    private static final Pattern DOMAIN_FILE = Pattern.compile(
            "src/main/java/com/giut/server/(chat|competition|notification|profile|team)/.+");

    @LocalServerPort int port;
    @Autowired @Qualifier("requestMappingHandlerMapping") RequestMappingHandlerMapping mappings;
    @Autowired PerformanceDataSeedService seedService;
    @Autowired JwtProvider jwt;
    @Autowired EntityManager em;
    @Autowired TransactionTemplate tx;
    @Autowired UserRepository users;
    @Autowired TeamRepository teams;
    @Autowired ChatRoomMemberRepository chatMembers;

    @Test
    void readApisOfChangedDomainsNeverReturnServerError() throws Exception {
        Set<String> targets = targets(System.getenv("API_CHECK_CHANGED_FILES"));
        Files.createDirectories(WORK);
        PerformanceSeedResult seed = seedService.generate(new PerformanceSeedProperties(
                true, PerformanceSeedProperties.REQUIRED_CONFIRMATION, "api-check", 5, 3, 2, 3, 30, 50));
        Files.writeString(WORK.resolve("schemathesis.toml"), tx.execute(status -> prepareData(seed.competitionId())));
        String token = jwt.generateAccessToken(user(1));

        List<String> command = new ArrayList<>(List.of("uvx", SCHEMATHESIS, "run",
                "http://127.0.0.1:" + port + "/v3/api-docs", "--header", "Authorization: Bearer " + token,
                "--checks", "not_a_server_error", "--mode", "positive", "--phases", "examples,coverage,fuzzing",
                "--max-examples", "30", "--seed", "1", "--workers", "4", "--request-timeout", "20", "--no-color"));
        targets.forEach(target -> command.addAll(List.of("--include-name", target)));
        Path result = WORK.resolve("result.txt");
        Files.writeString(result, "검사하는 조회 API %d개%n%s%n%n".formatted(targets.size(), String.join("\n", targets)));
        int exitCode = new ProcessBuilder(command).directory(WORK.toFile()).redirectErrorStream(true)
                .redirectOutput(ProcessBuilder.Redirect.appendTo(result.toFile())).start().waitFor();

        assertThat(exitCode).as("500이 난 조회 API가 있거나 검사를 끝내지 못했다. 자세한 내용은 " + result + "에 있다").isZero();
        assertThat(result).as("고른 API가 Swagger 문서에 모두 있어야 한다").content().contains("Selected: " + targets.size() + "/");
    }

    /** 조회할 데이터를 만들고, 그 데이터의 실제 ID를 넣어 호출하게 하는 Schemathesis 설정을 돌려준다. */
    private String prepareData(Long competitionId) {
        User me = user(1);
        User other = user(2);
        User blocked = user(3);
        Long myItemId = saveProfile(me);
        Long otherItemId = saveProfile(other);
        saveProfile(blocked);
        Team myTeam = teamOf(me);
        em.persist(CompetitionScrap.create(me, em.find(Competition.class, competitionId)));
        em.persist(TeamScrap.create(me, teamOf(other)));
        em.persist(UserBlock.create(me, blocked));
        em.persist(Notification.create(me, Notification.Type.SYSTEM, "알림", "내용", "/teams/1", null,
                "api-check", false, Instant.now()));
        Long chatRoomId = chatMembers.findAllByUserIdAndLeftAtIsNull(me.getId()).getFirst().getChatRoomId();
        return """
                [generation]
                with-security-parameters = false

                # 토큰이 거절되면 API에 닿지 않아 500도 나지 않는다. 통과로 보지 않게 한다.
                [warnings]
                fail-on = ["missing_auth"]

                [parameters]
                "path.competitionId" = %1$d
                "query.competitionId" = %1$d
                "path.teamId" = %2$d
                "path.userId" = %3$d
                "path.chatRoomId" = %4$d
                "path.portfolioItemId" = %5$d

                [[operations]]
                include-path = "/api/users/me/portfolio-items/{portfolioItemId}"
                parameters = { "path.portfolioItemId" = %6$d }
                """.formatted(competitionId, myTeam.getId(), other.getId(), chatRoomId, otherItemId, myItemId);
    }

    private User user(int index) {
        return users.findByEmailAndRole("perf-user-%05d@giut.local".formatted(index), User.Role.STUDENT).orElseThrow();
    }

    private Team teamOf(User leader) {
        return teams.findAllByLeader_Id(leader.getId()).getFirst();
    }

    private Long saveProfile(User user) {
        em.persist(UserProfile.create(user, UserProfile.DepartmentType.ECONOMICS,
                UserProfile.ActivityStatus.LOOKING_FOR_TEAM, (short) 3, null, null, "소개", true, "[\"DEVELOPMENT\"]"));
        em.persist(ActivityHistory.create(user, ActivityHistory.Category.CLUB, "활동", "동아리",
                YearMonth.of(2026, 1), YearMonth.of(2026, 3)));
        PortfolioItem item = PortfolioItem.create(user, List.of(), List.of("https://example.com"), "제목", "요약",
                LocalDate.of(2026, 1, 1), LocalDate.of(2026, 3, 1), 3, "본문");
        em.persist(item);
        return item.getId();
    }

    /** 이 검사는 조회만 한다. 설정을 잘못 고쳐도 쓰기 요청이 API에 닿지 않게 맨 앞에서 막는다. */
    @TestConfiguration
    static class OnlyGet {
        @Bean
        FilterRegistrationBean<Filter> onlyGetFilter() {
            var bean = new FilterRegistrationBean<Filter>((request, response, chain) -> {
                if ("GET".equals(((HttpServletRequest) request).getMethod())) chain.doFilter(request, response);
                else ((HttpServletResponse) response).setStatus(HttpServletResponse.SC_METHOD_NOT_ALLOWED);
            });
            bean.setOrder(Ordered.HIGHEST_PRECEDENCE);
            return bean;
        }
    }

    /** 바뀐 파일이 모두 DOMAIN_FILE에 해당하면 그 도메인만, 하나라도 아니면 전체를 고른다. */
    private Set<String> targets(String changedFiles) {
        Map<String, Set<String>> byDomain = readApisByDomain();
        Set<String> all = byDomain.values().stream().flatMap(Set::stream).collect(Collectors.toCollection(TreeSet::new));
        if (changedFiles == null || changedFiles.isBlank()) return all;

        Set<String> selected = new TreeSet<>();
        for (String file : changedFiles.strip().split("\\R")) {
            Matcher matcher = DOMAIN_FILE.matcher(file);
            if (!matcher.matches()) return all;
            selected.addAll(byDomain.get(matcher.group(1)));
        }
        return selected;
    }

    private Map<String, Set<String>> readApisByDomain() {
        Map<String, Set<String>> result = new TreeMap<>();
        mappings.getHandlerMethods().forEach((mapping, handler) -> {
            String[] packages = handler.getBeanType().getName().split("\\.");
            if (!handler.getBeanType().getName().startsWith("com.giut.server.")
                    || !mapping.getMethodsCondition().getMethods().contains(RequestMethod.GET)) return;
            for (String path : mapping.getPatternValues()) {
                // 관리자 토큰이 필요한 API와 카카오·Apple로 나가는 로그인은 검사하지 않는다.
                if (path.startsWith("/api/admin/") || path.startsWith("/api/oauth/")) continue;
                result.computeIfAbsent(packages[3], key -> new TreeSet<>()).add("GET " + path);
            }
        });
        return result;
    }
}
