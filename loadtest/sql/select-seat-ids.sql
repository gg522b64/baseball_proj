SELECT s.id
FROM seats s
JOIN sections sec ON sec.id = s.section_id
JOIN stadiums st ON st.id = sec.stadium_id
WHERE st.name = '서울 잠실야구장' AND st.city = '서울'
ORDER BY sec.code, s.row_label, s.seat_number
LIMIT 120;
