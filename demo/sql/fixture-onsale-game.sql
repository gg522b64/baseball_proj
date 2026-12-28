-- 판매 중인 경기 Fixture. ticket_demo 에서만 실행한다.
-- 개발 DB ticket, 부하 DB ticket_load 에는 실행하지 않는다.
-- 경기 등록 API의 BR-152/BR-153 시간 검증은 변경하지 않는다.
-- 잠실 홈경기, 전 구역 판매, game_seats는 판매 구역 물리 좌석 전체.

WITH stadium AS (
    SELECT id FROM stadiums WHERE name = '서울 잠실야구장' AND city = '서울'
),
home AS (
    SELECT id FROM teams WHERE name = 'LG 트윈스'
),
away AS (
    SELECT id FROM teams WHERE name = '두산 베어스'
),
starts AS (
    SELECT (
        (((clock_timestamp() AT TIME ZONE 'Asia/Seoul')::date + 3)::timestamp + time '18:30')
        AT TIME ZONE 'Asia/Seoul'
    ) AS starts_at
),
upsert_game AS (
    INSERT INTO games (home_team_id, away_team_id, stadium_id, starts_at, sales_starts_at)
    SELECT
        home.id,
        away.id,
        stadium.id,
        starts.starts_at,
        ((((starts.starts_at AT TIME ZONE 'Asia/Seoul')::date - 7)::timestamp) AT TIME ZONE 'Asia/Seoul')
    FROM home, away, stadium, starts
    ON CONFLICT (stadium_id, starts_at) DO UPDATE
        SET home_team_id = EXCLUDED.home_team_id
    RETURNING id, stadium_id
)
INSERT INTO game_section_prices (game_id, stadium_id, section_id, price)
SELECT upsert_game.id, upsert_game.stadium_id, sections.id, 15000
FROM upsert_game
JOIN sections ON sections.stadium_id = upsert_game.stadium_id
ON CONFLICT (game_id, section_id) DO NOTHING;

INSERT INTO game_seats (game_id, section_id, seat_id, status, created_at)
SELECT g.id, s.section_id, s.id, 'AVAILABLE', clock_timestamp()
FROM games g
JOIN stadiums st ON st.id = g.stadium_id
JOIN sections sec ON sec.stadium_id = st.id
JOIN seats s ON s.section_id = sec.id
WHERE st.name = '서울 잠실야구장'
  AND st.city = '서울'
  AND g.starts_at = (
        (((clock_timestamp() AT TIME ZONE 'Asia/Seoul')::date + 3)::timestamp + time '18:30')
        AT TIME ZONE 'Asia/Seoul'
  )
  AND NOT EXISTS (
        SELECT 1 FROM game_seats gs WHERE gs.game_id = g.id AND gs.seat_id = s.id
  );
