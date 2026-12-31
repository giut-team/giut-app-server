package com.giut.server.auth.security;

import com.giut.server.user.repository.UserRepository;
import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class UniversityVerificationAuthorizationFilterTest {

    @Mock
    private UserRepository userRepository;

    private UniversityVerificationAuthorizationFilter filter;

    @BeforeEach
    void setUp() {
        filter = new UniversityVerificationAuthorizationFilter(userRepository);
    }

    @AfterEach
    void clearAuthentication() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void unverifiedStudentCanReachExactAdminLoginPostWithoutSchoolCheck() throws Exception {
        authenticateAsStudent("42");
        assertThat(invoke("POST", "/api/admin/auth/login").continued()).isTrue();
        verifyNoInteractions(userRepository);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource({
            "GET,/api/admin/auth/login",
            "PUT,/api/admin/auth/login",
            "DELETE,/api/admin/auth/login",
            "POST,/api/admin/auth/login/extra",
            "POST,/api/admin/auth/login/",
            "POST,/api/admin/auth/signup",
            "POST,/api/admin/auth/sign-up",
            "POST,/api/admin/users"
    })
    void adminLoginExceptionDoesNotOpenOtherMethodsOrPaths(String method, String path) throws Exception {
        authenticateAsStudent("42");
        assertDenied(invoke(method, path));
        verify(userRepository).existsByIdAndUniversityVerifiedAtIsNotNull(42L);
    }

    @Test
    void unverifiedUserCanReadCompetitionsWithoutDatabaseCheck() throws Exception {
        authenticateAsStudent("42");

        var listResult = invoke("GET", "/api/competitions");
        var top5Result = invoke("GET", "/api/competitions/top5");
        var closingSoonResult = invoke("GET", "/api/competitions/closing-soon");
        var recommendedResult = invoke("GET", "/api/competitions/recommended");
        var detailResult = invoke("GET", "/api/competitions/12");

        assertThat(listResult.continued()).isTrue();
        assertThat(top5Result.continued()).isTrue();
        assertThat(closingSoonResult.continued()).isTrue();
        assertThat(recommendedResult.continued()).isTrue();
        assertThat(detailResult.continued()).isTrue();
        verifyNoInteractions(userRepository);
    }

    @Test
    void unverifiedUserCannotReadNonexistentCompetitionSubroutes() throws Exception {
        authenticateAsStudent("42");
        when(userRepository.existsByIdAndUniversityVerifiedAtIsNotNull(42L)).thenReturn(false);

        assertDenied(invoke("GET", "/api/competitions/internal-metrics"));
        assertDenied(invoke("GET", "/api/competitions/recommended/x"));
    }

    @Test
    void unverifiedUserCannotReadProfilesOrModifyContestScraps() throws Exception {
        authenticateAsStudent("42");
        when(userRepository.existsByIdAndUniversityVerifiedAtIsNotNull(42L)).thenReturn(false);

        var profileResult = invoke("GET", "/api/profile");
        var scrapResult = invoke("POST", "/api/competitions/12/scrap");
        var recommendedPostResult = invoke("POST", "/api/competitions/recommended");
        var shareAnotherProfileResult = invoke("POST", "/api/users/13/profile-share-links");

        assertDenied(profileResult);
        assertDenied(scrapResult);
        assertDenied(recommendedPostResult);
        assertDenied(shareAnotherProfileResult);
        verify(userRepository, times(4)).existsByIdAndUniversityVerifiedAtIsNotNull(42L);
    }

    @Test
    void unverifiedUserCanReadOnlyTheExactSharedProfileGetRouteWithoutDatabaseCheck() throws Exception {
        authenticateAsStudent("42");

        assertThat(invoke("GET", "/api/profile/shares/share-token").continued()).isTrue();
        verifyNoInteractions(userRepository);

        assertDenied(invoke("POST", "/api/profile/shares/share-token"));
        assertDenied(invoke("GET", "/api/profile/shares/share-token/extra"));
        assertDenied(invoke("GET", "/api/profile/shares"));
        assertDenied(invoke("GET", "/api/profile/share/share-token"));
        assertDenied(invoke("POST", "/api/users/me/profile-share-links"));
        assertDenied(invoke("DELETE", "/api/users/me/profile-share-links/7"));
        verify(userRepository, times(6)).existsByIdAndUniversityVerifiedAtIsNotNull(42L);
    }

    @Test
    void unverifiedUserCanSendAndVerifyEmailAndReadOnlyVerificationStatus() throws Exception {
        authenticateAsStudent("42");

        assertThat(invoke("POST", "/api/members/university-email/send").continued()).isTrue();
        assertThat(invoke("POST", "/api/members/university-email/verify").continued()).isTrue();
        assertThat(invoke("GET", "/api/members/university-email/status").continued()).isTrue();
        verifyNoInteractions(userRepository);
    }

    @Test
    void unverifiedUserCanReachOnlyTheExactAccountLinkPostRoutes() throws Exception {
        authenticateAsStudent("42");

        assertThat(invoke("POST", "/api/auth/account-link").continued()).isTrue();
        assertThat(invoke("POST", "/api/auth/account-link/mobile").continued()).isTrue();
        verifyNoInteractions(userRepository);

        assertDenied(invoke("GET", "/api/auth/account-link"));
        assertDenied(invoke("POST", "/api/auth/account-link/other"));
        assertDenied(invoke("POST", "/api/auth/account-link/mobile/extra"));
    }

    @Test
    void unverifiedUserCanReachOnlyTheExactBugReportPostRoute() throws Exception {
        authenticateAsStudent("42");

        assertThat(invoke("POST", "/api/bug-reports").continued()).isTrue();
        verifyNoInteractions(userRepository);

        assertDenied(invoke("GET", "/api/bug-reports"));
        assertDenied(invoke("PUT", "/api/bug-reports"));
        assertDenied(invoke("DELETE", "/api/bug-reports"));
        assertDenied(invoke("POST", "/api/bug-reports/"));
        assertDenied(invoke("POST", "/api/bug-reports/1"));
    }

    @Test
    void unverifiedUserCanReachOnlyTheExactMyBugReportsGetRoute() throws Exception {
        authenticateAsStudent("42");

        assertThat(invoke("GET", "/api/bug-reports/me").continued()).isTrue();
        verifyNoInteractions(userRepository);

        assertDenied(invoke("POST", "/api/bug-reports/me"));
        assertDenied(invoke("GET", "/api/bug-reports/me/"));
        assertDenied(invoke("GET", "/api/bug-reports/1"));
    }

    @Test
    void verifiedUserCanAccessOtherApis() throws Exception {
        authenticateAsStudent("42");
        when(userRepository.existsByIdAndUniversityVerifiedAtIsNotNull(42L)).thenReturn(true);

        var result = invoke("GET", "/api/profile");

        assertThat(result.continued()).isTrue();
    }

    @Test
    void adminRoleBypassesUniversityVerificationForAnyApi() throws Exception {
        authenticateAsAdmin("1");

        assertThat(invoke("GET", "/api/profile").continued()).isTrue();
        assertThat(invoke("POST", "/api/admin/alerts/discord/test").continued()).isTrue();
        verifyNoInteractions(userRepository);

        SecurityContextHolder.clearContext();
        assertThat(invoke("GET", "/api/profile").continued()).isTrue();

        authenticateAsStudent("42");
        assertThat(invoke("GET", "/swagger-ui/index.html").continued()).isTrue();
        verifyNoMoreInteractions(userRepository);
    }

    @Test
    void unverifiedStudentStillRequiresSchoolVerificationOnOtherMethodsAndPaths() throws Exception {
        SecurityContextHolder.getContext().setAuthentication(
                UsernamePasswordAuthenticationToken.authenticated("42", "",
                        List.of(new SimpleGrantedAuthority("ROLE_STUDENT")))
        );
        when(userRepository.existsByIdAndUniversityVerifiedAtIsNotNull(42L)).thenReturn(false);

        assertDenied(invoke("GET", "/api/admin/alerts/discord/test"));
        assertDenied(invoke("POST", "/api/admin/alerts/discord/test/extra"));
        verify(userRepository, times(2)).existsByIdAndUniversityVerifiedAtIsNotNull(42L);
    }

    private void authenticateAsAdmin(String userId) {
        SecurityContextHolder.getContext().setAuthentication(
                UsernamePasswordAuthenticationToken.authenticated(
                        userId, "", List.of(new SimpleGrantedAuthority("ROLE_ADMIN"))
                )
        );
    }

    @Test
    void unverifiedAccountCanWithdrawOnlyThroughTheExactDeleteRoute() throws Exception {
        authenticateAsStudent("42");
        assertThat(invoke("DELETE", "/api/users/me").continued()).isTrue();
        verifyNoInteractions(userRepository);
        assertDenied(invoke("GET", "/api/users/me"));
        assertDenied(invoke("DELETE", "/api/users/me/extra"));
        assertDenied(invoke("DELETE", "/api/users/43"));
    }

    @Test
    void unverifiedAccountCanLogoutOnlyThroughTheExactPostRoute() throws Exception {
        authenticateAsStudent("42");
        assertThat(invoke("POST", "/api/auth/logout").continued()).isTrue();
        verifyNoInteractions(userRepository);
        assertDenied(invoke("GET", "/api/auth/logout"));
        assertDenied(invoke("POST", "/api/auth/logout/extra"));
        assertDenied(invoke("POST", "/api/auth/logout-all"));
    }

    private void authenticateAsStudent(String userId) {
        SecurityContextHolder.getContext().setAuthentication(
                UsernamePasswordAuthenticationToken.authenticated(
                        userId, "", List.of(new SimpleGrantedAuthority("ROLE_STUDENT"))
                )
        );
    }

    private FilterResult invoke(String method, String path) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setMethod(method);
        // 실제 요청처럼 URI도 채운다. 공개 경로 매처(PublicRoutes)는 URI 기준으로 판단한다.
        request.setRequestURI(path);
        request.setServletPath(path);
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicBoolean continued = new AtomicBoolean(false);
        FilterChain chain = (servletRequest, servletResponse) -> continued.set(true);

        filter.doFilter(request, response, chain);
        return new FilterResult(continued.get(), response);
    }

    private void assertDenied(FilterResult result) throws Exception {
        assertThat(result.continued()).isFalse();
        assertThat(result.response().getStatus()).isEqualTo(403);
        assertThat(result.response().getContentAsString())
                .contains("학교 이메일 인증 후 이용할 수 있습니다.", "\"code\":403");
    }

    private record FilterResult(boolean continued, MockHttpServletResponse response) {
    }
}
