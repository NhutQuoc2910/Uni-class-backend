CREATE TABLE grade_drafts (
    assignment_id uuid NOT NULL REFERENCES assignments(id) ON DELETE CASCADE,
    student_id uuid NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    score double precision NOT NULL CHECK (score >= 0 AND score <= 10),
    feedback text,
    updated_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (assignment_id, student_id)
);
GRANT SELECT, INSERT, UPDATE, DELETE ON grade_drafts TO uniclass_app;
ALTER TABLE stored_files ADD COLUMN original_filename text;
