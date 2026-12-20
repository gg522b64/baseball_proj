# Decisions & Open Items

이 문서는 **기술 결정 사항**과 **아직 확정되지 않은 항목**을 관리한다.

## 문서 우선순위

| 문서 | 역할 |
| --- | --- |
| `requirements.md` | 확정된 비즈니스 정책의 Source of Truth |
| `erd.md` | PostgreSQL 실행 검증 전 기술 설계 초안 |
| `decisions.md` (본 문서) | 기술 결정 기록 및 미확정 항목 관리 |
| `phase1-bootstrap.md` / `phase6-1-baseline.md` / README | Phase 구현 상태 및 검증 결과 |

충돌 시 `requirements.md`의 확정 비즈니스 정책이 우선한다.  
`erd.md`의 상태명·DDL·인덱스·잠금 제안은 검증 전 초안이며, 본 문서의 OPEN을 임의로 닫는 근거가 되지 않는다.

---

## 1. 확정 사항

### 1.1 Phase 1 부트스트랩 (기술 결정)

- Spring Boot **4.2.0**, Java **21**, Gradle Wrapper **8.14.3**
- 모듈러 모놀리스, 기능별 패키지 구조
- Docker Compose: PostgreSQL **16.11**, Redis **7.4.6**, Apache Kafka **4.1.1**
- Flyway `V1__baseline.sql`은 플레이스홀더만 존재. 도메인 DDL은 Phase 2에서 검증 후 추가
- 비즈니스 시간대: `Asia/Seoul` (KST)
- JWT·도메인 API·예매/결제/환불/Outbox는 Phase 1 범위 밖

### 1.2 초기 데이터 (비즈니스 확정 — `requirements.md` SoT)

- KBO 구단 **10개**, 경기장 **9개**, 잠실야구장 LG/두산 공동 홈 (`V4__seed_kbo_teams_and_stadiums.sql`)
- 경기장별 **사용자 제공 기준 수용 좌석 수**는 `requirements.md` §3 표로 확정 (합계 184,278)  
  (공식 자료 재검증본이 아님. 테스트용 물리 좌석 수와 별도 값)
- **BO-02 — 가상 좌석 배치 확정 (2026-12-11, `V5__seed_virtual_seats.sql`)**
  - 9개 경기장에 동일한 가상 좌석 구조 적용
  - 경기장당 10개 구역(`S01`~`S10`, `테스트 구역 01`~`테스트 구역 10`) → 총 90개 구역
  - 구역당 20개 행(`A`~`T`), 행당 좌석 번호 `1`~`50` → 구역당 1,000석
  - 경기장당 초기 10,000석, 전체 초기 **90,000석**
  - 시드 방식: 기본 Flyway 경로(`V5`), `generate_series` set-based INSERT, 중복 충돌 조용한 무시 금지
  - 초기 10,000석은 시드 수량이며 이후 ADMIN API로 좌석 추가 가능 (초기 시드에는 100석 제한 미적용)
- 경기 초기 자동 생성 없음 (ADMIN API 등록)

### 1.3 확정 비즈니스 정책 요약 (변경·재해석 금지)

아래는 SoT 요약이다. 세부 문장·경계는 반드시 `requirements.md`를 따른다.

- 판매 시작 = `(경기 시작일의 KST 날짜 - 7일) 00:00:00 KST` (168시간 단순 차감 아님)
- 판매 시작 시각 **이상**이면 신규 경기 등록 거부 (BR-152)
- **BR-153 — 신규 경기 등록 시간 검증 (확정)**
  - 대상 경기장 PostgreSQL 행 잠금 선획득
  - 잠금 후 `clock_timestamp()` → `validated_at`
  - `validated_at < sales_starts_at`일 때만 등록 허용
  - 판매 시작 시각과 같거나 이후 → 거부
  - 잠금 대기 중 판매 시작을 넘으면 → 거부
  - 검증이 판매 시작 전이면 커밋이 이후여도 → 허용
  - 신규 좌석 반영 마감과 **동일한 시간 판정 원칙** 적용
- 신규 물리 좌석의 기존 경기 반영 = **경기장 행 잠금 획득 후 DB 검증 시각** 기준  
  (`validated_at < sales_starts_at`만 반영)
