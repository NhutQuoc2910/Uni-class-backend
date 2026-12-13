CREATE TABLE admin_class_write_requests (
    admin_id uuid NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    request_id uuid NOT NULL,
    outcome text NOT NULL CHECK (outcome IN ('APPLIED', 'CANCELLED')),
    PRIMARY KEY (admin_id, request_id)
);

GRANT SELECT, INSERT ON admin_class_write_requests TO uniclass_app;
