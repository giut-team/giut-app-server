package com.giut.server.auth.security;

import com.giut.server.user.entity.User;
import com.giut.server.user.repository.UserRepository;
import jakarta.persistence.EntityManagerFactory;
import org.hibernate.SessionFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:auth_snapshot_test;MODE=MySQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.username=sa", "spring.datasource.password=",
        "spring.datasource.driver-class-name=org.h2.Driver", "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.flyway.enabled=false", "spring.jpa.properties.hibernate.generate_statistics=true",
        "spring.jpa.show-sql=false", "jwt.secret=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
        "DISCORD_ALERT_WEBHOOK_URL=", "DISCORD_SLOW_API_WEBHOOK_URL=",
        "DISCORD_PROFILE_REPORT_WEBHOOK_URL=", "DISCORD_SLOW_API_ENABLED=false",
        "DISCORD_PROFILE_REPORT_ENABLED=false", "app.push.worker-enabled=false",
        "app.ai-extraction.jobs.worker-enabled=false"
})
class RequestUserStatusPersistenceTest {
    @Autowired UserRepository users;
    @Autowired EntityManagerFactory emf;

    @AfterEach void cleanUp() {
        SecurityContextHolder.clearContext();
        users.deleteAll();
    }

    @Test void oneQueryPerRequestAndRevocationIsVisibleOnTheNextRequest() throws Exception {
        User member = User.createOAuthUser("snapshot@example.com", "student", User.OAuthProvider.KAKAO, "snapshot");
        member.verifyUniversityEmail("snapshot@uos.ac.kr");
        member = users.saveAndFlush(member);
        var stats = emf.unwrap(SessionFactory.class).getStatistics();
        stats.clear();
        assertThat(request(member.getId(), 0)).isTrue();
        assertThat(stats.getPrepareStatementCount()).isEqualTo(1);

        User current = users.findById(member.getId()).orElseThrow();
        current.revokeUniversityVerification();
        users.saveAndFlush(current);
        stats.clear();
        assertThat(request(member.getId(), 0)).isFalse();
        assertThat(stats.getPrepareStatementCount()).isEqualTo(1);

        current = users.findById(member.getId()).orElseThrow();
        current.verifyUniversityEmail("snapshot@uos.ac.kr");
        current.bumpTokenVersion();
        users.saveAndFlush(current);
        assertThat(request(member.getId(), 0)).isFalse();
        assertThat(request(member.getId(), 1)).isTrue();

        current = users.findById(member.getId()).orElseThrow();
        current.withdraw();
        users.saveAndFlush(current);
        assertThat(request(member.getId(), 1)).isFalse();
    }

    private boolean request(Long userId, long tokenVersion) throws Exception {
        SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated(
                userId.toString(), "", List.of(new SimpleGrantedAuthority("ROLE_STUDENT"))));
        JwtProvider jwt = mock(JwtProvider.class);
        when(jwt.getTokenVersion("token")).thenReturn(tokenVersion);
        var request = new MockHttpServletRequest("GET", "/api/teams/me");
        request.setServletPath("/api/teams/me");
        request.addHeader("Authorization", "Bearer token");
        var response = new MockHttpServletResponse();
        var continued = new AtomicBoolean();
        var active = new ActiveUserAuthorizationFilter(users, new JwtAccessDeniedHandler(), jwt);
        var university = new UniversityVerificationAuthorizationFilter(users);
        active.doFilter(request, response, (req, res) ->
                university.doFilter(req, res, (innerReq, innerRes) -> continued.set(true)));
        assertThat(request.getAttribute(RequestUserStatus.ATTRIBUTE)).isNull();
        assertThat(response.getStatus()).isEqualTo(continued.get() ? 200 : 403);
        return continued.get();
    }
}
