-- 시나리오 A 이후 정합성. psql 변수 game_id, seat_id 를 받는다.

SELECT
    (SELECT COUNT(*) FROM reservations r
     JOIN game_seats gs ON gs.id = r.game_seat_id
     WHERE r.game_id = :game_id
       AND gs.seat_id = :seat_id
       AND r.status IN ('HELD', 'CONFIRMED')) AS active_reservations,
    (SELECT gs.status FROM game_seats gs
     WHERE gs.game_id = :game_id AND gs.seat_id = :seat_id) AS game_seat_status,
    (SELECT COUNT(*) FROM reservations r
     WHERE r.game_id = :game_id AND r.status IN ('HELD', 'CONFIRMED')) AS active_reservations_in_game;
