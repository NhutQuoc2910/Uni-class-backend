CREATE TABLE stored_files (
    storage_key varchar(140) PRIMARY KEY,
    uploaded_by uuid NOT NULL REFERENCES users(id),
    content_type varchar(120) NOT NULL,
    size_bytes bigint NOT NULL CHECK (size_bytes > 0 AND size_bytes <= 26214400),
    created_at timestamptz NOT NULL,
    first_attached_at timestamptz,
    CHECK (storage_key ~ '^(materials|assignments|submissions|avatars)/[A-Za-z0-9_-][A-Za-z0-9._-]{0,127}$'
           AND position('..' IN storage_key) = 0),
    CHECK (storage_key NOT LIKE 'avatars/%' OR content_type IN ('image/jpeg', 'image/png', 'image/gif'))
);

CREATE INDEX stored_files_uploaded_by_idx ON stored_files (uploaded_by);
CREATE INDEX materials_managed_file_url_idx ON materials (file_url)
    WHERE file_url LIKE '/api/v1/storage/files/materials/%'
      AND upper(trim(coalesce(file_type, ''))) NOT IN ('ANNOUNCEMENT', 'URGENT_ANNOUNCEMENT');
CREATE INDEX assignments_attachment_url_idx ON assignments (attachment_url);
CREATE INDEX submissions_file_url_idx ON submissions (file_url);
CREATE INDEX users_avatar_url_idx ON users (avatar_url);

GRANT SELECT, INSERT, UPDATE, DELETE ON stored_files TO uniclass_app;
