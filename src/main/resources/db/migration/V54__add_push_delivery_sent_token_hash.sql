-- Old tickets have no token fingerprint and cannot safely disable an installation.
ALTER TABLE push_deliveries ADD COLUMN sent_token_hash VARCHAR(64) NULL;
