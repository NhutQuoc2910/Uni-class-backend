ALTER TABLE classes DROP CONSTRAINT classes_semester_id_fkey,
    ADD CONSTRAINT classes_semester_id_fkey FOREIGN KEY (semester_id) REFERENCES semesters(id) ON DELETE CASCADE;

ALTER TABLE assignments DROP CONSTRAINT fk_assignments_class,
    ADD CONSTRAINT fk_assignments_class FOREIGN KEY (class_id) REFERENCES classes(id) ON DELETE CASCADE;
ALTER TABLE materials DROP CONSTRAINT fk_materials_class,
    ADD CONSTRAINT fk_materials_class FOREIGN KEY (class_id) REFERENCES classes(id) ON DELETE CASCADE;
ALTER TABLE class_members DROP CONSTRAINT fk_class_members_class,
    ADD CONSTRAINT fk_class_members_class FOREIGN KEY (class_id) REFERENCES classes(id) ON DELETE CASCADE;
ALTER TABLE class_schedules DROP CONSTRAINT fk_class_schedules_class,
    ADD CONSTRAINT fk_class_schedules_class FOREIGN KEY (class_id) REFERENCES classes(id) ON DELETE CASCADE;
ALTER TABLE schedule_exceptions
    DROP CONSTRAINT fk_schedule_exceptions_class,
    ADD CONSTRAINT fk_schedule_exceptions_class FOREIGN KEY (class_id) REFERENCES classes(id) ON DELETE CASCADE,
    DROP CONSTRAINT fk_schedule_exceptions_class_schedule,
    ADD CONSTRAINT fk_schedule_exceptions_class_schedule FOREIGN KEY (class_schedule_id) REFERENCES class_schedules(id) ON DELETE SET NULL,
    DROP CONSTRAINT fk_schedule_exceptions_related_exception,
    ADD CONSTRAINT fk_schedule_exceptions_related_exception FOREIGN KEY (related_exception_id) REFERENCES schedule_exceptions(id) ON DELETE SET NULL;
ALTER TABLE attendance_sessions DROP CONSTRAINT fk_attendance_sessions_class,
    ADD CONSTRAINT fk_attendance_sessions_class FOREIGN KEY (class_id) REFERENCES classes(id) ON DELETE CASCADE;
ALTER TABLE attendance_records DROP CONSTRAINT fk_attendance_records_session,
    ADD CONSTRAINT fk_attendance_records_session FOREIGN KEY (session_id) REFERENCES attendance_sessions(id) ON DELETE CASCADE;
ALTER TABLE submissions DROP CONSTRAINT fk_submissions_assignment,
    ADD CONSTRAINT fk_submissions_assignment FOREIGN KEY (assignment_id) REFERENCES assignments(id) ON DELETE CASCADE;

DELETE FROM notification_deadline_claims claim
WHERE NOT EXISTS (SELECT 1 FROM assignments a WHERE a.id = claim.assignment_id)
   OR NOT EXISTS (SELECT 1 FROM users u WHERE u.id = claim.student_id);
ALTER TABLE notification_deadline_claims
    ADD FOREIGN KEY (assignment_id) REFERENCES assignments(id) ON DELETE CASCADE,
    ADD FOREIGN KEY (student_id) REFERENCES users(id) ON DELETE CASCADE;

CREATE INDEX IF NOT EXISTS schedule_exceptions_class_schedule_idx ON schedule_exceptions(class_schedule_id);
CREATE INDEX IF NOT EXISTS schedule_exceptions_related_exception_idx ON schedule_exceptions(related_exception_id);
CREATE INDEX IF NOT EXISTS notification_deadline_claims_student_idx ON notification_deadline_claims(student_id);
CREATE INDEX IF NOT EXISTS notification_intent_class_idx ON notification_intent(class_id);
CREATE INDEX IF NOT EXISTS notification_intent_recipient_idx ON notification_intent(recipient);
CREATE INDEX IF NOT EXISTS notification_event_class_idx ON notification_event(class_id);
