package com.giut.server.user.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.Map;

/**
 * 원문으로 저장된 학교 이메일을 HMAC 값으로 바꾼다. HMAC 값에는 @가 없어 다시 시작해도 두 번 바뀌지 않는다.
 * 웹 서버가 요청을 받기 전에 실행하고, 한 명이라도 실패하면 모두 되돌리고 서버를 시작하지 않는다.
 * 모든 DB에서 university_email에 @가 남은 회원이 없으면 이 클래스를 지운다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
class UniversityEmailHashBackfill implements SmartInitializingSingleton {

    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;
    private final UniversityEmailHasher emailHasher;

    @Override
    public void afterSingletonsInstantiated() {
        transactions.executeWithoutResult(status -> replacePlainEmails());
    }

    private void replacePlainEmails() {
        var plainEmails = jdbc.queryForList(
                "select id, university_email from users where university_email like '%@%' order by id");
        plainEmails.forEach(this::replace);
        if (!plainEmails.isEmpty()) {
            log.info("University emails replaced with HMAC. count={}", plainEmails.size());
        }
    }

    private void replace(Map<String, Object> user) {
        String email = (String) user.get("university_email");
        try {
            // 읽은 뒤 이전 버전 서버가 인증을 해제했으면 지운 값을 되살리지 않는다.
            jdbc.update("update users set university_email = ? where id = ? and university_email = ?",
                    emailHasher.hash(email), user.get("id"), email);
        } catch (DuplicateKeyException e) {
            throw new IllegalStateException(
                    "학교 이메일이 같은 회원이 있어 HMAC 값으로 바꾸지 못했습니다. userId=" + user.get("id"), e);
        }
    }
}
