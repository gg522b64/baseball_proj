-- 데모 DB ticket_demo 의 Fixture 경기를 비운다.
-- 개발 DB ticket, 부하 DB ticket_load 에는 실행하지 않는다.
-- reservations 등 업무 데이터는 reset-business.sql 로 먼저 지운다.

DELETE FROM game_seats;
DELETE FROM game_section_prices;
DELETE FROM games;
