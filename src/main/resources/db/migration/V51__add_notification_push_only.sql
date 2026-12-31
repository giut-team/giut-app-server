-- 알림함에 보이지 않고 푸시만 보내는 알림. 기존 알림은 모두 알림함에 남는다.
-- 이전 버전 서버는 이 컬럼 없이 저장하므로 기본값을 둔다. 직접 적용한 DB에서도 Flyway가 다시 실행할 수 있다.
SET @notification_push_only_ddl = IF(
    EXISTS (
        SELECT 1 FROM information_schema.COLUMNS
        WHERE TABLE_SCHEMA = DATABASE()
          AND TABLE_NAME = 'notifications'
          AND COLUMN_NAME = 'push_only'
    ),
    'SELECT 1',
    'ALTER TABLE notifications ADD COLUMN push_only BIT(1) NOT NULL DEFAULT b''0'''
);
PREPARE notification_push_only_stmt FROM @notification_push_only_ddl;
EXECUTE notification_push_only_stmt;
DEALLOCATE PREPARE notification_push_only_stmt;
