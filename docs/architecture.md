# 아키텍처

이 문서는 Phase 6-2까지 구현된 야구 티켓 예매 백엔드의 구성과 설계 판단을 정리한다.  
업무 정책의 기준은 `docs/requirements.md`이고, 기술 결정 이력은 `docs/decisions.md`에 있다.  
여기서는 실제 코드와 스키마를 기준으로 시스템이 어떻게 동작하는지만 설명한다.

이 프로젝트는 이직용 포트폴리오다. 실제 운영 서비스가 아니며, 결제는 외부 PG가 아니라 애플리케이션 내부 Mock 처리다.

## 1. 목적과 범위

목적은 좌석 선점 경쟁, 결제·취소 멱등성, Transactional Outbox, Kafka 재전달을 PostgreSQL 트랜잭션으로 다루는 백엔드를 코드와 테스트로 보여주는 것이다.

구현 범위:

- JWT 회원가입·로그인, USER/ADMIN 권한
- 구단·경기장·구역·물리 좌석 관리
- 경기 등록 시 판매 구역 `game_seats` 생성
- 공개 경기·좌석 조회
- 5분 좌석 선점, Lazy 만료, 30초 Scheduler
- 테스트 카드 등록, Mock 결제, 예매 취소
- Transactional Outbox, Kafka 발행·소비, Mock 알림, Mock 환불 완료
- 영구 실패 메시지의 PostgreSQL 격리와 관리자 재처리
- Testcontainers 통합 테스트, k6 부하 측정

범위 밖:

- 실제 카드사·PG 연동
- MCP 서버
- Redis를 이용한 선점·캐시·세션
- 다중 인스턴스 운영, 실제 트래픽, SLA

## 2. 전체 구성

단일 Spring Boot 애플리케이션이 REST API, 업무 트랜잭션, Outbox Publisher, Kafka Consumer, 만료 Scheduler를 함께 실행한다. 인프라는 Docker Compose로 올린다.

```
클라이언트
    │  HTTP / JSON
    ▼
Spring Boot 앱 (모듈러 모놀리스)
    ├── REST Controller
    ├── Service 트랜잭션
    ├── Outbox Publisher (2초)
    ├── Kafka Listener
    └── Hold Expiration Scheduler (30초)
         │              │
         ▼              ▼
   PostgreSQL 16     Kafka 4.1
   (최종 정합성)     (비동기 전달)
```

로컬 개발 Compose는 PostgreSQL `5432`, Redis `6379`, Kafka `9092`를 올린다.  
부하 테스트는 별도 Compose(`ticket-load`)와 DB `ticket_load`를 사용한다.

애플리케이션은 Flyway로 스키마를 적용하고, JPA `ddl-auto=validate`로 Entity와 테이블이 맞는지 확인한다.

## 3. 기술 역할

| 기술 | 버전 | 실제 역할 |
| --- | --- | --- |
| Java | 21 | 애플리케이션 언어 |
| Spring Boot | 4.2.0 | REST, 보안, 트랜잭션, 스케줄링 |
| PostgreSQL | 16.11 | 업무 데이터의 최종 저장소. 행 잠금, 부분 UNIQUE, `clock_timestamp()` |
| Apache Kafka | 4.1.1 | 예매 확정·환불 요청 이벤트의 비동기 전달 |
| Redis | 7.4.6 | Compose와 Testcontainers에서 기동한다. 핵심 업무 로직은 Redis를 읽거나 쓰지 않는다 |
| Flyway | Boot BOM | `V1`~`V6` 스키마·시드 |
| HikariCP | 기본값 max 10 | DB 커넥션 풀. Phase 6-2에서 20/30은 측정 후 유지하지 않았다 |

Redis에 대해 코드로 확인한 사실:

- `build.gradle`에 `spring-boot-starter-data-redis`가 있다.
- `application.yml`은 Redis repository를 끈다.
- `src/main/java`에는 `RedisTemplate` 사용이 없다.
- 선점 만료는 Redis TTL이 아니라 `reservations.hold_expires_at`과 DB 시각으로 판단한다.
- 좌석 조회 캐시도 Redis에 두지 않는다.

Kafka Producer는 `acks=all`과 `enable.idempotence=true`를 사용한다. 이것은 브로커 재시도 구간의 Producer 중복을 줄이는 설정이다. Consumer 측 Exactly-once 처리를 의미하지 않는다.