- 선점 허용: `sales_starts_at <= 검증 시각 < starts_at`, 유효 5분, 만료 시각까지 결제 허용
- 결제 실패·취소 승인 시 좌석 즉시 반환; 환불 완료 전 재예매 가능
- 취소 마감 = 경기 시작 2시간 전(경계 시각 포함 허용)
- 멱등 키: 서비스 전역 고유, 완료일 다음 날 00:00 KST 만료 후 문자열 재사용 가능, 업무 중복 실행은 별도 보호
- Kafka Transactional Outbox, 환불 `REQUESTED → COMPLETED`, Mock 알림 페이징 규칙
- 결제 시 **카드 만료는 확정된 고정 실패 조건**. 그 외 고정 실패 사유를 임의로 추가하지 않는다  
  (확률 기반 실패 기본 **0%**는 확정)

### 1.4 최근 정책 결정 이력

| ID | 결정 | 일자 | 비고 |
| --- | --- | --- | --- |
| BR-153 | 신규 경기 등록 시각 = 경기장 잠금 후 `clock_timestamp()` | 2026-12-08 | 이전 BO-01 해소. 좌석 반영과 동일 원칙 |
| BO-02 | 가상 좌석 배치 확정 (`S01~S10` × `A~T` × `1~50` = 90,000석, `V5` 안 A) | 2026-12-11 | 이전 BO-02 해소. 기본 Flyway 경로 set-based 시드 |
| BO-03 | 좌석 일괄등록 정렬 키·실패 응답 확정 | 2026-12-13 | `requirements.md` §4.4. 한도·부분 성공·집계 식은 유지 |

### 1.5 Phase 3-2 구단·경기장·구역 (2026-12-13)

- 구단·경기장·구역 조회를 일반 사용자에게 공개할지는 `requirements.md`에 없다. 이번 단계는 관리자 API(`/api/v1/admin/**`)만 제공한다.
- 홈경기장 지정·변경 잠금 순서: **대상 경기장 행 `FOR UPDATE` → 구단 행 `FOR UPDATE` → `clock_timestamp()`**. 그 시각보다 시작 시각이 큰 홈경기가 있으면 다른 경기장으로의 변경을 거부한다.
- 이후 경기 등록은 같은 순서로 경기장 다음 홈 구단을 잠근 뒤 `home_stadium_id`를 읽어야 한다. 선점·결제·좌석 반영의 잠금 순서(TO-05)는 계속 미정이다.
- 이미 지정된 같은 경기장을 다시 지정하는 요청은 변경이 아니므로 미래 홈경기가 있어도 현재 값을 유지한다.
- `reference_capacity`는 NULL 또는 1 이상의 기준 수용 좌석 수다. 가상 테스트 좌석 수와 별도이며, 경기장 등록이 좌석을 만들지 않는다.

### 1.6 Phase 3-3 좌석 일괄 등록 (BO-03, 2026-12-13)

- 범위는 순서 있는 배열이다. 같은 좌석 키의 승자와 응답 순서는 더 작은 원본 인덱스다.
- 서로 다른 좌석의 처리·응답 순서는 구역 코드, 행 라벨의 문자열 오름차순 다음 좌석 번호 오름차순이다.
- DB에 있는 좌석과 후순위 항목은 등장마다 중복 1건이다. 잘못된 범위는 좌석별로 나누지 않고 범위당 실패 1건이다.
- 없는 구역은 코드당 실패 1건이며, 인덱스는 그 코드를 가리킨 범위 중 가장 앞선 값이다. 그 안의 잘못된 범위는 따로 센다.
- 100석 한도는 역순을 제외한, 중복 제거 전 확장 수량이다. 요청 건수(성공+중복+실패)와 별도다.
- 좌석 등록 트랜잭션은 경기장 행을 잠그고 `clock_timestamp()`를 한 번 읽은 뒤, 새로 만든 물리 좌석만 조건에 맞는 경기의 `game_seats`로 보충한다.

### 1.7 Phase 3-4 경기 등록·조회 (2026-12-20)

- 경기 생성과 조회는 `requirements.md` §5.1의 ADMIN API로 제공한다. 일반 사용자 공개 조회는 이 단계에서 열지 않는다.
- 등록 잠금 순서는 **경기장 행 `FOR UPDATE` → 홈 구단 행 `FOR UPDATE` → `clock_timestamp()`** 이다. 잠금 뒤 홈경기장 관계를 다시 확인한다.
- `validated_at < sales_starts_at`이고 경기 시작이 검증 시각보다 미래일 때만 등록한다. 판매 시작은 경기일 KST 기준 7일 전 00:00이다.
- 판매 구역의 기존 물리 좌석만 `INSERT ... SELECT`로 `game_seats`를 만들고 초기 상태는 `AVAILABLE`이다. 미판매 구역은 조회되지만 `reservable=false`다.
- 경기·판매 가격·`game_seats`는 한 트랜잭션이다.

