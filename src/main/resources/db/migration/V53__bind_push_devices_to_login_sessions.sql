-- Nullable for devices registered by older app sessions and during rollback.
ALTER TABLE push_devices ADD COLUMN login_session_id BIGINT NULL,
    ADD INDEX idx_push_devices_login_session (login_session_id);
