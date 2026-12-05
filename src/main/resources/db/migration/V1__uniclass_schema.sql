-- Baseline for an empty Uni-Class database. Flyway history is owned by the migration role.

CREATE TABLE public.assignments (
    created_at timestamp(6) with time zone NOT NULL,
    deadline timestamp(6) with time zone NOT NULL,
    class_id uuid NOT NULL,
    id uuid NOT NULL,
    attachment_url character varying(255),
    description text,
    title character varying(255) NOT NULL
);

CREATE TABLE public.attendance_records (
    latitude double precision,
    longitude double precision,
    scanned_at timestamp(6) with time zone NOT NULL,
    id uuid NOT NULL,
    session_id uuid NOT NULL,
    student_id uuid NOT NULL,
    status character varying(20) NOT NULL,
    verified_bssid character varying(100),
    device_id character varying(255) NOT NULL,
    CONSTRAINT attendance_records_status_check CHECK (((status)::text = ANY ((ARRAY['PRESENT'::character varying, 'ABSENT'::character varying])::text[])))
);

CREATE TABLE public.attendance_sessions (
    latitude double precision,
    longitude double precision,
    radius_meters double precision,
    closed_at timestamp(6) with time zone,
    created_at timestamp(6) with time zone NOT NULL,
    class_id uuid NOT NULL,
    id uuid NOT NULL,
    status character varying(20) NOT NULL,
    wifi_bssid character varying(100),
    CONSTRAINT attendance_sessions_status_check CHECK (((status)::text = ANY ((ARRAY['OPEN'::character varying, 'CLOSED'::character varying])::text[])))
);

CREATE TABLE public.class_members (
    joined_at timestamp(6) with time zone NOT NULL,
    class_id uuid NOT NULL,
    id uuid NOT NULL,
    student_id uuid NOT NULL
);

CREATE TABLE public.class_schedules (
    day_of_week integer NOT NULL,
    end_date date NOT NULL,
    end_time time(6) without time zone NOT NULL,
    start_date date NOT NULL,
    start_time time(6) without time zone NOT NULL,
    created_at timestamp(6) with time zone NOT NULL,
    class_id uuid NOT NULL,
    id uuid NOT NULL,
    room character varying(100)
);

CREATE TABLE public.classes (
    created_at timestamp(6) with time zone NOT NULL,
    id uuid NOT NULL,
    lecturer_id uuid NOT NULL,
    invite_code character varying(20) NOT NULL,
    status character varying(20) NOT NULL,
    code character varying(50) NOT NULL,
    semester character varying(50) NOT NULL,
    room character varying(100),
    name character varying(255) NOT NULL,
    CONSTRAINT classes_status_check CHECK (((status)::text = ANY ((ARRAY['ACTIVE'::character varying, 'ARCHIVED'::character varying])::text[])))
);

CREATE TABLE public.materials (
    created_at timestamp(6) with time zone NOT NULL,
    class_id uuid NOT NULL,
    id uuid NOT NULL,
    file_type character varying(50),
    file_url text NOT NULL,
    title character varying(255) NOT NULL
);

CREATE TABLE public.pending_registrations (
    failed_attempts integer NOT NULL,
    created_at timestamp(6) with time zone NOT NULL,
    last_sent_at timestamp(6) with time zone,
    otp_expires_at timestamp(6) with time zone NOT NULL,
    id uuid NOT NULL,
    phone character varying(20),
    role character varying(30) NOT NULL,
    email character varying(255) NOT NULL,
    full_name character varying(255) NOT NULL,
    otp_hash character varying(255) NOT NULL,
    password_hash character varying(255) NOT NULL,
    CONSTRAINT pending_registrations_role_check CHECK (((role)::text = ANY ((ARRAY['ROLE_STUDENT'::character varying, 'ROLE_LECTURER'::character varying, 'ROLE_ADMIN'::character varying])::text[])))
);