## 4. 모듈러 모놀리스

배포 단위는 하나다. 패키지는 기능별로 나눈다.

```
com.baseball.ticket
├── auth / user
├── team / stadium / seat / game
├── reservation / payment / refund
├── notification / outbox
└── common
```

같은 프로세스 안에서 결제 커밋과 Outbox 기록을 한 트랜잭션으로 묶을 수 있다.  
알림·환불 완료는 Kafka로 분리해 API 응답이 Consumer 처리를 기다리지 않게 한다.

`requirements.md`와 README에 적힌 MCP 서버는 아직 구현하지 않았다. 공개 조회 API는 MCP가 호출할 수 있도록 열어 두었을 뿐, 별도 실행 단위는 없다.

## 5. 주요 도메인과 테이블

물리 좌석과 경기별 판매 좌석을 분리한다.

| 구분 | 테이블 | 의미 |
| --- | --- | --- |
| 회원 | `users` | 이메일, 비밀번호 해시, USER/ADMIN |
| 장소 | `stadiums`, `sections`, `seats` | 경기장, 구역, 물리 좌석 |
| 구단 | `teams` | 홈경기장은 선택. 잠실처럼 여러 구단이 공유 가능 |
| 경기 | `games`, `game_section_prices`, `game_seats` | 경기, 판매 구역 가격, 경기별 좌석 상태 |
| 예매 | `reservations` | 선점·확정·취소 이력과 가격 스냅샷 |
| 결제 | `test_cards`, `payments`, `idempotency_keys` | Mock 카드, 결제 결과, 멱등 키 |
| 환불 | `refunds` | `REQUESTED` → `COMPLETED` |
| 이벤트 | `outbox_events`, `consumed_events` | 발행 대기, Consumer 처리 이력 |
| 알림 | `notifications` | 예매 확정 Mock 알림 |
| 격리 | `failed_consumer_events` | 영구 실패 메시지. Flyway `V6` |

좌석 상태:

- `game_seats.status`: `AVAILABLE` / `HELD` / `SOLD`
- `reservations.status`: `HELD` / `EXPIRED` / `PAYMENT_FAILED` / `CONFIRMED` / `CANCELLED`

한 경기의 한 좌석, 한 사용자의 한 경기에는 활성 예약(`HELD` 또는 `CONFIRMED`)이 최대 1건이다.  
이 규칙은 서비스 잠금과 `V3` 부분 UNIQUE 인덱스가 함께 지킨다.

`payments`는 `UNIQUE(reservation_id)`다. 한 예약에는 결제 행이 최대 1건이다. 결제 실패 예약은 종료 상태이므로, 성공하려면 새 선점이 필요하다.

시드 데이터:

- `V4`: KBO 구단 10, 경기장 9
- `V5`: 경기장당 가상 좌석 10,000석, 합계 90,000석
- 경기는 시드하지 않는다. ADMIN이 등록할 때 `game_seats`를 만든다.

## 6. 핵심 업무 흐름

### 6.1 경기 등록 → 좌석 생성

ADMIN이 `POST /api/v1/admin/games`로 경기를 등록한다.

1. 경기장 행을 `FOR UPDATE`로 잠근다.
2. 홈 구단 행을 잠근다.
3. `clock_timestamp()`로 등록 가능 시각을 판정한다.
4. 판매 시작은 경기일 KST 기준 7일 전 00:00이다.
5. `games`, `game_section_prices`를 저장한 뒤, 판매 구역의 기존 물리 좌석만 `INSERT ... SELECT`로 `game_seats`에 넣는다. 초기 상태는 `AVAILABLE`이다.

판매 시작 이후에는 신규 경기를 등록하지 않는다.  
판매 시작 전에 물리 좌석이 추가되면, 좌석 등록 트랜잭션이 같은 경기장 행을 잠근 뒤 조건에 맞는 경기의 `game_seats`를 보충한다.

### 6.2 선점

인증 사용자가 `POST /api/v1/games/{gameId}/seats/{seatId}/holds`를 호출한다.

1. 요청 사용자 행을 잠근다.
2. 대상 `game_seats`와, 필요하면 기존 활성 예약의 좌석을 ID 오름차순으로 잠근다.
3. 관련 `reservations`를 잠근다.
4. DB 시각으로 만료된 선점을 정리하고, 판매 시간과 좌석 상태를 확인한다.
5. 예약 `HELD`, 좌석 `HELD`, 가격 스냅샷, 만료 시각(`held_at + 5분`)을 저장한다.

