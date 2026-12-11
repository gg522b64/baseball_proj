-- Phase 2-3: Virtual sections and 90,000 test seats for the 9 initial KBO stadiums (BO-02)
-- 9 stadiums x 10 sections (S01~S10) x 20 rows (A~T) x 50 seats (1~50) = 90,000 seats
-- Strictly fails on unexpected duplicate conflicts (no ON CONFLICT DO NOTHING).

INSERT INTO sections (stadium_id, code, name)
SELECT
    s.id,
    'S' || lpad(gs.n::text, 2, '0'),
    '테스트 구역 ' || lpad(gs.n::text, 2, '0')
FROM stadiums s
CROSS JOIN generate_series(1, 10) AS gs(n)
WHERE (s.name, s.city) IN (
    ('대구 삼성 라이온즈 파크', '대구'),
    ('서울 잠실야구장', '서울'),
    ('사직 야구장', '부산'),
    ('인천 SSG 랜더스필드', '인천'),
    ('광주-기아 챔피언스 필드', '광주'),
    ('수원 케이티 위즈 파크', '수원'),
    ('창원NC파크', '창원'),
    ('대전 한화생명 볼파크', '대전'),
    ('고척 스카이돔', '서울')
)
ORDER BY s.id, gs.n;

INSERT INTO seats (section_id, row_label, seat_number)
SELECT
    sec.id,
    chr(64 + r.row_idx),
    n.seat_num
FROM sections sec
CROSS JOIN generate_series(1, 20) AS r(row_idx)
CROSS JOIN generate_series(1, 50) AS n(seat_num)
WHERE sec.code BETWEEN 'S01' AND 'S10'
ORDER BY sec.id, r.row_idx, n.seat_num;
