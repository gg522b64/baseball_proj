SELECT g.id
FROM games g
JOIN stadiums s ON s.id = g.stadium_id
JOIN teams ht ON ht.id = g.home_team_id
WHERE s.name = '사직 야구장'
  AND s.city = '부산'
  AND ht.name = '롯데 자이언츠'
ORDER BY g.starts_at ASC, g.id ASC
LIMIT 1;
