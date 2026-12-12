CREATE TABLE academic_units (
    unit_key varchar(80) PRIMARY KEY,
    role varchar(30) NOT NULL CHECK (role IN ('ROLE_STUDENT', 'ROLE_LECTURER')),
    unit_number integer NOT NULL CHECK (unit_number BETWEEN 1 AND 99),
    name text NOT NULL CHECK (name <> '' AND name = normalize(trim(name), NFC)),
    faculty_name text,
    UNIQUE (role, unit_number),
    UNIQUE (role, unit_key),
    UNIQUE (role, unit_key, unit_number),
    CHECK (role <> 'ROLE_STUDENT' OR faculty_name IS NOT NULL)
);

-- Freeze the initial assignments. Later batches start at each role's next number.
WITH initial_units(unit_key, role, name, faculty_name) AS (VALUES
    ('major-information-security', 'ROLE_STUDENT', 'An toàn thông tin', 'Mạng máy tính và Truyền thông'),
    ('major-information-security-talented', 'ROLE_STUDENT', 'An toàn thông tin chương trình tài năng', 'Mạng máy tính và Truyền thông'),
    ('major-information-technology', 'ROLE_STUDENT', 'Công nghệ thông tin', 'Công nghệ thông tin'),
    ('major-information-technology-english', 'ROLE_STUDENT', 'Công nghệ thông tin tăng cường tiếng Anh', 'Công nghệ thông tin'),
    ('major-information-technology-vietnam-japan', 'ROLE_STUDENT', 'Công nghệ thông tin Việt - Nhật', 'Công nghệ thông tin'),
    ('major-information-systems', 'ROLE_STUDENT', 'Hệ thống thông tin', 'Hệ thống thông tin'),
    ('major-data-science', 'ROLE_STUDENT', 'Khoa học dữ liệu', 'Khoa học và Kỹ thuật thông tin'),
    ('major-computer-science', 'ROLE_STUDENT', 'Khoa học máy tính', 'Khoa học máy tính'),
    ('major-computer-science-international', 'ROLE_STUDENT', 'Khoa học máy tính chương trình liên kết quốc tế', 'Khoa học máy tính'),
    ('major-computer-science-talented', 'ROLE_STUDENT', 'Khoa học máy tính chương trình tài năng', 'Khoa học máy tính'),
    ('major-computer-engineering', 'ROLE_STUDENT', 'Kỹ thuật máy tính', 'Kỹ thuật máy tính'),
    ('major-computer-engineering-international', 'ROLE_STUDENT', 'Kỹ thuật máy tính chương trình liên kết quốc tế', 'Kỹ thuật máy tính'),
    ('major-computer-engineering-talented', 'ROLE_STUDENT', 'Kỹ thuật máy tính chương trình tài năng', 'Kỹ thuật máy tính'),
    ('major-software-engineering', 'ROLE_STUDENT', 'Kỹ thuật phần mềm', 'Công nghệ phần mềm'),
    ('major-networking-security-international', 'ROLE_STUDENT', 'Mạng máy tính và an toàn thông tin chương trình liên kết quốc tế', 'Mạng máy tính và Truyền thông'),
    ('major-networking-data-communications', 'ROLE_STUDENT', 'Mạng máy tính và truyền thông dữ liệu', 'Mạng máy tính và Truyền thông'),
    ('major-integrated-circuit-design', 'ROLE_STUDENT', 'Thiết kế vi mạch', 'Kỹ thuật máy tính'),
    ('major-e-commerce', 'ROLE_STUDENT', 'Thương mại điện tử', 'Hệ thống thông tin'),
    ('major-mathematics', 'ROLE_STUDENT', 'Toán học', 'Khoa học và Kỹ thuật thông tin'),
    ('major-mathematical-informatics', 'ROLE_STUDENT', 'Toán tin', 'Khoa học và Kỹ thuật thông tin'),
    ('major-applied-mathematics', 'ROLE_STUDENT', 'Toán ứng dụng', 'Khoa học và Kỹ thuật thông tin'),
    ('major-artificial-intelligence', 'ROLE_STUDENT', 'Trí tuệ nhân tạo', 'Khoa học máy tính'),
    ('major-multimedia-communications', 'ROLE_STUDENT', 'Truyền thông đa phương tiện', 'Hệ thống thông tin'),
    ('faculty-mathematics-physics', 'ROLE_LECTURER', 'Bộ môn Toán - Lý', NULL),
    ('faculty-software-engineering', 'ROLE_LECTURER', 'Công nghệ phần mềm', NULL),
    ('faculty-information-systems', 'ROLE_LECTURER', 'Hệ thống thông tin', NULL),
    ('faculty-computer-science', 'ROLE_LECTURER', 'Khoa học máy tính', NULL),
    ('faculty-information-science-engineering', 'ROLE_LECTURER', 'Khoa học và Kỹ thuật thông tin', NULL),
    ('faculty-computer-engineering', 'ROLE_LECTURER', 'Kỹ thuật máy tính', NULL),
    ('faculty-networking-communications', 'ROLE_LECTURER', 'Mạng máy tính và Truyền thông', NULL)
)
INSERT INTO academic_units (unit_key, role, name, faculty_name, unit_number)
SELECT unit_key, role, normalize(trim(name), NFC), faculty_name,
       row_number() OVER (PARTITION BY role ORDER BY normalize(trim(name), NFC) COLLATE "vi-x-icu", unit_key COLLATE "C")
