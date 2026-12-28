SELECT g.id
FROM games g
JOIN stadiums s ON s.id = g.stadium_id
WHERE s.name = '서울 잠실야구장' AND s.city = '서울'
ORDER BY g.id DESC
LIMIT 1;
