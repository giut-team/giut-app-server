-- users를 쓰기 전에 만든 예전 회원 테이블. 읽고 쓰는 코드가 없다.
-- 앱 계정에 DROP 권한이 없는 DB는 관리자 계정으로 먼저 지운다. 이미 지운 DB에서는 DROP을 실행하지 않는다.
SET @drop_members_ddl = IF(
    EXISTS (
        SELECT 1 FROM information_schema.TABLES
        WHERE TABLE_SCHEMA = DATABASE()
          AND TABLE_NAME = 'members'
    ),
    'DROP TABLE members',
    'SELECT 1'
);
PREPARE drop_members_stmt FROM @drop_members_ddl;
EXECUTE drop_members_stmt;
DEALLOCATE PREPARE drop_members_stmt;
