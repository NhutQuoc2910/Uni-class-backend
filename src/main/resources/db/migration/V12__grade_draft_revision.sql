-- Drafts saved before this migration require a new review before publication.
ALTER TABLE grade_drafts ADD COLUMN revision uuid;
