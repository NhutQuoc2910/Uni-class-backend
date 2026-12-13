ALTER TABLE admin_class_write_requests RENAME TO class_write_requests;
ALTER TABLE class_write_requests RENAME COLUMN admin_id TO actor_id;