### 1.8 Phase 3-5 일반 사용자 경기·좌석 조회 (2026-12-20)

- `requirements.md` §11은 MCP가 **공개 경기 목록, 경기 상세, 좌석 조회** REST API를 호출한다고 확정한다. §5.1의 ADMIN 조회는 유지하고, 일반 조회는 인증 없이 `GET /api/v1/games`, `GET /api/v1/games/{gameId}`, `GET /api/v1/games/{gameId}/seats`로 연다.
- 공개 경기 응답은 팀·경기장 표시명과 구역 코드·가격만 포함한다. `createdAt`, 회원·예약 정보는 넣지 않는다. 구단·경기장·구역 카탈로그 API는 계속 ADMIN 전용이다.
- 좌석 조회는 경기장 전체 물리 좌석을 반환한다. 선택 쿼리 `sectionId`로 한 구역만 볼 수 있다. 페이지 크기·기본 페이지는 `requirements.md`에 없어 이번 단계에서 도입하지 않는다.
- `reservable`은 판매 구역이고 `game_seats.status=AVAILABLE`이며 `sales_starts_at <= DB 시각 < starts_at`일 때만 true다. 좌석 상태와 예약 가능 여부는 별도 필드다.
- 목록 조회의 판매 가격은 경기 ID 묶음으로 한 번에 읽고, 좌석 조회는 `seats` 기준 LEFT JOIN 한 쿼리를 사용한다.

### 1.9 Phase 4-1 좌석 선점·만료 (2026-12-20)

- 선점 API는 인증 사용자 `POST /api/v1/games/{gameId}/seats/{seatId}/holds` 이다. 결제·취소는 이후 단계다.
- 잠금 순서: **요청 사용자 행 → `game_seats` ID 오름차순 → `reservations` ID 오름차순 → `clock_timestamp()`**. 경기장 행은 잠그지 않는다.
- 사용자 행 잠금은 같은 사용자의 다른 좌석 동시 선점을 직렬화한다. `game_seats` 행 잠금은 동일 좌석 경쟁을 직렬화한다. 부분 UNIQUE는 최종 보조 제약이다.
- 만료는 `validated_at > hold_expires_at`일 때만 `HELD→EXPIRED`, `HELD→AVAILABLE`로 같은 트랜잭션에서 처리한다. 정확히 만료 시각이면 아직 유효하다.
- Scheduler는 30초 주기, 배치 100건의 보조 정리다. 잠금 순서는 `game_seats` → `reservations`이며 사용자 행은 잠그지 않는다.
- Redis TTL은 선점 정합성에 사용하지 않는다.

### 1.10 Phase 4-2 테스트 카드·Mock 결제 (2026-12-20)

