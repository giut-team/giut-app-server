package com.giut.server.global.alert;

import jakarta.servlet.ServletException;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;

import java.sql.SQLIntegrityConstraintViolationException;

import static org.assertj.core.api.Assertions.assertThat;

class ErrorSummaryTest {
    private static final StackTraceElement SPRING = new StackTraceElement(
            "org.springframework.web.method.support.InvocableHandlerMethod", "doInvoke",
            "InvocableHandlerMethod.java", 250);
    private static final StackTraceElement TEAM_SERVICE = new StackTraceElement(
            "com.giut.server.team.service.TeamService", "join", "TeamService.java", 142);
    private static final StackTraceElement DISPATCHER = new StackTraceElement(
            "org.springframework.web.servlet.DispatcherServlet", "doDispatch", "DispatcherServlet.java", 960);
    private static final StackTraceElement AUTH_FILTER = new StackTraceElement(
            "com.giut.server.auth.security.ActiveUserAuthorizationFilter", "doFilterInternal",
            "ActiveUserAuthorizationFilter.java", 40);

    @Test
    void describesErrorWithCauseAndSourceLineButWithoutMessages() {
        var error = new DataIntegrityViolationException("could not execute statement",
                new SQLIntegrityConstraintViolationException("Duplicate entry 'user@mail.com'"));
        error.setStackTrace(new StackTraceElement[] {
                SPRING,
                new StackTraceElement("com.giut.server.team.service.TeamService$$SpringCGLIB$$0", "join",
                        "<generated>", -1),
                TEAM_SERVICE,
                DISPATCHER, AUTH_FILTER});

        assertThat(ErrorSummary.of(error).toText()).isEqualTo("""
                오류: DB 제약 조건 위반 (DataIntegrityViolationException)
                원인: SQLIntegrityConstraintViolationException
                위치: TeamService.java:142""");
    }

    @Test
    void doesNotBlameAuthFilterForErrorsOutsideAppCode() {
        var error = new RuntimeException();
        error.setStackTrace(new StackTraceElement[] {SPRING, DISPATCHER, AUTH_FILTER});

        assertThat(ErrorSummary.of(error).location()).isEqualTo(
                "기웃 코드 밖 (org.springframework.web.method.support.InvocableHandlerMethod:250)");
    }

    @Test
    void unwrapsFatalErrorWrappedByDispatcherServlet() {
        var fatal = new StackOverflowError();
        fatal.setStackTrace(new StackTraceElement[] {TEAM_SERVICE, DISPATCHER, AUTH_FILTER});
        var error = new ServletException("Handler dispatch failed", fatal);
        error.setStackTrace(new StackTraceElement[] {DISPATCHER, AUTH_FILTER});

        assertThat(ErrorSummary.of(error).toText()).isEqualTo("""
                오류: 예상하지 못한 오류 (StackOverflowError)
                위치: TeamService.java:142""");
    }
}
