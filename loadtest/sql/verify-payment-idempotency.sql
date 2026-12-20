SELECT
    (SELECT COUNT(*) FROM payments WHERE reservation_id = :reservation_id) AS payments,
    (SELECT status FROM reservations WHERE id = :reservation_id) AS reservation_status,
    (SELECT gs.status
     FROM reservations r
     JOIN game_seats gs ON gs.id = r.game_seat_id
     WHERE r.id = :reservation_id) AS seat_status,
    (SELECT COUNT(*) FROM outbox_events
     WHERE event_type = 'RESERVATION_CONFIRMED' AND aggregate_id = :reservation_id) AS confirmed_outbox;
