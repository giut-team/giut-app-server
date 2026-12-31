-- 사용자가 보낸 버그 리포트. 완료·답변 컬럼(resolved_at, reply, replied_*)은 이어지는 배포에서 쓴다.
CREATE TABLE IF NOT EXISTS bug_reports (
    id BIGINT NOT NULL AUTO_INCREMENT,
    reporter_user_id BIGINT NOT NULL,
    content VARCHAR(1000) NOT NULL,
    app_version VARCHAR(50) NULL,
    device VARCHAR(100) NULL,
    screen VARCHAR(100) NULL,
    status VARCHAR(20) NOT NULL,
    resolved_at DATETIME(6) NULL,
    reply VARCHAR(1000) NULL,
    replied_at DATETIME(6) NULL,
    replied_by_user_id BIGINT NULL,
    created_at DATETIME(6) NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT fk_bug_reports_reporter FOREIGN KEY (reporter_user_id) REFERENCES users (id),
    CONSTRAINT fk_bug_reports_replier FOREIGN KEY (replied_by_user_id) REFERENCES users (id),
    KEY idx_bug_reports_reporter_created (reporter_user_id, created_at),
    KEY idx_bug_reports_status_created (status, created_at)
);
