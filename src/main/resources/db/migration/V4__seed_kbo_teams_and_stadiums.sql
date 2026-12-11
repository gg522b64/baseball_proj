-- Phase 2-2: Initial KBO 9 stadiums, 10 teams, and home stadium mappings
-- Source of Truth: docs/requirements.md section 3
-- Virtual sections and 90,000 test seats are intentionally NOT created here (BO-02 pending approval).

INSERT INTO stadiums (name, city, reference_capacity)
VALUES
    ('대구 삼성 라이온즈 파크', '대구', 24000),
    ('서울 잠실야구장', '서울', 23750),
    ('사직 야구장', '부산', 23200),
    ('인천 SSG 랜더스필드', '인천', 23000),
    ('광주-기아 챔피언스 필드', '광주', 20500),
    ('수원 케이티 위즈 파크', '수원', 18700),
    ('창원NC파크', '창원', 18128),
    ('대전 한화생명 볼파크', '대전', 17000),
    ('고척 스카이돔', '서울', 16000)
ON CONFLICT (name, city) DO NOTHING;

INSERT INTO teams (name, home_stadium_id)
VALUES
    ('삼성 라이온즈', (SELECT id FROM stadiums WHERE name = '대구 삼성 라이온즈 파크' AND city = '대구')),
    ('LG 트윈스', (SELECT id FROM stadiums WHERE name = '서울 잠실야구장' AND city = '서울')),
    ('두산 베어스', (SELECT id FROM stadiums WHERE name = '서울 잠실야구장' AND city = '서울')),
    ('롯데 자이언츠', (SELECT id FROM stadiums WHERE name = '사직 야구장' AND city = '부산')),
    ('SSG 랜더스', (SELECT id FROM stadiums WHERE name = '인천 SSG 랜더스필드' AND city = '인천')),
    ('KIA 타이거즈', (SELECT id FROM stadiums WHERE name = '광주-기아 챔피언스 필드' AND city = '광주')),
    ('KT 위즈', (SELECT id FROM stadiums WHERE name = '수원 케이티 위즈 파크' AND city = '수원')),
    ('NC 다이노스', (SELECT id FROM stadiums WHERE name = '창원NC파크' AND city = '창원')),
    ('한화 이글스', (SELECT id FROM stadiums WHERE name = '대전 한화생명 볼파크' AND city = '대전')),
    ('키움 히어로즈', (SELECT id FROM stadiums WHERE name = '고척 스카이돔' AND city = '서울'))
ON CONFLICT (name) DO NOTHING;
