SELECT sec.id
FROM sections sec
JOIN stadiums s ON s.id = sec.stadium_id
WHERE s.name = '서울 잠실야구장' AND s.city = '서울' AND sec.code = 'S01';
