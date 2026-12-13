ALTER TABLE grade_drafts ADD COLUMN submission_id uuid;
ALTER TABLE grade_drafts ADD COLUMN submitted_at timestamptz;
ALTER TABLE grade_drafts ADD COLUMN snapshot_captured boolean NOT NULL DEFAULT false;
ALTER TABLE submissions ADD COLUMN grade_notification_pending boolean NOT NULL DEFAULT false;
