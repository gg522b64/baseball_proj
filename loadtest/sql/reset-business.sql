-- 부하 테스트 DB의 업무 데이터만 초기화한다. 개발 DB ticket 에는 실행하지 않는다.
-- 시드 구단·경기장·물리 좌석, 테스트 사용자·카드, Fixture 경기는 유지한다.

TRUNCATE TABLE
    failed_consumer_events,
    idempotency_keys,
    notifications,
    consumed_events,
    outbox_events,
    refunds,
    payments,
    reservations
RESTART IDENTITY CASCADE;

UPDATE game_seats
SET status = 'AVAILABLE';