- 카드 API는 인증 사용자 `POST /api/v1/cards`, `GET /api/v1/cards` 이다. 결제 API는 `POST /api/v1/reservations/{reservationId}/payments` 이며 `Idempotency-Key` 헤더를 사용한다.
- **TO-01 확정:** 등록 API는 숫자 16자리를 검증하고, DB에는 기존 `number_last4`만 저장한다. 전체 번호는 저장·로그하지 않는다. 결제와 조회는 카드 ID와 마지막 4자리로 충분하다.
- 카드 만료는 KST 날짜 기준이다. 등록 시 만료 카드는 거부하고, 결제 시 다시 검증한다. 결제 시 만료는 고정 실패이며 예약 `PAYMENT_FAILED`, 좌석 `AVAILABLE`로 같은 트랜잭션에서 처리한다.
- 확률 실패율은 `app.payment.failure-rate` (`PAYMENT_FAILURE_RATE`, 기본 0.0)다. 저장 사유 `MOCK_DECLINED`는 확률 실패의 기술 표기이며, BO-04의 추가 고정 실패 사유가 아니다.
- 결제 금액은 예약 `price_snapshot`이다. 성공 시 `HELD→CONFIRMED`, `HELD→SOLD`. 실패 후 같은 예약 재결제는 불가하고 새 선점이 필요하다. `payments UNIQUE(reservation_id)`는 실패 예약이 종료 상태이므로 이 정책과 맞다.
- 결제 가능 조건은 잠금 후 `clock_timestamp() <= hold_expires_at`이다. 경기 시작 이후여도 유효한 기존 선점은 결제할 수 있다. 만료된 선점 결제는 거부하며, 이 거부 자체는 만료 정리를 커밋하지 않는다.
- **TO-02 확정:** 기존 `idempotency_keys`를 사용한다. 키 원문을 PK로 두고 요청은 SHA-256 `request_hash`로 비교한다. 키 점유·결제·완료를 한 트랜잭션에서 처리하므로 커밋 전 장애는 PROCESSING을 남기지 않는다. 동일 키 동시 요청은 행 잠금으로 직렬화하고, 완료 후 같은 요청은 현재 결과를 반환한다. 보존 종료는 완료일 다음 날 00:00 KST이며, 만료 후 같은 문자열을 재사용할 수 있다. 키 만료 후에도 `UNIQUE(reservation_id)`와 예약 상태가 이중 결제를 막는다.
- **TO-05 결제 잠금:** `idempotency_keys` → 요청 사용자 → `game_seats` → `reservations` → `clock_timestamp()`. 키 점유 전에 예약 소유권만 잠금 없이 확인한다. `idempotency_keys`의 예약 소유 FK 때문이다. 선점은 사용자 → `game_seats` → `reservations`, Scheduler는 `game_seats` → `reservations`이다. 결제와 Scheduler는 좌석 다음 예약을 잠그므로 한쪽만 유효한 상태 전이를 완료한다. 취소 잠금은 섹션 1.11에서 정한다.
- 결제 성공과 같은 트랜잭션에 `RESERVATION_CONFIRMED` Outbox 행을 `PENDING`으로 기록한다. Kafka 발행, Consumer, 알림은 Phase 5다.

### 1.11 Phase 4-3 예매 취소·환불 요청 (2026-12-20)

- 취소 API는 인증 사용자 `POST /api/v1/reservations/{reservationId}/cancellations` 이며 `Idempotency-Key` 헤더를 사용한다. 결제 API와 같은 예약 하위 리소스 명명을 따른다.
- 취소 가능 조건은 `CONFIRMED` 예약, 요청자 소유, 결제 `SUCCEEDED`, 잠금 후 `clock_timestamp() <= starts_at - 2시간`이다. 마감 시각과 같으면 허용한다.
- 성공 시 예약 `CONFIRMED→CANCELLED`, 좌석 `SOLD→AVAILABLE`, 환불 `REQUESTED`, `REFUND_REQUESTED` Outbox `PENDING`을 한 트랜잭션에서 기록한다. 환불 완료를 기다리지 않고 좌석을 반환한다.
- 결제·취소 멱등 키는 기존 `idempotency_keys`를 공유한다. 작업 종류가 다르면 같은 키는 불일치다. 이미 취소된 예약은 다른 키로 다시 요청해도 기존 환불을 반환하고 추가 환불을 만들지 않는다.
- **TO-05 취소 잠금:** 결제와 같이 `idempotency_keys` → 요청 사용자 → `game_seats` → `reservations` → `clock_timestamp()`. 키 점유 전 예약 소유권만 잠금 없이 확인한다. Scheduler는 `game_seats` → `reservations`만 잠그며 `CONFIRMED`/`CANCELLED` 예약은 만료 대상이 아니다.
- 서비스는 상태·소유권·결제·마감을 검증하고, `refunds UNIQUE(payment_id)`와 Outbox `(event_type, aggregate_type, aggregate_id)` UNIQUE가 중복 환불·중복 이벤트를 보조 차단한다.
- Kafka Publisher, Consumer, 환불 `COMPLETED` 처리는 Phase 5다. Kafka가 없어도 취소 커밋 후 환불은 `REQUESTED`, Outbox는 `PENDING`으로 남는다.

### 1.12 Phase 5-1 Transactional Outbox Kafka Publisher (2026-12-20)

