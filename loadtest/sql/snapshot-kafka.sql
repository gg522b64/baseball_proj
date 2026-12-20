SELECT
    (SELECT COUNT(*) FROM outbox_events WHERE publish_status = 'PENDING') AS outbox_pending,
    (SELECT COUNT(*) FROM outbox_events WHERE publish_status = 'PUBLISHED') AS outbox_published,
    (SELECT COUNT(*) FROM notifications) AS notifications,
    (SELECT COUNT(*) FROM refunds WHERE status = 'REQUESTED') AS refunds_requested,
    (SELECT COUNT(*) FROM refunds WHERE status = 'COMPLETED') AS refunds_completed,
    (SELECT COUNT(*) FROM consumed_events) AS consumed_events;
