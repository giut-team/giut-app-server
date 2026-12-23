-- 기존 DB에 수동 적용한다. ddl-auto로 인덱스가 이미 생성된 경우 중복 생성하지 않는다.
SET @history_index_ddl = IF(
    EXISTS (SELECT 1 FROM information_schema.statistics
            WHERE table_schema = DATABASE() AND table_name = 'team_applications'
              AND index_name = 'idx_team_applications_history'),
    'SELECT ''idx_team_applications_history already exists'' AS result',
    'ALTER TABLE team_applications ADD INDEX idx_team_applications_history (user_id, type, applied_at, id)'
);
PREPARE history_index_statement FROM @history_index_ddl;
EXECUTE history_index_statement;
DEALLOCATE PREPARE history_index_statement;
SET @history_index_ddl = NULL;