- 결제·취소 API는 Kafka 발행을 기다리지 않는다. 기존 업무 트랜잭션이 Outbox `PENDING`을 기록하고, Publisher가 별도로 발행한다.
- 기존 `outbox_events` 스키마와 Flyway V1~V5를 유지한다. `PROCESSING` 상태나 추가 테이블은 두지 않는다. V6는 필요하지 않다.
- **TO-03 Publisher 측 확정:** 발행 대상은 `PENDING`이고 `next_attempt_at <= clock_timestamp()`인 행이다. Publisher는 `SELECT ... FOR UPDATE SKIP LOCKED`로 한 건을 선점하고, Kafka ack를 확인한 뒤에만 `PUBLISHED`로 바꾼다. 행 잠금은 해당 `REQUIRES_NEW` 트랜잭션이 끝날 때까지 유지되므로 다른 Publisher는 같은 행을 건너뛴다. 프로세스 종료나 트랜잭션 롤백이면 잠금이 풀리고 이벤트는 `PENDING`으로 남는다.
- Kafka 발행 성공 판정은 producer `acks=all` 이후 `send().get(timeout)` 완료다. 발행 실패, timeout, ack 이후 DB 갱신 실패는 모두 재시도 대상으로 두고 `attempt_count`와 `next_attempt_at`을 갱신한다. 재시도 간격은 1초부터 지수 증가하며 최대 60초다. Scheduler는 2초 주기, 배치 50건이다.
- Kafka 발행 성공 후 `PUBLISHED` 갱신 전에 실패하면 같은 이벤트가 다시 발행될 수 있다. 중복 발행 가능성을 인정하고, Consumer 멱등 처리는 Phase 5-2에서 구현한다. `consumed_events` PK `(consumer_name, event_id)`와 outbox FK 미설정은 유지하되, Consumer 구현 완료로 보지 않는다.
- **TO-06 확정:** 토픽은 `ticket.reservation-confirmed`, `ticket.refund-requested` 두 개다. 메시지 Key는 `aggregateId`(`reservationId`) 문자열이다. 봉투는 `eventId`(Outbox UUID), `eventType`, `eventVersion=1`, `occurredAt`(Outbox `created_at`), `aggregateType`, `aggregateId`, `payload`(기존 업무 JSON)다. 카드번호·인증 정보는 넣지 않는다. 스키마 확장은 `eventVersion`을 올리고 필드를 추가하는 방식으로 한다.
- Kafka 장애는 결제·취소 커밋을 롤백하지 않는다. 환불은 Consumer가 없으므로 발행 성공 후에도 `REQUESTED`로 남는다.

### 1.13 Phase 5-2 Kafka Consumer·Mock 환불 완료·알림 (2026-12-20)

- 기존 두 토픽만 소비한다. Consumer 그룹은 `ticket-reservation-confirmed`, `ticket-refund-requested`이다. 새 토픽이나 DLT는 두지 않는다.
- **TO-03 Consumer 측 확정:** `consumed_events`에 outbox FK를 두지 않는다. 외부 `eventId`도 기록할 수 있게 하기 위함이다. 처리 선점은 `INSERT ... ON CONFLICT DO NOTHING`으로 하고, 삽입된 경우에만 업무를 수행한다. 업무 처리와 `consumed_events` 기록은 하나의 PostgreSQL 트랜잭션이다. 실패하면 둘 다 롤백한다. `notifications UNIQUE(event_id)`와 환불 상태 전이가 최종 중복 차단이다.
- 오프셋은 자동 커밋하지 않는다. Listener는 `MANUAL_IMMEDIATE`이며 DB 커밋이 끝난 뒤에만 `acknowledge()`한다. 처리 실패 시 오프셋을 커밋하지 않고 1초 간격으로 재시도한다. 잘못된 이벤트·지원하지 않는 버전·payload 불일치는 성공으로 처리하지 않고 로그를 남긴 채 재시도한다.
- `RESERVATION_CONFIRMED`는 예약 소유권을 검증한 뒤 Mock 알림을 저장한다. 메시지에 카드번호·JWT·비밀번호를 넣지 않는다. 알림 조회는 인증 사용자 `GET /api/v1/notifications`이며 본인 알림만 `created_at DESC, id DESC`로 반환한다.
- `REFUND_REQUESTED`는 환불·결제·예약·금액 정합성을 확인한 뒤 `REQUESTED`일 때만 `COMPLETED`로 바꾸고 DB `clock_timestamp()`를 `completed_at`에 기록한다. 이미 `COMPLETED`이면 다시 완료하지 않는다. 좌석 반환은 취소 트랜잭션에서 이미 끝났으므로 Consumer는 좌석을 다시 바꾸지 않는다.
- Kafka 장애 동안 환불은 `REQUESTED`로 남고, 복구 후 Publisher 재발행과 Consumer 처리로 `COMPLETED`가 된다.

