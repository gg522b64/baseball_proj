# Phase 6-1 부하 테스트

개발용 `docker-compose.yml` / DB `ticket`(5432)과 **분리된** 환경이다.  
개발 DB 데이터는 삭제하거나 초기화하지 않는다.

## 구성

| 구성 | 개발 | 부하 테스트 |
| --- | --- | --- |
| Compose | `docker-compose.yml` | `docker-compose.load.yml` (`-p ticket-load`) |
| PostgreSQL | `localhost:5432` / `ticket` | `localhost:5433` / `ticket_load` |
| Redis | `6379` | `6380` |
| Kafka | `9092` | `9094` |
| App | profile `local`, `8080` | profile `load`, `8081` |

부하 테스트 Compose는 반드시 프로젝트 이름 `ticket-load`로 실행한다.  
`-p` 없이 실행하면 개발 Compose와 프로젝트 이름이 겹친다.

```powershell
docker compose -p ticket-load -f docker-compose.load.yml up -d
$env:SPRING_PROFILES_ACTIVE = "load"
.\gradlew.bat bootRun
```

Flyway V1~V6와 90,000석 시드는 부하 테스트 DB에 그대로 적용된다.

## 판매 중 경기 Fixture

경기 등록 API는 판매 시작 이후 등록을 거부한다(BR-152, BR-153).  
이미 판매 중인 경기는 `loadtest/sql/fixture-onsale-game.sql`로 **ticket_load에만** 넣는다. 등록 API 시간 정책은 바꾸지 않는다.

사용자·카드는 재현 가능한 이메일 `load-user-001@example.com` … 로 API 가입한다.

## 초기화

업무 데이터만 지우고 시드·사용자·카드·경기는 유지한다.

```powershell
Get-Content loadtest\sql\reset-business.sql | docker exec -i ticket-load-postgres psql -U ticket -d ticket_load
```

개발 DB `ticket`에는 이 SQL을 실행하지 않는다.

## k6

사전 설치: Grafana k6. 스크립트는 `loadtest/k6`에 있다.

| 파일 | 시나리오 |
| --- | --- |
| `a-hold-contention.js` | 동일 좌석 100명 선점 |
| `b-hold-distinct.js` | 서로 다른 좌석 100명 선점 |
| `c-seat-query.js` | 전체 10,000석 / 구역 1,000석 조회 |
| `d-payment-idempotency.js` | 동일 예약·동일 멱등 키 동시 결제 |
| `e-prepare-payments.js` | Kafka 측정용 다수 결제 |

k6 VU 시작은 같은 밀리초를 보장하지 않는다. 동일 좌석 100명 동시 선점의 정합성 보장은 `SeatHoldIT.allowsOnlyOneWinnerAmongOneHundredConcurrentHolds`의 CountDownLatch 테스트를 기준으로 한다.

## 측정

성능 목표값은 두지 않는다. Baseline의 p50/p95/p99, RPS, 비즈니스 충돌, 기술 실패를 기록한다.

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File loadtest\scripts\run-baseline.ps1
```

결과는 `loadtest/results`에 저장한다. 측정 기록은 `docs/phase6-1-baseline.md`와 `docs/phase6-2-seat-query.md`를 본다.

Phase 6-2부터 부하 PostgreSQL에만 `pg_stat_statements`를 켠다. 개발 DB에는 적용하지 않는다.
