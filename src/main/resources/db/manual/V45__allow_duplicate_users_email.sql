-- 수동 적용용(MySQL 8.4 기준). 대상 DB·백업을 확인하고 서버 배포 직전에 적용한다. 자동 실행하지 않는다.
-- 카카오와 Apple의 이메일이 같아도 각각 가입할 수 있게 users.email의 중복 금지를 푼다.
-- 1) 중복 금지 인덱스는 DB마다 이름과 개수가 다를 수 있어 찾아서 지운다. 없으면 아무것도 하지 않는다.
SET @drop_email_unique = (
    SELECT COALESCE(CONCAT('ALTER TABLE users ', GROUP_CONCAT('DROP INDEX `', index_name, '`' SEPARATOR ', ')), 'DO 0')
    FROM (
        SELECT index_name
        FROM information_schema.statistics
        WHERE table_schema = DATABASE() AND table_name = 'users' AND non_unique = 0
        GROUP BY index_name
        HAVING COUNT(*) = 1 AND MAX(column_name) = 'email'
    ) AS email_unique_indexes
);
PREPARE drop_email_unique FROM @drop_email_unique;
EXECUTE drop_email_unique;
DEALLOCATE PREPARE drop_email_unique;
-- 2) 관리자 로그인이 쓰는 일반 인덱스. 이미 있으면 건너뛴다.
SET @add_email_index = (
    SELECT IF(COUNT(*) = 0, 'ALTER TABLE users ADD INDEX idx_users_email (email)', 'DO 0')
    FROM information_schema.statistics
    WHERE table_schema = DATABASE() AND table_name = 'users' AND index_name = 'idx_users_email'
);
PREPARE add_email_index FROM @add_email_index;
EXECUTE add_email_index;
DEALLOCATE PREPARE add_email_index;
-- 확인: idx_users_email 한 줄만 나오고 Non_unique가 1이어야 한다. 배포한 뒤에도 확인한다.
-- 이전 서버가 다시 시작하면 ddl-auto=update가 중복 금지를 다시 만들 수 있다. 그러면 1)을 다시 실행한다.
-- SHOW INDEX FROM users WHERE Column_name = 'email';
-- 복구: 이전 서버는 그대로 뜬다. 같은 이메일의 회원이 생긴 뒤에는 중복 금지를 다시 걸 수 없다.
