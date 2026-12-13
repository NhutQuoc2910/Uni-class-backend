UPDATE notification_intent
SET title = 'Có điểm mới', body = 'Mở UniClass để xem điểm.'
WHERE category = 'GRADE';

UPDATE notification_event
SET title = 'Có điểm mới', body = 'Mở UniClass để xem điểm.'
WHERE category = 'GRADE';