CREATE TABLE public.schedule_exceptions (
    end_time time(6) without time zone,
    occurrence_date date,
    original_date date,
    start_time time(6) without time zone,
    created_at timestamp(6) with time zone NOT NULL,
    updated_at timestamp(6) with time zone,
    class_id uuid NOT NULL,
    class_schedule_id uuid,
    id uuid NOT NULL,
    related_exception_id uuid,
    exception_type character varying(20) NOT NULL,
    status character varying(20) NOT NULL,
    room character varying(100),
    reason text,
    CONSTRAINT schedule_exceptions_exception_type_check CHECK (((exception_type)::text = ANY ((ARRAY['CANCELLED'::character varying, 'MODIFIED'::character varying, 'MAKEUP'::character varying])::text[]))),
    CONSTRAINT schedule_exceptions_status_check CHECK (((status)::text = ANY ((ARRAY['DRAFT'::character varying, 'PUBLISHED'::character varying, 'REVOKED'::character varying])::text[])))
);

CREATE TABLE public.submissions (
    score double precision,
    submitted_at timestamp(6) with time zone NOT NULL,
    assignment_id uuid NOT NULL,
    id uuid NOT NULL,
    student_id uuid NOT NULL,
    feedback text,
    file_url character varying(255) NOT NULL
);

CREATE TABLE public.users (
    otp_failed_attempts integer NOT NULL,
    created_at timestamp(6) with time zone NOT NULL,
    otp_expires_at timestamp(6) with time zone,
    otp_last_sent_at timestamp(6) with time zone,
    updated_at timestamp(6) with time zone NOT NULL,
    id uuid NOT NULL,
    phone character varying(20),
    status character varying(20) NOT NULL,
    lecturer_id character varying(30),
    otp_purpose character varying(30),
    role character varying(30) NOT NULL,
    student_id character varying(30),
    academic_degree character varying(50),
    academic_rank character varying(50),
    cohort character varying(50),
    "position" character varying(50),
    otp_code character varying(64),
    education_program character varying(100),
    faculty character varying(100),
    avatar_url character varying(255),
    email character varying(255) NOT NULL,
    fcm_token character varying(255),
    full_name character varying(255) NOT NULL,
    password_hash character varying(255) NOT NULL,
    CONSTRAINT users_otp_purpose_check CHECK (((otp_purpose)::text = ANY ((ARRAY['REGISTER'::character varying, 'FORGOT_PASSWORD'::character varying])::text[]))),
    CONSTRAINT users_role_check CHECK (((role)::text = ANY ((ARRAY['ROLE_STUDENT'::character varying, 'ROLE_LECTURER'::character varying, 'ROLE_ADMIN'::character varying])::text[]))),
    CONSTRAINT users_status_check CHECK (((status)::text = ANY ((ARRAY['ACTIVE'::character varying, 'LOCKED'::character varying])::text[])))
);

ALTER TABLE public.assignments
    ADD CONSTRAINT assignments_pkey PRIMARY KEY (id);

ALTER TABLE public.attendance_records
    ADD CONSTRAINT attendance_records_pkey PRIMARY KEY (id);

ALTER TABLE public.attendance_records
    ADD CONSTRAINT attendance_records_session_id_device_id_key UNIQUE (session_id, device_id);

ALTER TABLE public.attendance_records
    ADD CONSTRAINT attendance_records_session_id_student_id_key UNIQUE (session_id, student_id);

ALTER TABLE public.attendance_sessions
    ADD CONSTRAINT attendance_sessions_pkey PRIMARY KEY (id);

ALTER TABLE public.class_members
    ADD CONSTRAINT class_members_class_id_student_id_key UNIQUE (class_id, student_id);

ALTER TABLE public.class_members
    ADD CONSTRAINT class_members_pkey PRIMARY KEY (id);

ALTER TABLE public.class_schedules
    ADD CONSTRAINT class_schedules_pkey PRIMARY KEY (id);

ALTER TABLE public.classes
    ADD CONSTRAINT classes_invite_code_key UNIQUE (invite_code);

ALTER TABLE public.classes
    ADD CONSTRAINT classes_pkey PRIMARY KEY (id);

ALTER TABLE public.materials
    ADD CONSTRAINT materials_pkey PRIMARY KEY (id);

ALTER TABLE public.pending_registrations
    ADD CONSTRAINT pending_registrations_email_key UNIQUE (email);

ALTER TABLE public.pending_registrations
    ADD CONSTRAINT pending_registrations_pkey PRIMARY KEY (id);

