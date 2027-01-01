package com.giut.server.user.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 원문으로 저장된 일반 회원의 이메일을 암호화한다. 암호화한 값에는 @가 없어 다시 시작해도 두 번 바뀌지 않는다.
 * 관리자는 이메일로 계정을 찾아 로그인하므로 바꾸지 않는다.
 * 모든 DB에서 email에 @가 남은 일반 회원이 없으면 이 클래스와 {@link UserEmailEncryptor#decrypt}의 원문 처리를 함께 지운다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
class UserEmailEncryptionBackfill implements SmartInitializingSingleton {

    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;
    private final UserEmailEncryptor emailEncryptor;

    @Override
    public void afterSingletonsInstantiated() {
        transactions.executeWithoutResult(status -> encryptPlainEmails());
    }

    private void encryptPlainEmails() {
        var plainEmails = jdbc.queryForList(
                "select id, email from users where role <> 'ADMIN' and email like '%@%' order by id");
        // 읽은 뒤 이전 버전 서버에서 탈퇴했으면 지운 이메일을 되살리지 않는다.
        plainEmails.forEach(user -> jdbc.update("update users set email = ? where id = ? and email = ?",
                emailEncryptor.encrypt((String) user.get("email")), user.get("id"), user.get("email")));
        if (!plainEmails.isEmpty()) {
            log.info("User emails encrypted. count={}", plainEmails.size());
        }
    }
}