### 1.14 Phase 5-3 Consumer 실패 이벤트 PostgreSQL 격리 (2026-12-20)

- 기존 두 토픽과 DLT 미사용을 유지한다. 영구 실패 메시지를 기록 없이 건너뛰지 않는다.
- **일시 오류:** DB 연결 장애, 트랜잭션 충돌, 일시 인프라 장애, DB 데이터 불일치, 알 수 없는 예외. 원본 메시지를 성공 처리하지 않고 재시도한다. 데이터 불일치와 알 수 없는 예외는 자동 격리하지 않는다.
- **격리 대상:** 잘못된 Envelope, 지원하지 않는 이벤트 버전·타입·aggregate, 복구 불가능하다고 확인된 payload 형식 오류. `app.kafka.isolation-retry-limit`(기본 3)만큼 재시도한 뒤 `failed_consumer_events`에 격리한다.
- 원본 식별은 `UNIQUE(topic, partition_id, record_offset)`이다. 격리 기록은 `consumed_events` 업무 완료와 구분한다. 실패 기록 커밋 후에만 Kafka acknowledgment 한다. 격리 커밋 실패나 DB 중단 시 오프셋을 승인하지 않는다. 재전달 시 기존 격리 행을 재사용한다.
- 재처리는 ADMIN `/api/v1/admin/failed-events`에서만 수행한다. 기존 Consumer 업무 로직과 `consumed_events` 멱등성을 재사용한다. 성공해도 실패 기록을 삭제하지 않는다. 재처리 성공·실패 상태를 구분하고, 실패 시 원본 payload와 기록을 보존한다.
- 같은 토픽 Key는 `reservationId`다. 현재 Outbox는 예약당 이벤트 타입별 1건이므로, 격리는 주로 같은 파티션의 다른 예약 후속 처리를 막지 않기 위한 것이다. 재처리 시 기존 Consumer가 예약·환불 상태를 다시 검증한다. 한 Aggregate에 이후 이벤트 타입이 추가되면 격리 후 재처리 순서는 별도 검토가 필요하다.
- 운영 지표는 `/actuator/info`의 `failedConsumerEvents`와 ADMIN metrics/lag API, 오류 유형 로그로 확인한다. 별도 모니터링 서비스는 추가하지 않는다.

### 1.15 Phase 6-1 k6 Baseline (2026-12-20)

- 부하 테스트는 개발 DB `ticket`과 분리된 `ticket_load`에서만 수행한다. Compose 프로젝트 이름은 `ticket-load`다.
- 판매 중 경기 Fixture는 부하 DB SQL로만 구성한다. 경기 등록 API의 시간 검증은 완화하지 않는다.
- Flyway V1~V6, 선점·결제·취소 정책, 멱등성, Consumer 장애 처리는 유지한다. 운영 API에 테스트 우회를 두지 않는다.
- 성능 목표값은 측정 전에 두지 않는다. Phase 6-1은 Baseline 기록까지이며, 측정 전 최적화는 하지 않는다. 수치는 `docs/phase6-1-baseline.md`에 있다.
- k6 VU 시작은 동일 밀리초를 보장하지 않는다. 동일 좌석 100명 동시 선점의 정합성 보장은 기존 `SeatHoldIT` CountDownLatch 테스트를 기준으로 한다.

---

## 2. 비즈니스 정책 OPEN

AI·구현자가 **임의로 확정하면 안 되는** 정책 공백이다.

| ID | 항목 | 영향 | 비고 |
| --- | --- | --- | --- |
| BO-04 | **만료 외 추가 고정 결제 실패 사유** | Phase 4 | 카드 만료 고정 실패만 확정. 그 외 고정 실패 조건을 문서/코드에 임의 추가하지 않음 |

> ~~BO-01 신규 경기 등록 시각 판정~~ → **BR-153으로 확정** (섹션 1.3·1.4). OPEN에서 제거.  
> ~~BO-02 가상 구역·행·좌석 번호 배치~~ → **BO-02 확정** (섹션 1.2·1.4, `V5__seed_virtual_seats.sql`). OPEN에서 제거.  
> ~~BO-03 좌석 일괄등록 정렬 키·세부 응답~~ → **BO-03 확정** (섹션 1.4·1.6, `requirements.md` §4.4). OPEN에서 제거.

