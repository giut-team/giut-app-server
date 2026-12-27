-- 수동 적용용(MySQL 8.4 기준). 대상 DB·백업을 확인하고 서버 배포 전에 적용한다. 자동 실행하지 않는다.
-- 로그인마다 한 행을 두고 마지막으로 발급한 리프레시 토큰의 순번을 저장한다. 토큰 원문은 저장하지 않는다. 기존 users 데이터는 변경하지 않는다.
-- 계정을 연결하면 새 계정을 삭제하므로, 로그인 기록이 삭제를 막지 않게 함께 지운다(ON DELETE CASCADE).
CREATE TABLE IF NOT EXISTS login_sessions (
    id BIGINT NOT NULL AUTO_INCREMENT,
    user_id BIGINT NOT NULL,
    refresh_sequence BIGINT NOT NULL,
    rotated_at DATETIME(6) NOT NULL,
    expires_at DATETIME(6) NOT NULL,
    created_at DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT fk_login_sessions_user FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE,
    KEY idx_login_sessions_expires_at (expires_at)
);
-- 복구: 이전 서버는 이 테이블을 쓰지 않으므로 그대로 뜬다. 이전 서버로 되돌려도 새 서버가 발급한 토큰을 쓸 수 있다.
