-- Finish active QR sessions on the previous backend before applying this migration.
-- V3 already requires occurrence_key and scheduled_end_at to be both present or both null.
ALTER TABLE public.attendance_sessions
    ADD CONSTRAINT attendance_sessions_open_requires_occurrence
    CHECK (status <> 'OPEN' OR occurrence_key IS NOT NULL);
