-- Existing teams are unconfirmed. Also allow Flyway to record this after manual rollout.
SET @team_confirmation_ddl = IF(
    EXISTS (
        SELECT 1 FROM information_schema.COLUMNS
        WHERE TABLE_SCHEMA = DATABASE()
          AND TABLE_NAME = 'teams'
          AND COLUMN_NAME = 'participation_confirmed_at'
    ),
    'SELECT 1',
    'ALTER TABLE teams ADD COLUMN participation_confirmed_at DATETIME(6) NULL'
);
PREPARE team_confirmation_stmt FROM @team_confirmation_ddl;
EXECUTE team_confirmation_stmt;
DEALLOCATE PREPARE team_confirmation_stmt;
