ALTER TABLE public.attendance_sessions
    ADD COLUMN occurrence_key text,
    ADD COLUMN scheduled_end_at timestamptz,
    ADD COLUMN revision bigint NOT NULL DEFAULT 0,
    ADD CONSTRAINT attendance_sessions_occurrence_pair_check
        CHECK ((occurrence_key IS NULL) = (scheduled_end_at IS NULL));

CREATE UNIQUE INDEX attendance_sessions_occurrence_uq
    ON public.attendance_sessions (class_id, occurrence_key)
    WHERE occurrence_key IS NOT NULL;

CREATE INDEX attendance_sessions_due_idx
    ON public.attendance_sessions (scheduled_end_at)
    WHERE status = 'OPEN' AND scheduled_end_at IS NOT NULL;

ALTER TABLE public.attendance_records
    ALTER COLUMN device_id DROP NOT NULL,
    ADD COLUMN manually_updated_by uuid REFERENCES public.users(id) ON DELETE SET NULL,
    ADD COLUMN manually_updated_at timestamptz;
