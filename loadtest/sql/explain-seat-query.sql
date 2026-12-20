-- 부하 테스트 DB에서만 실행한다. 좌석 조회 SQL 실행 계획 측정용.

EXPLAIN (ANALYZE, BUFFERS, FORMAT TEXT)
SELECT s.id, sec.code, s.row_label, s.seat_number, gsp.price, gs.status
FROM seats s
JOIN sections sec ON sec.id = s.section_id
LEFT JOIN game_section_prices gsp
  ON gsp.game_id = 1 AND gsp.section_id = s.section_id
LEFT JOIN game_seats gs
  ON gs.game_id = 1 AND gs.seat_id = s.id
WHERE sec.stadium_id = 2
ORDER BY sec.code, s.row_label, s.seat_number;

EXPLAIN (ANALYZE, BUFFERS, FORMAT TEXT)
SELECT s.id, sec.code, s.row_label, s.seat_number, gsp.price, gs.status
FROM seats s
JOIN sections sec ON sec.id = s.section_id
LEFT JOIN game_section_prices gsp
  ON gsp.game_id = 1 AND gsp.section_id = s.section_id
LEFT JOIN game_seats gs
  ON gs.game_id = 1 AND gs.seat_id = s.id
WHERE sec.stadium_id = 2
  AND s.section_id = 11
ORDER BY sec.code, s.row_label, s.seat_number;
