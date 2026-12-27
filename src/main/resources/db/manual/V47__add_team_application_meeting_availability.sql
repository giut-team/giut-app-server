-- Apply before deploying the server. Legacy applications keep their existing time slots.
ALTER TABLE team_applications ADD COLUMN meeting_availability JSON NULL;
