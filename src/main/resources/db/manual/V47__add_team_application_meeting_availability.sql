-- Apply before deploying the server. Legacy applications keep their existing time slots.
SET @meeting_availability_ddl = IF(
    EXISTS (
        SELECT 1 FROM information_schema.COLUMNS
        WHERE TABLE_SCHEMA = DATABASE()
          AND TABLE_NAME = 'team_applications'
          AND COLUMN_NAME = 'meeting_availability'
    ),
    'SELECT 1',
    'ALTER TABLE team_applications ADD COLUMN meeting_availability JSON NULL'
);
PREPARE meeting_availability_stmt FROM @meeting_availability_ddl;
EXECUTE meeting_availability_stmt;
DEALLOCATE PREPARE meeting_availability_stmt;
