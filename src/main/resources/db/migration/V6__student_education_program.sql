ALTER TABLE academic_units ADD COLUMN education_program text;

UPDATE academic_units
SET education_program = CASE
    WHEN unit_key IN (
        'major-information-security-talented',
        'major-computer-science-talented',
        'major-computer-engineering-talented'
    ) THEN 'Đại học tài năng'
    WHEN unit_key IN (
        'major-computer-science-international',
        'major-computer-engineering-international',
        'major-networking-security-international'
    ) THEN 'Đại học liên kết quốc tế'
    ELSE 'Đại học chính quy'
END
WHERE role = 'ROLE_STUDENT';

ALTER TABLE academic_units ADD CONSTRAINT academic_units_education_program_check CHECK (
    (role = 'ROLE_STUDENT' AND education_program IS NOT NULL AND education_program IN (
        'Đại học chính quy', 'Đại học tài năng', 'Đại học liên kết quốc tế'
    )) OR (role = 'ROLE_LECTURER' AND education_program IS NULL)
);

UPDATE users AS u
SET education_program = au.education_program
FROM academic_units AS au
WHERE u.role = 'ROLE_STUDENT'
  AND au.role = u.role
  AND au.unit_key = u.academic_unit_key
  AND u.education_program IS DISTINCT FROM au.education_program;
