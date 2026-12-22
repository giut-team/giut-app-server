-- 수동 적용용(MySQL 8.4 기준). 대상 DB·백업을 확인하고 서버 배포 전에 적용한다. 자동 실행하지 않는다.
-- 탈퇴한 회원의 Apple 연결을 끊기 위해 refresh token을 암호화해 보관한다. 기존 users 데이터는 변경하지 않는다.
-- users를 지워도 토큰을 함께 지우지 않는다(CASCADE 없음). Apple 연결을 끊지 않은 채 토큰이 사라지는 것을 막는다.
CREATE TABLE IF NOT EXISTS apple_refresh_tokens (
    id BIGINT NOT NULL AUTO_INCREMENT,
    user_id BIGINT NOT NULL,
    client_id VARCHAR(100) NOT NULL,
    encrypted_token VARCHAR(1024) NOT NULL,
    created_at DATETIME(6) NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_apple_refresh_tokens_user_client UNIQUE (user_id, client_id),
    CONSTRAINT fk_apple_refresh_tokens_user FOREIGN KEY (user_id) REFERENCES users (id)
);
-- 복구: 이전 서버는 이 테이블을 쓰지 않으므로 그대로 뜬다. 폐기에 필요한 토큰이 있으므로 DROP은 별도 승인 없이 하지 않는다.
