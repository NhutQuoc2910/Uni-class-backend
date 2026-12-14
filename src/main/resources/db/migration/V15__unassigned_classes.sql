ALTER TABLE classes
    ALTER COLUMN lecturer_id DROP NOT NULL,
    DROP CONSTRAINT fk_classes_lecturer,
    ADD CONSTRAINT fk_classes_lecturer FOREIGN KEY (lecturer_id) REFERENCES users(id) ON DELETE SET NULL;

ALTER TABLE stored_files
    ALTER COLUMN uploaded_by DROP NOT NULL,
    DROP CONSTRAINT stored_files_uploaded_by_fkey,
    ADD CONSTRAINT stored_files_uploaded_by_fkey FOREIGN KEY (uploaded_by) REFERENCES users(id) ON DELETE SET NULL;