FROM initial_units;

CREATE TABLE academic_code_counters (
    role varchar(30) NOT NULL,
    issue_year integer NOT NULL CHECK (issue_year BETWEEN 1000 AND 9999),
    unit_key varchar(80) NOT NULL,
    last_ordinal integer NOT NULL CHECK (last_ordinal BETWEEN 0 AND 999),
    PRIMARY KEY (role, issue_year, unit_key),
    FOREIGN KEY (role, unit_key) REFERENCES academic_units (role, unit_key)
);

ALTER TABLE pending_registrations
    ADD COLUMN academic_unit_key varchar(80),
    ADD FOREIGN KEY (role, academic_unit_key) REFERENCES academic_units (role, unit_key);

ALTER TABLE users
    ADD COLUMN academic_issue_year integer CHECK (academic_issue_year BETWEEN 1000 AND 9999),
    ADD COLUMN academic_unit_key varchar(80),
    ADD COLUMN academic_unit_number integer GENERATED ALWAYS AS
        (substring(coalesce(student_id, lecturer_id) from 5 for 2)::integer) STORED,
    ADD FOREIGN KEY (role, academic_unit_key, academic_unit_number)
        REFERENCES academic_units (role, unit_key, unit_number),
    ADD CONSTRAINT users_academic_code_check CHECK (
        CASE WHEN role = 'ROLE_ADMIN' THEN
            student_id IS NULL AND lecturer_id IS NULL AND academic_issue_year IS NULL AND academic_unit_key IS NULL
        ELSE
            academic_issue_year IS NOT NULL AND academic_unit_key IS NOT NULL AND
            substring(coalesce(student_id, lecturer_id) from 3 for 2) = right(academic_issue_year::text, 2) AND
            ((role = 'ROLE_STUDENT' AND student_id IS NOT NULL AND student_id ~ '^SV[0-9]{7}$' AND lecturer_id IS NULL)
             OR (role = 'ROLE_LECTURER' AND lecturer_id IS NOT NULL AND lecturer_id ~ '^GV[0-9]{7}$' AND student_id IS NULL))
        END
    ),
    ADD UNIQUE (student_id),
    ADD UNIQUE (lecturer_id);

GRANT SELECT ON academic_units TO uniclass_app;
GRANT SELECT, INSERT, UPDATE ON academic_code_counters TO uniclass_app;