---

## 3. 기술 설계 OPEN

비즈니스 문장이 확정되어 있어도, **구현 방식**이 아직 결정되지 않은 항목이다.  
`erd.md` 초안을 참고할 수 있으나 실행 검증·선택 전에는 확정으로 취급하지 않는다.

현재 Phase 5까지 구현에 필요한 기술 OPEN 항목은 없다. 확정 기록은 아래와 같다.

> ~~TO-01 카드 정보 저장 방식~~ → **확정 (2026-12-20, Phase 4-2)**: 입력 16자리 검증, DB는 `number_last4`만 저장. 섹션 1.10.  
> ~~TO-02 멱등 키 저장·만료·진행 중 복구~~ → **확정 (2026-12-20, Phase 4-2)**: 기존 `idempotency_keys`, 결제와 동일 트랜잭션 점유, 완료일 다음 KST 자정 만료. 섹션 1.10. 취소도 같은 정책을 섹션 1.11에서 적용.  
> ~~TO-05 트랜잭션 잠금 순서~~ → **확정 (2026-12-20, Phase 4-3)**: 홈경기장 변경 1.5, 선점·만료 1.9, 결제 1.10, 취소 1.11. 경기 등록·좌석 추가는 공통 `stadiums` 행 잠금.  
> ~~TO-04 Lazy 만료 정리 + Scheduler 세부~~ → **확정 (2026-12-20, Phase 4-1)**: Lazy 정리 + 30초 주기·배치 100건 Scheduler. 잠금은 섹션 1.9.  
> ~~TO-07 JWT 라이브러리~~ → **확정 (2026-12-11, Phase 3-1)**: `com.nimbusds:nimbus-jose-jwt:10.0.2` (HS256, 기본 만료 30분 `PT30M`, Access Token 단일 발급). Spring Boot 4.2(Jackson 3)와 Jackson 2 충돌 없음.  
> ~~TO-08 ADMIN 시드 설정 주입~~ → **확정 (2026-12-11, Phase 3-1)**: `app.admin.seed.enabled/email/password` (`ADMIN_SEED_*` 환경변수 주입, 기본 `enabled=false`, `enabled=true` 시 빈 값 fail-fast, 이메일 중복 시 idempotent skip, 소스 하드코딩 금지).  
> ~~TO-06 Kafka 토픽·이벤트 스키마~~ → **확정 (2026-12-20, Phase 5-1)**: 토픽 `ticket.reservation-confirmed` / `ticket.refund-requested`, Key=`reservationId`, 봉투 `eventId`·`eventType`·`eventVersion`·`occurredAt`·`aggregateType`·`aggregateId`·`payload`. 섹션 1.12.  
> ~~TO-03 Outbox / Consumer FK·UNIQUE~~ → **확정 (2026-12-20, Phase 5-2)**: Publisher 선점은 섹션 1.12, Consumer 멱등·`consumed_events` PK·outbox FK 미설정은 섹션 1.13.

### 참고 — Phase 2에서 초안 검증이 필요한 ERD 항목

정책 OPEN은 아니지만, DDL 채택 전 PostgreSQL에서 확인할 대상이다.

- 복합 FK·후보 키, 활성 예약 부분 UNIQUE
- `payments.user_id` 및 소유권 복합 FK 포함 여부
- `sales_starts_at` 계산식 CHECK 채택 여부
- 상태 enum 명칭 (`AVAILABLE`/`HELD`/`SOLD` 등) — 기술 명명 제안

---

## 4. 작업 가드라인

1. 확정 비즈니스 정책을 완화·추가·삭제하지 않는다.
2. 섹션 2의 비즈니스 OPEN을 구현으로 “닫지” 않는다. 필요 시 사용자에게 결정을 요청한다.
3. 섹션 3의 기술 OPEN은 대안을 제시할 수 있으나, 채택 전 `decisions.md`에 결정 내용·근거를 기록한다.
4. 확정된 BO-02 시드(`V5`) 외 미확정 비즈니스 정책을 임의로 추가하지 않는다.
5. 신규 경기 등록·신규 좌석 반영은 모두 **경기장 잠금 후 `clock_timestamp()`** 원칙(BR-153 및 좌석 반영 정책)을 따른다.
