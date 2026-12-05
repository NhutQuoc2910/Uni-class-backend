SELECT
    file.storage_key,
    file.size_bytes,
    file.created_at,
    file.first_attached_at,
    CASE
        WHEN file.first_attached_at IS NULL THEN 'never_attached'
        ELSE 'detached'
    END AS status
FROM stored_files AS file
WHERE NOT EXISTS (
    SELECT 1
    FROM materials
    WHERE file_url = '/api/v1/storage/files/' || file.storage_key
      AND file_url LIKE '/api/v1/storage/files/materials/%'
      AND upper(trim(coalesce(file_type, ''))) NOT IN ('ANNOUNCEMENT', 'URGENT_ANNOUNCEMENT')
)
AND NOT EXISTS (
    SELECT 1 FROM assignments
    WHERE attachment_url = '/api/v1/storage/files/' || file.storage_key
)
AND NOT EXISTS (
    SELECT 1 FROM submissions
    WHERE file_url = '/api/v1/storage/files/' || file.storage_key
)
AND NOT EXISTS (
    SELECT 1 FROM users
    WHERE avatar_url = '/api/v1/storage/files/' || file.storage_key
)
ORDER BY file.created_at, file.storage_key;
