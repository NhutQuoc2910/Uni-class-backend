CREATE FUNCTION normalize_semester_name(value text) RETURNS text
    LANGUAGE sql IMMUTABLE STRICT PARALLEL SAFE
    AS $$ SELECT btrim(regexp_replace(translate(value, '()', '  '), E'[ \t\n\r\f\013]+', ' ', 'g')) $$;

CREATE TABLE semesters (
    id uuid PRIMARY KEY,
    name varchar(50) NOT NULL CHECK (name <> '' AND name = normalize_semester_name(name)),
    start_date date,
    end_date date,
    enrollment_open_at timestamptz,
    enrollment_close_at timestamptz,
    auto_archive_at timestamptz,
    status varchar(20) NOT NULL CHECK (status IN ('UPCOMING', 'ACTIVE', 'ARCHIVED')),
    archived_at timestamptz,
    created_at timestamptz NOT NULL,
    updated_at timestamptz NOT NULL,
    CHECK (start_date <= end_date),
    CHECK (enrollment_open_at < enrollment_close_at),
    CHECK (enrollment_close_at <= auto_archive_at)
);

CREATE UNIQUE INDEX uq_semesters_name_lower ON semesters (lower(name));
CREATE INDEX idx_semesters_status_archive ON semesters (status, auto_archive_at);

ALTER TABLE classes
    ADD COLUMN semester_id uuid REFERENCES semesters (id),
    ADD COLUMN max_students integer NOT NULL DEFAULT 60 CHECK (max_students > 0),
    ADD COLUMN enrollment_open_at timestamptz,
    ADD COLUMN enrollment_close_at timestamptz,
    ADD COLUMN visibility_override varchar(20) NOT NULL DEFAULT 'AUTO'
        CHECK (visibility_override IN ('AUTO', 'FORCE_PUBLIC', 'FORCE_PRIVATE')),
    ADD CONSTRAINT classes_enrollment_window_check CHECK (
        (enrollment_open_at IS NULL AND enrollment_close_at IS NULL)
        OR (enrollment_open_at IS NOT NULL AND enrollment_close_at IS NOT NULL
            AND enrollment_open_at < enrollment_close_at)
    );

WITH legacy AS (
    SELECT coalesce(nullif(normalize_semester_name(semester), ''), 'Học kỳ cũ chưa có tên') AS label, status
    FROM classes
)
INSERT INTO semesters (id, name, status, created_at, updated_at)
SELECT gen_random_uuid(), min(label COLLATE "C"),
       CASE WHEN bool_and(status = 'ARCHIVED') THEN 'ARCHIVED' ELSE 'ACTIVE' END, now(), now()
FROM legacy
GROUP BY lower(label);

UPDATE classes AS c
SET semester_id = s.id, semester = s.name, visibility_override = 'FORCE_PRIVATE'
FROM semesters AS s
WHERE lower(coalesce(nullif(normalize_semester_name(c.semester), ''), 'Học kỳ cũ chưa có tên')) = lower(s.name);

ALTER TABLE classes ALTER COLUMN semester_id SET NOT NULL;
CREATE INDEX idx_classes_semester_id ON classes (semester_id);
GRANT SELECT, INSERT, UPDATE, DELETE ON semesters TO uniclass_app;
