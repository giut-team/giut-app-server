package com.giut.server.auth.service;

import com.giut.server.auth.dto.response.LoginResponse;
import lombok.extern.slf4j.Slf4j;
import org.hibernate.exception.ConstraintViolationException;
import org.springframework.dao.DataIntegrityViolationException;

import java.util.function.Supplier;

/** 같은 회원의 로그인이 동시에 들어와 저장이 겹치면 한 번 더 시도한다. */
@Slf4j
final class LoginConflictRetry {

    private LoginConflictRetry() {
    }

    /** @param memberLogin 부를 때마다 새 트랜잭션을 여는 회원 처리. 트랜잭션 안에서 부르면 재시도할 수 없다. */
    static LoginResponse login(String provider, Supplier<LoginResponse> memberLogin) {
        try {
            return memberLogin.get();
        } catch (DataIntegrityViolationException e) {
            ConstraintViolationException violation = findUniqueViolation(e);
            if (violation == null) {
                throw e;
            }
            // 다른 요청이 먼저 저장했다. 롤백된 뒤 새 트랜잭션에서 다시 조회하면 그 요청이 저장한 값을 찾아 로그인되고,
            // 다른 계정과 이메일이 겹친 경우는 409가 된다.
            log.info("{} login retried after unique constraint conflict. constraint={}",
                    provider, violation.getConstraintName());
            return memberLogin.get();
        }
    }

    /** Spring이 Hibernate 예외를 한 겹 더 감싸 변환하는 경로가 있어 cause 체인 전체에서 찾는다. */
    private static ConstraintViolationException findUniqueViolation(Throwable t) {
        for (; t != null; t = t.getCause()) {
            if (t instanceof ConstraintViolationException violation
                    && violation.getKind() == ConstraintViolationException.ConstraintKind.UNIQUE) {
                return violation;
            }
        }
        return null;
    }
}
