package com.giut.server.global.alert;

import com.giut.server.user.exception.MailDeliveryException;
import jakarta.servlet.ServletException;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.web.servlet.DispatcherServlet;

/** 예외에서 알림에 적을 내용만 뽑는다. 예외 메시지에는 개인정보가 섞일 수 있어 담지 않는다. */
record ErrorSummary(String type, String rootCause, String location) {

    private static final String APP_PACKAGE = "com.giut.server.";

    static ErrorSummary of(Throwable thrown) {
        // Spring은 컨트롤러에서 난 심각한 오류(Error)를 ServletException으로 감싸 넘긴다.
        Throwable error = thrown instanceof ServletException && thrown.getCause() instanceof Error cause
                ? cause : thrown;
        Throwable rootCause = NestedExceptionUtils.getRootCause(error);
        return new ErrorSummary(
                describe(error) + " (" + error.getClass().getSimpleName() + ")",
                rootCause == null ? null : rootCause.getClass().getSimpleName(),
                locate(error.getStackTrace()));
    }

    /** 종류와 위치가 같으면 같은 오류로 본다. */
    String key() {
        return type + "@" + location;
    }

    String toText() {
        return "오류: " + type + (rootCause == null ? "" : "\n원인: " + rootCause) + "\n위치: " + location;
    }

    private static String describe(Throwable error) {
        return switch (error) {
            case DataIntegrityViolationException e -> "DB 제약 조건 위반";
            case ConcurrencyFailureException e -> "DB 동시 처리 충돌";
            case DataAccessResourceFailureException e -> "DB 연결 실패";
            case CannotCreateTransactionException e -> "DB 연결 실패";
            case DataAccessException e -> "DB 처리 실패";
            case MailDeliveryException e -> "메일 발송 실패";
            case NullPointerException e -> "없는 값(null) 사용";
            case IllegalStateException e -> "서버 내부 상태 오류";
            default -> "예상하지 못한 오류";
        };
    }

    private static String locate(StackTraceElement[] stackTrace) {
        for (StackTraceElement frame : stackTrace) {
            // 이보다 바깥에는 모든 요청에 끼는 인증 필터가 있어 오류 위치로 잘못 찍힌다.
            if (frame.getClassName().equals(DispatcherServlet.class.getName())) {
                break;
            }
            // Spring이 실행 중에 만든 프록시 클래스는 줄 번호가 없으므로 건너뛴다.
            if (frame.getClassName().startsWith(APP_PACKAGE) && frame.getLineNumber() > 0) {
                return frame.getFileName() + ":" + frame.getLineNumber();
            }
        }
        return stackTrace.length == 0 ? "확인 불가" : "기웃 코드 밖 (" + stackTrace[0].getClassName() + ":"
                + stackTrace[0].getLineNumber() + ")";
    }
}
