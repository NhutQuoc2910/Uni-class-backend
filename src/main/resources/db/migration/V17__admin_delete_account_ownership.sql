ALTER TABLE class_members DROP CONSTRAINT fk_class_members_student,
    ADD CONSTRAINT fk_class_members_student FOREIGN KEY (student_id) REFERENCES users(id) ON DELETE CASCADE;
ALTER TABLE submissions DROP CONSTRAINT fk_submissions_student,
    ADD CONSTRAINT fk_submissions_student FOREIGN KEY (student_id) REFERENCES users(id) ON DELETE CASCADE;
ALTER TABLE attendance_records DROP CONSTRAINT fk_attendance_records_student,
    ADD CONSTRAINT fk_attendance_records_student FOREIGN KEY (student_id) REFERENCES users(id) ON DELETE CASCADE;

CREATE INDEX IF NOT EXISTS attendance_records_student_idx ON attendance_records(student_id);
CREATE INDEX IF NOT EXISTS grade_drafts_student_idx ON grade_drafts(student_id);