ALTER TABLE public.schedule_exceptions
    ADD CONSTRAINT schedule_exceptions_pkey PRIMARY KEY (id);

ALTER TABLE public.submissions
    ADD CONSTRAINT submissions_assignment_id_student_id_key UNIQUE (assignment_id, student_id);

ALTER TABLE public.submissions
    ADD CONSTRAINT submissions_pkey PRIMARY KEY (id);

ALTER TABLE public.users
    ADD CONSTRAINT users_email_key UNIQUE (email);

ALTER TABLE public.users
    ADD CONSTRAINT users_phone_key UNIQUE (phone);

ALTER TABLE public.users
    ADD CONSTRAINT users_pkey PRIMARY KEY (id);

ALTER TABLE public.assignments
    ADD CONSTRAINT fk_assignments_class FOREIGN KEY (class_id) REFERENCES public.classes(id);

ALTER TABLE public.submissions
    ADD CONSTRAINT fk_submissions_student FOREIGN KEY (student_id) REFERENCES public.users(id);

ALTER TABLE public.materials
    ADD CONSTRAINT fk_materials_class FOREIGN KEY (class_id) REFERENCES public.classes(id);

ALTER TABLE public.class_members
    ADD CONSTRAINT fk_class_members_class FOREIGN KEY (class_id) REFERENCES public.classes(id);

ALTER TABLE public.class_schedules
    ADD CONSTRAINT fk_class_schedules_class FOREIGN KEY (class_id) REFERENCES public.classes(id);

ALTER TABLE public.attendance_records
    ADD CONSTRAINT fk_attendance_records_session FOREIGN KEY (session_id) REFERENCES public.attendance_sessions(id);

ALTER TABLE public.schedule_exceptions
    ADD CONSTRAINT fk_schedule_exceptions_related_exception FOREIGN KEY (related_exception_id) REFERENCES public.schedule_exceptions(id);

ALTER TABLE public.classes
    ADD CONSTRAINT fk_classes_lecturer FOREIGN KEY (lecturer_id) REFERENCES public.users(id);

ALTER TABLE public.class_members
    ADD CONSTRAINT fk_class_members_student FOREIGN KEY (student_id) REFERENCES public.users(id);

ALTER TABLE public.attendance_records
    ADD CONSTRAINT fk_attendance_records_student FOREIGN KEY (student_id) REFERENCES public.users(id);

ALTER TABLE public.attendance_sessions
    ADD CONSTRAINT fk_attendance_sessions_class FOREIGN KEY (class_id) REFERENCES public.classes(id);

ALTER TABLE public.schedule_exceptions
    ADD CONSTRAINT fk_schedule_exceptions_class_schedule FOREIGN KEY (class_schedule_id) REFERENCES public.class_schedules(id);

ALTER TABLE public.schedule_exceptions
    ADD CONSTRAINT fk_schedule_exceptions_class FOREIGN KEY (class_id) REFERENCES public.classes(id);

ALTER TABLE public.submissions
    ADD CONSTRAINT fk_submissions_assignment FOREIGN KEY (assignment_id) REFERENCES public.assignments(id);

CREATE INDEX class_members_student_idx ON public.class_members (student_id);
CREATE INDEX classes_lecturer_idx ON public.classes (lecturer_id);
CREATE INDEX assignments_class_deadline_idx ON public.assignments (class_id, deadline);
CREATE INDEX materials_class_created_idx ON public.materials (class_id, created_at DESC);
CREATE INDEX attendance_sessions_class_created_idx ON public.attendance_sessions (class_id, created_at DESC);
CREATE INDEX class_schedules_class_idx ON public.class_schedules (class_id);
CREATE INDEX schedule_exceptions_class_date_idx ON public.schedule_exceptions (class_id, original_date DESC);
CREATE INDEX submissions_student_idx ON public.submissions (student_id);

GRANT SELECT, INSERT, UPDATE, DELETE ON TABLE
    public.assignments, public.attendance_records, public.attendance_sessions, public.class_members,
    public.class_schedules, public.classes, public.materials, public.pending_registrations,
    public.schedule_exceptions, public.submissions, public.users
TO uniclass_app;