경기장 행은 잠그지 않는다. 서로 다른 좌석 선점이 경기장 단위로 직렬화되지 않게 하기 위해서다.

### 6.3 Mock 결제

`POST /api/v1/reservations/{reservationId}/payments`에 `Idempotency-Key`와 카드 ID를 보낸다.

- 금액은 예약의 `price_snapshot`이다.
- 카드 만료는 고정 실패다. 그 외 확률 실패율 기본값은 0이다.
- 성공: 예약 `CONFIRMED`, 좌석 `SOLD`, `payments.SUCCEEDED`, Outbox `RESERVATION_CONFIRMED`
- 실패: 예약 `PAYMENT_FAILED`, 좌석 `AVAILABLE`, `payments.FAILED`. Outbox는 만들지 않는다.

결제 API는 Kafka 발행을 기다리지 않는다.

### 6.4 취소

`POST /api/v1/reservations/{reservationId}/cancellations`에 `Idempotency-Key`를 보낸다.

조건: 본인 `CONFIRMED` 예약, 성공 결제, DB 시각이 경기 시작 2시간 전 이하.

성공 시 한 트랜잭션에서:

- 예약 `CANCELLED`
- 좌석 `AVAILABLE`
- 환불 `REQUESTED`
- Outbox `REFUND_REQUESTED`

환불 완료를 기다리지 않고 좌석을 반환하므로, 다른 사용자가 바로 다시 선점할 수 있다.

## 7. Kafka 비동기 흐름

```
결제/취소 커밋
    → outbox_events PENDING
        → Publisher가 SKIP LOCKED로 1건 선점
            → Kafka 토픽 발행, ack 확인
                → PUBLISHED
                    → Consumer가 consumed_events로 멱등 처리
                        → 알림 저장 또는 환불 COMPLETED
```

토픽:

- `ticket.reservation-confirmed` → Mock 알림
- `ticket.refund-requested` → Mock 환불 완료

메시지 Key는 `reservationId` 문자열이다.  
상세한 재전달·격리·재처리는 `docs/messaging.md`에 있다.

## 8. PostgreSQL을 최종 정합성 기준으로 둔 이유

좌석 판매에서 잘못된 성공은 같은 좌석이 두 사용자에게 팔리는 결과로 이어진다.  
그래서 선점·결제·취소의 성공 여부는 PostgreSQL 커밋을 기준으로 한다.

선택한 이유:

- 행 잠금으로 동일 좌석 요청을 직렬화할 수 있다.
- 부분 UNIQUE 인덱스가 애플리케이션 버그의 마지막 방어선이 된다.
- `clock_timestamp()`로 여러 인스턴스·스레드가 같은 시각 기준을 쓸 수 있다.
- 결제 성공과 Outbox 기록을 한 트랜잭션에 넣을 수 있다.

트레이드오프:

- 동일 좌석 요청은 잠금 대기 때문에 지연이 커진다. Phase 6-1에서 동일 좌석 100명 선점 p95는 608.23 / 613.95 / 609.09 ms였다.
- 좌석 조회도 DB를 직접 읽는다. 캐시로 조회를 빠르게 만들 수는 있지만, 좌석 상태의 기준으로는 쓰지 않았다.
- Redis TTL로 선점을 만료시키면 DB 상태와 어긋날 수 있어 사용하지 않았다.

시간 판정은 애플리케이션 시계가 아니라 `DatabaseClock`이 읽는 PostgreSQL `clock_timestamp()`다.  
잠금 대기 중에 판매 시작·만료·취소 마감이 지나도, 잠금 획득 이후의 DB 시각으로 다시 판단한다.

## 9. 관련 문서

| 문서 | 내용 |
| --- | --- |
| `docs/concurrency.md` | 잠금 순서, 부분 UNIQUE, 만료·결제 경합, 멱등 키 |
| `docs/messaging.md` | Outbox, at-least-once, 격리, 재처리 |
| `docs/performance.md` | Phase 6-1 Baseline, Phase 6-2 좌석 조회 개선 |
| `docs/api.md` | 실제 Controller 기준 API |
| `docs/testing.md` | 단위·통합·부하 테스트 |
| `docs/requirements.md` | 확정 업무 정책 |
| `docs/decisions.md` | 기술 결정 이력 |
