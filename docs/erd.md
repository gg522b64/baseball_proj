# 야구 티켓 예매 시스템 — ERD·DDL 설계 인수인계 문서

> **문서 역할:** Cursor/Codex가 Phase 2에서 검토·구현할 기술 설계 초안  
> **원본 설계 흐름:** ERD v0.1 → v0.2 → DDL v0.3~v0.8  
> **최신 설계 기준:** 이전 대화의 **DDL v0.8 초안** + 확인된 보강·주의사항  
> **정리일:** 2026-12-08 (최신 검증 반영: 2026-12-11)  
> **상태:** **V2~V5 DDL 및 초기 데이터(구단 10·경기장 9·가상 구역 90·테스트 좌석 90,000)를 PostgreSQL 16.11에서 실행 검증 완료.** 남은 기술 OPEN과 업무 서비스 로직은 Phase 3~5 대상.  
> **우선순위:** `requirements.md`의 확정된 업무 규칙 > 이 문서의 기술 설계 제안.

## 0. AI 개발 에이전트가 먼저 알아야 할 사항

1. 요구사항의 **확정**과 기술 구조의 **제안**을 혼동하지 않는다. 이 문서의 상태명, 인덱스, DDL은 상세 설계 후 수정 가능하다.
2. 경기별 좌석 상태 생성 방식 **A안(경기 등록 시 판매 좌석 사전 생성)** 은 선택된 전략이다. 단, **판매 시작 이전에 물리 좌석이 추가되면 기존 경기의 `game_seats`도 보충 생성**해야 한다.
3. 물리 좌석 시드 데이터는 **BO-02 확정(2026-12-11)**에 따라 9개 경기장 × 10구역(`S01~S10`) × 20행(`A~T`) × 50좌석(`1~50`) = 총 90,000석을 `V5__seed_virtual_seats.sql`로 생성했다.
4. `V1__baseline.sql`은 로컬 Compose PostgreSQL에 이미 적용됐으므로 수정·삭제하지 않고 유지했다. 실제 스키마·인덱스·초기 데이터는 `V2`~`V5`로 순차 적용했다.
5. **검증 현황 (2026-12-11):** Docker Compose(`postgres:16.11`, `redis:7.4.6`, `apache/kafka:4.1.1`) 기동, `V1→V5` Flyway 순차 적용, `SchemaConstraintsIT`, `JpaEntityRepositoryIT`, `TicketApplicationIT` 포함 `./gradlew test` 전수 통과를 확인했다.
6. 과거 v0.8 SQL 예시는 참고용이며, 실행 검증된 최종 DDL 기준은 `src/main/resources/db/migration/V2__create_core_schema.sql`과 `V3__create_indexes.sql`이다.

## 1. 핵심 엔티티와 관계 (16개)

| 영역 | 테이블 | 책임 | 핵심 관계 |
|---|---|---|---|
| 회원 | `users` | 사용자, 인증/권한 | User 1:N Reservation/TestCard/Notification |
| 경기장 | `stadiums` | 경기장, 도시, 기준 수용 좌석 수 | Stadium 1:N Team/Section/Game |
| 구단 | `teams` | 구단명, 현재 지정 홈경기장 | Team N:1 Stadium(선택적), 홈팀/원정팀 Game |
| 구역 | `sections` | 경기장별 코드·이름 | Section N:1 Stadium, 1:N Seat |
| 좌석 | `seats` | 경기와 무관한 물리 좌석 | Seat N:1 Section, 1:N GameSeat |
| 경기 | `games` | 홈/원정/경기장/시작/판매 시작 | Game 1:N GameSectionPrice/GameSeat |
| 가격 | `game_section_prices` | 경기별 판매 구역과 가격 | Game × Section 연결 |
| 경기 좌석 | `game_seats` | 경기별 **판매 대상** 물리 좌석 및 상태 | (Game, Seat) 유일, 1:N Reservation |
| 예매 | `reservations` | 선점·결제·취소 이력, 가격 스냅샷 | User + GameSeat |
| 카드 | `test_cards` | 사용자별 Mock 카드 | User 1:N TestCard |
| 결제 | `payments` | Mock 결제 최종 결과 | Reservation 1:0..1 Payment (설계안) |
| 환불 | `refunds` | Mock 환불 업무 상태 | Payment 1:0..1 Refund (설계안) |
| 이벤트 | `outbox_events` | Kafka 발행 대상 및 재시도 정보 | 업무 Aggregate/이벤트 UUID |
| 이벤트 | `consumed_events` | Consumer별 중복 이벤트 처리 방지 | (consumer_name, event_id) 유일 |
| 알림 | `notifications` | 사용자 알림 이력 | User N:1, event_id 유일 후보 |
| 멱등성 | `idempotency_keys` | 요청 키·내용·처리/만료 관리 | 요청 소유 User/Reservation |

### 1.1 물리 좌석과 경기별 좌석의 차이

- `seats`는 한 경기장·구역에 실제로 등록한 **물리 좌석**이다.
- `game_section_prices`는 특정 경기에서 **판매하는 구역 및 가격**이다.
- `game_seats`는 특정 경기의 **판매 대상으로 확정된** 물리 좌석이다. `(game_id, seat_id)`는 유일하다.
- 경기 등록 시 **판매 구역에 이미 존재하는** 물리 좌석의 `game_seats`를 모두 생성한다.
- 이후 신규 물리 좌석이 생기면 해당 경기의 `sales_starts_at` 이전에 **경기장 잠금 후 DB 검증**한 경우에만 `game_seats`를 보충 생성한다.
- 경기 판매 시작 이후 추가된 물리 좌석은 `seats`에는 존재하되 **그 경기의 `game_seats`는 없다.** 조회 API는 그 좌석을 예매 불가로 표현한다.
- 미판매 구역도 물리 좌석 조회에는 표시할 수 있어야 한다. 경기별 조회는 `seats`를 기준으로 가격/경기 좌석 정보를 LEFT JOIN하는 방식 등을 검토한다.

## 2. 테이블별 핵심 컬럼·키 후보

> 아래는 설계 초안의 **컬럼 제안**. 확정된 사용자 입력 요구사항을 컬럼의 영속화 형태와 혼동하지 않는다.

### 2.1 회원 및 경기장

| 테이블 | 주요 컬럼 후보 | PK | FK/UNIQUE 및 규칙 |
|---|---|---|---|
| `users` | id, email, password_hash, role, created_at | id | `UNIQUE(email)`; USER/ADMIN |
| `stadiums` | id, name, city, reference_capacity, created_at | id | `UNIQUE(name,city)`; 사용자 제공 기준 수용 좌석 수 별도 보존 |
| `teams` | id, name, home_stadium_id(nullable), created_at | id | `UNIQUE(name)`, home_stadium_id→stadiums; **홈경기장 ID에 UNIQUE 금지**(잠실 공유) |
| `sections` | id, stadium_id, code, name | id | `UNIQUE(stadium_id,code)`; `(id,stadium_id)` 후보 키 |
| `seats` | id, section_id, row_label, seat_number | id | `UNIQUE(section_id,row_label,seat_number)`; `seat_number>=1`; `(id,section_id)` 후보 키 |

### 2.2 경기·판매 좌석

| 테이블 | 주요 컬럼 후보 | PK | FK/UNIQUE 및 규칙 |
|---|---|---|---|
| `games` | id, home_team_id, away_team_id, stadium_id, starts_at, sales_starts_at, created_at | id | `UNIQUE(stadium_id,starts_at)`; home ≠ away; `(id,stadium_id)` 후보 키 |
| `game_section_prices` | game_id, stadium_id, section_id, price | `(game_id,section_id)` | 복합 FK `(game_id,stadium_id)→games`, `(section_id,stadium_id)→sections`; price>0 |
| `game_seats` | id, game_id, section_id, seat_id, status, created_at | id | `UNIQUE(game_id,seat_id)`; `(game_id,section_id)→game_section_prices`; `(seat_id,section_id)→seats`; `(id,game_id)` 후보 키 |

### 2.3 예약·카드·결제·환불

| 테이블 | 주요 컬럼 후보 | PK | FK/UNIQUE 및 규칙 |
|---|---|---|---|
| `reservations` | id, user_id, game_id, game_seat_id, price_snapshot, status, held_at, hold_expires_at, confirmed_at, cancelled_at, created_at | id | `(game_seat_id,game_id)→game_seats`; `UNIQUE` 활성 사용자·경기/활성 좌석 **부분 인덱스** |
| `test_cards` | id, user_id, alias, number_last4 **(저장 후보)**, expires_on, brand, created_at | id | 카드 형식 검증은 API에서 수행; 카드 저장 방식 미확정 |
| `payments` | id, reservation_id, card_id, user_id **(소유권 강화를 위한 제안)**, amount, status, failure_reason, processed_at | id | `UNIQUE(reservation_id)` 후보; 카드·예약 사용자 동일성 보장 |
| `refunds` | id, payment_id, reservation_id, status, requested_at, completed_at | id | `UNIQUE(payment_id)` 후보, 성공 결제만 환불하는 서비스 검증 |

### 2.4 Outbox·알림·멱등성

| 테이블 | 주요 컬럼 후보 | PK | FK/UNIQUE 및 규칙 |
|---|---|---|---|
| `outbox_events` | id(UUID), event_type, aggregate_type, aggregate_id, payload(JSONB), publish_status, attempt_count, next_attempt_at, created_at, published_at | UUID | 재시도; 업무 이벤트 중복 INSERT 방지 UNIQUE 후보 |
| `consumed_events` | consumer_name, event_id, processed_at | `(consumer_name,event_id)` | Consumer별 한 이벤트 한 번 처리 반영 |
| `failed_consumer_events` | topic, partition_id, record_offset, consumer_name, event_id, payload, error_type, error_reason, attempt_count, status, first_failed_at, isolated_at, reprocess_status, reprocess_result | id | `UNIQUE(topic, partition_id, record_offset)`. 격리와 업무 완료를 구분. V6 |
| `notifications` | id, user_id, event_id, message, created_at | id | `UNIQUE(event_id)` 후보, 정렬 `(user_id,created_at DESC,id DESC)` |
| `idempotency_keys` | idempotency_key, user_id, reservation_id, operation_type, request_hash, processing_status, created_at, completed_at, expires_at | key | 유효 기간 중 **서비스 전역 고유**; 완료일 다음 KST 자정 만료 |

## 3. 상태 전이와 중복 제약 (설계안)

### 3.1 상태값 후보

| 테이블 | 상태 후보 | 성격 |
|---|---|---|
| `game_seats` | `AVAILABLE`, `HELD`, `SOLD` | 현재 경기별 좌석 상태 — 기술 명명 제안 |
| `reservations` | `HELD`, `EXPIRED`, `PAYMENT_FAILED`, `CONFIRMED`, `CANCELLED` | 선점 및 예매 이력 — 기술 명명 제안 |
| `payments` | `SUCCEEDED`, `FAILED` | 결제 결과 — 기술 명명 제안 |
| `refunds` | `REQUESTED`, `COMPLETED` | **비즈니스 상태로 확정** |
| `outbox_events` | `PENDING`, `PUBLISHED` | 발행 상태 — 재시도/발행 중 상태 확장은 기술 설계 |
| `idempotency_keys` | `PROCESSING`, `COMPLETED` | 키 점유/처리 완료 — 기술 명명 제안 |

### 3.2 상태 전이

| 이벤트 | Reservation | GameSeat | 비고 |
|---|---|---|---|
| 판매 가능한 좌석 선점 | 신규 `HELD` | `AVAILABLE→HELD` | 정확히 5분, 가격 스냅샷 |
| 선점 만료 정리 | `HELD→EXPIRED` | `HELD→AVAILABLE` | 실제 검증 시각 > 만료일 때 |
| 결제 성공 | `HELD→CONFIRMED` | `HELD→SOLD` | 확정 이벤트 Outbox 생성 |
| 결제 실패 | `HELD→PAYMENT_FAILED` | `HELD→AVAILABLE` | 새 선점이 필요한 최종 실패 |
| 취소 승인 | `CONFIRMED→CANCELLED` | `SOLD→AVAILABLE` | 환불 REQUESTED 및 Outbox 같은 트랜잭션 |
| 환불 처리 | 예약 유지 | 좌석 유지 | `REQUESTED→COMPLETED` |

### 3.3 활성 예약 부분 UNIQUE 인덱스

```sql
CREATE UNIQUE INDEX uq_reservation_active_user_game
  ON reservations(user_id, game_id)
  WHERE status IN ('HELD', 'CONFIRMED');

CREATE UNIQUE INDEX uq_reservation_active_game_seat
  ON reservations(game_seat_id)
  WHERE status IN ('HELD', 'CONFIRMED');
```

- `HELD`가 실제 시간상 만료되어도 **DB 상태가 `EXPIRED`로 바뀌지 않으면** 부분 UNIQUE 인덱스에서는 계속 활성으로 취급한다.
- **만료 정리 확정 방향:** **요청 시 Lazy 정리 + Scheduler 보조 정리**. Scheduler 주기·배치 크기는 미확정 기술사항이다.
- 서로 다른 좌석으로 선점하려는 같은 사용자의 기존 만료 예약까지 확인·정리해야 사용자별 UNIQUE와 충돌하지 않는다.

## 4. 동시성·트랜잭션 설계

### 4.1 잠금 및 검증 원칙

- **경기 등록 ↔ 신규 물리 좌석 등록**: 동일 `stadiums` 행 공통 잠금으로 순서를 직렬화하는 설계안.
- **신규 경기 등록 시간 검증 (BR-153, 확정)**: 대상 경기장 행 `FOR UPDATE` 후 `clock_timestamp()`를 `validated_at`으로 사용. `validated_at < sales_starts_at`일 때만 등록 허용. 경계 이상·잠금 대기 중 마감 경과 시 거부. 검증이 마감 전이면 커밋이 마감 이후여도 허용.
- **신규 좌석 기존 경기 반영 판단**: `SELECT ... FROM stadiums ... FOR UPDATE` 완료 후 DB의 `clock_timestamp()`를 **한 번 획득**하여 해당 요청의 경기별 마감을 비교. `validated_at < sales_starts_at`일 때만 보충 생성. **BR-153과 동일한 시간 판정 원칙.**
- **홈경기장 변경 ↔ 경기 등록**: `teams` 행의 잠금과 미래 홈경기 검증으로 경합 방지. 다른 잠금과 순서를 통일해야 함.
- **동일 좌석 선점 경쟁**: `game_seats` 해당 행 `FOR UPDATE` + 예약 상태 확인 + 부분 UNIQUE 사용.
- **동일 사용자 다른 좌석 선점 경쟁**: 사용자 행 잠금 후 예약 검증·좌석 잠금 방안을 제안. 잠금 순서는 작업 유형별로 검토하여 데드락 방지.
- **결제와 선점 만료 경쟁**: 행 잠금 획득 **후** 서버 시각 재평가. `clock_timestamp() <= hold_expires_at`이면 유효. 다른 예약이 동일 좌석을 가로채지 못하게 같은 행 잠금 유지.
- **취소**: 확정 예약 확인, 경기 시작 2시간 전 경계 검증, 예약 취소/좌석 반환/환불 요청/Outbox 기록을 원자적으로 처리.
- **Kafka Consumer**: 처리 이력 확인·기록과 업무 DB 반영을 하나의 트랜잭션에서 멱등 처리.

### 4.2 절차 스케치: 좌석 추가

```sql
BEGIN;
SELECT id FROM stadiums WHERE id = :stadium_id FOR UPDATE;
SELECT clock_timestamp() AS validated_at;
-- 100좌석 한도 및 부분 성공 판정
-- 유효한 신규 물리 좌석 INSERT
-- 판매 구역을 가진 기존 경기 중 validated_at < sales_starts_at 인
-- 각 경기의 game_seats 보충 INSERT
-- ON CONFLICT (game_id, seat_id) DO NOTHING;
COMMIT;
```

이 코드는 **트랜잭션 설명용 의사 SQL**이지 완성된 실행 스크립트가 아니다. 주의: 기술 장애가 발생하면 새로 등록한 좌석과 경기별 상태 모두 롤백한다.

### 4.3 경기 등록 (BR-153 반영)

의사 SQL 스케치(실행 스크립트 아님):

```sql
BEGIN;
-- 1) 대상 경기장 행 잠금 (좌석 추가와 동일 stadiums 잠금으로 직렬화)
SELECT id FROM stadiums WHERE id = :stadium_id FOR UPDATE;

-- 2) 잠금 후 DB 검증 시각 1회 획득
SELECT clock_timestamp() AS validated_at;

-- 3) 업무 검증 (홈≠원정, 홈팀 홈구장 일치, 구역 소속, 가격>0, starts_at 미래 등)
-- 4) sales_starts_at = (starts_at의 KST 날짜 - 7일) 00:00 KST 계산
-- 5) BR-153: validated_at < sales_starts_at 일 때만 진행, 아니면 ROLLBACK/거부
--    (잠금 대기 중 판매 시작을 넘긴 경우도 여기서 거부)
-- 6) games + game_section_prices + 판매 구역 기존 물리 좌석의 game_seats INSERT
-- 7) UNIQUE(stadium_id, starts_at)로 동일 경기장·시각 중복 보조 차단
COMMIT;
-- 검증이 판매 시작 전이었으면 커밋 시각이 판매 시작 이후여도 허용 (BR-153)
```

- 홈팀·원정팀, 지정 홈구장, 구역 소속, 판매가격, 동일 경기장 동일 시각 여부 검증.
- KST 경기 날짜 기준 7일 전 00:00 계산 후 `games.sales_starts_at` 저장.
- **신규 경기 등록 시각 판정은 BR-153으로 확정**되었다. 요청 접수 시각·커밋 완료 시각을 기준으로 쓰지 않는다.
- `games` + `game_section_prices` + 해당 판매 구역 물리 좌석의 `game_seats`를 한 트랜잭션으로 생성.
- 동일 경기장·시작 시각은 DB UNIQUE로 보조 보호.

### 4.4 판매 전/후 좌석 상태의 의미

- `game_seats` 존재 ≠ 언제든지 선점 가능. 반드시 **판매 시작 시각 <= 검증 시각 < 경기 시작 시각**과 좌석 AVAILABLE을 함께 검증한다.
- 미판매 구역과 판매 시작 후 새로 생긴 물리 좌석은 해당 경기에서 예매 불가.
- 판매 시작 전에 등록된 신규 좌석은 기존 경기의 `game_seats`를 추가 생성한다. 동일한 물리 좌석이 여러 경기에 사용될 수 있다.

## 5. Flyway 마이그레이션 설계 제안

### 5.1 Phase 1의 `V1__baseline.sql`

- **미적용:** 실제 초기 스키마를 `V1`에 작성 가능. 단, 팀의 Flyway/버전 관리 규칙을 확인한다.
- **이미 적용:** 적용된 `V1`을 덮어쓰거나 `flyway_schema_history`를 임의 수정하지 않는다. **새 버전**을 추가한다.
- **빈 DB 최초 설계:** 최초 스키마 단계에서 결제/카드/예약 **소유권 검증용 복합 FK**도 포함하면 추후 불필요한 `ALTER` 이력을 줄일 수 있다.

### 5.2 적용된 마이그레이션 및 향후 파일 역할

| 버전 / 역할 | 상태 | 포함 내용 |
|---|---|---|
| `V1__baseline.sql` | 적용 완료 (유지) | Phase 1 플레이스홀더 (`SELECT 1;`) |
| `V2__create_core_schema.sql` | 적용·검증 완료 | 16개 테이블·PK·FK·복합 FK·소유권 FK·UNIQUE·CHECK |
| `V3__create_indexes.sql` | 적용·검증 완료 | 활성 예약 부분 UNIQUE 2개 + 조회·만료·Outbox·알림·멱등성 인덱스 |
| `V4__seed_kbo_teams_and_stadiums.sql` | 적용·검증 완료 | KBO 10개 구단, 경기장 9개·제공 기준 수용 규모(합계 184,278), 구단-홈구장 연결 |
| `V5__seed_virtual_seats.sql` | 적용·검증 완료 | BO-02 확정 가상 배치: 9개 경기장 × 10구역(`S01~S10`) × 20행(`A~T`) × 50좌석(`1~50`) = 90,000석 |
| `V6__create_failed_consumer_events.sql` | 적용 | Consumer 실패 이벤트 격리 테이블. `UNIQUE(topic, partition_id, record_offset)` |

### 5.3 주요 DDL 후보 조각(실행 전 검증 필수)

```sql
-- 홈구장 공유를 허용: teams.home_stadium_id 에 UNIQUE를 걸지 않는다.
-- 경기별 판매 구역의 경기장 일치 보장
CONSTRAINT uq_game_id_stadium UNIQUE (id, stadium_id);
CONSTRAINT uq_section_id_stadium UNIQUE (id, stadium_id);

-- game_section_prices에 복합 FK
FOREIGN KEY (game_id, stadium_id)
  REFERENCES games(id, stadium_id);
FOREIGN KEY (section_id, stadium_id)
  REFERENCES sections(id, stadium_id);

-- game_seats에 복합 FK
FOREIGN KEY (game_id, section_id)
  REFERENCES game_section_prices(game_id, section_id);
FOREIGN KEY (seat_id, section_id)
  REFERENCES seats(id, section_id);

-- 예매에 동일 경기 소속 좌석만 연결
FOREIGN KEY (game_seat_id, game_id)
  REFERENCES game_seats(id, game_id);
```

**주의:** 위 조각들은 해당 테이블 정의 내에 포함되어야 하며, 이 단락을 그대로 독립 실행할 수는 없다.

### 5.4 판매 시작 계산의 SQL 후보

```sql
-- starts_at은 TIMESTAMPTZ
-- 서비스에서 계산해 저장하는 구조와 CHECK로 교차 검증 가능
((starts_at AT TIME ZONE 'Asia/Seoul')::date - 7)::timestamp
    AT TIME ZONE 'Asia/Seoul'
```

- `starts_at`에서 `INTERVAL '7 days'`만 빼는 것이 아니라 **KST 날짜 기준 7일 전 00:00**.
- `CHECK (sales_starts_at < starts_at)`만으로 정확한 계산식까지 보장되지 않는다.
- 계산식을 CHECK에 추가하는 방안은 **PostgreSQL 실제 실행·타임존/함수 제약 검증 후** 결정한다.
- 신규 경기 등록 마감은 정적인 CHECK가 아니라 서비스 트랜잭션 검증이다(BR-153: 경기장 잠금 후 `clock_timestamp() < sales_starts_at`).

### 5.5 예약·결제 소유권 보강 후보

```sql
-- 후보 키
ALTER TABLE reservations
  ADD CONSTRAINT uq_reservation_id_user UNIQUE (id, user_id);
ALTER TABLE test_cards
  ADD CONSTRAINT uq_test_card_id_user UNIQUE (id, user_id);

-- payments.user_id 컬럼을 둔 설계라면 아래 복합 FK 사용 가능
ALTER TABLE payments
  ADD CONSTRAINT fk_payment_reservation_owner
  FOREIGN KEY (reservation_id, user_id) REFERENCES reservations(id, user_id);
ALTER TABLE payments
  ADD CONSTRAINT fk_payment_card_owner
  FOREIGN KEY (card_id, user_id) REFERENCES test_cards(id, user_id);

-- 멱등 키의 사용자와 예약 주체 일치
ALTER TABLE idempotency_keys
  ADD CONSTRAINT fk_idempotency_reservation_owner
  FOREIGN KEY (reservation_id, user_id) REFERENCES reservations(id, user_id);
```

이 예시는 **`payments.user_id`가 실제 존재**한다는 전제하에만 실행 가능하며, 초기 마이그레이션에 통합하거나 데이터 이관이 필요할 수 있다. 기존 v0.8에서는 별도 V3에 `payments.user_id NOT NULL`을 추가하는 초안이 있었으므로 **기존 DB 데이터 유무를 반드시 확인**한다.

### 5.6 권장 인덱스 후보

```sql
CREATE UNIQUE INDEX uq_reservation_active_user_game
  ON reservations (user_id, game_id)
  WHERE status IN ('HELD', 'CONFIRMED');

CREATE UNIQUE INDEX uq_reservation_active_game_seat
  ON reservations (game_seat_id)
  WHERE status IN ('HELD', 'CONFIRMED');

CREATE INDEX idx_games_home_team_start
  ON games (home_team_id, starts_at);
CREATE INDEX idx_gsp_section_game
  ON game_section_prices (section_id, game_id);
CREATE INDEX idx_game_seats_game_section
  ON game_seats (game_id, section_id);
CREATE INDEX idx_reservation_user_created
  ON reservations (user_id, created_at DESC);
CREATE INDEX idx_reservation_held_expiry
  ON reservations (hold_expires_at, id)
  WHERE status = 'HELD';
CREATE INDEX idx_outbox_pending
  ON outbox_events (next_attempt_at, created_at, id)
  WHERE publish_status = 'PENDING';
CREATE INDEX idx_notifications_user_newest
  ON notifications (user_id, created_at DESC, id DESC);
CREATE INDEX idx_idempotency_expiry
  ON idempotency_keys (expires_at)
  WHERE expires_at IS NOT NULL;
```

중복 UNIQUE와 같은 선두 키의 별도 인덱스는 실제 실행 계획을 확인한 뒤 제거·조정한다.

## 6. 반드시 검토해야 할 과거 DDL v0.8의 미확정·위험 지점

| 항목 | DDL v0.8의 상태·후보 | Phase 2 검토 사항 |
|---|---|---|
| 테스트 카드 번호 보관 | `number_last4`만 저장하는 제안 | **확정 요구사항은 입력 16자리 검증**. 재현·카드 선택·보안 요구와 양립하는지 검토; 저장 정책은 미승인 |
| 결제/카드 사용자 검증 | 처음 V1은 카드 존재만 검사, V3에서 소유권 보강 | 빈 DB 최초 생성이면 소유권 복합 FK를 초기 스키마에 포함하는 편이 적절 |
| 결제 결과 중복 | `UNIQUE(reservation_id)` 후보 | 한 선점 실패 후 재선점 정책과 일치하는지 검증; 최종 결과·시도 모델 구분 |
| Outbox 중복 | `(event_type,aggregate_type,aggregate_id)` UNIQUE 제안 | 같은 Aggregate에서 동일 유형의 이벤트가 여러 번 발생 가능한지 확인 후 적용 |
| Kafka 소비 이력 | `event_id`가 로컬 outbox UUID를 FK 참조 | 별도 프로세스/독립 소스 이벤트 소비 시 확장 제약 인지 |
| 예약 만료 | `HELD` 부분 UNIQUE | TTL 경과만으로 해제 불가; 상태 전이와 Lazy/Scheduler 구현 필수 |
| 좌석과 예약 상태 | 두 테이블에 상태 중복 | 단일 트랜잭션 내 함께 갱신하고 불일치 복구/검증 테스트 |
| 멱등 키 만료 | PK `idempotency_key` / `expires_at` | 만료 후 같은 문자열 재사용 시 경쟁·삭제 순서, 처리 중 자정, 중복 비즈니스 업무 보호 |
| 시간 CHECK | `AT TIME ZONE 'Asia/Seoul'` 기반 계산식 후보 | PostgreSQL 함수/타임존 동작과 Flyway 실제 실행 검증 필요 |
| 대량 시드 | 90,000개 좌석 | **BO-02 확정 (`V5`)**: `generate_series` set-based INSERT로 90구역·90,000석 생성 완료 |
| 경기 등록 경계 | 판매 시작 이후 신규 경기 등록 금지 | **BR-153 확정**: 경기장 `FOR UPDATE` 후 `clock_timestamp()`. `validated_at < sales_starts_at`만 허용. DDL이 아닌 서비스 트랜잭션에서 검증 |
| 잠금 순서 | 사용자·좌석·구단·경기장 잠금 후보 | 게임 등록, 홈구장 변경, 좌석 추가, Lazy/Scheduler, 취소 사이 데드락 분석 필요 |

## 7. 필수 통합 테스트 및 DDL 승인 기준

### 7.1 Flyway/기본 무결성

- 빈 PostgreSQL 16에서 Flyway 마이그레이션 성공, 애플리케이션 재기동 후 재적용 방지.
- 구단 이름, 경기장 `(name,city)`, 구역 `(stadium_id,code)`, 좌석 `(section_id,row_label,seat_number)` 중복 차단.
- 다른 경기장 간 같은 구역 코드 허용.
- 경기 `(stadium_id,starts_at)` 중복 금지; 홈팀 ≠ 원정팀.
- 다른 경기장 소속 구역을 게임에 판매 대상으로 연결하면 FK 실패.
- 판매 구역이 아니거나 다른 구역 소속 물리 좌석을 `game_seats`에 연결하면 FK 실패.
- `(game_id,seat_id)` 중복 금지, 같은 좌석은 서로 다른 경기에 연결 허용.
- 예약에서 `(game_seat_id,game_id)` 불일치 차단.
- 활성 `HELD/CONFIRMED` 사용자·경기 중복 및 좌석 중복 차단.
- `EXPIRED`·`CANCELLED` 이력 보존 중 신규 예약 허용.
- 다른 사용자 카드로 결제 연결 금지(소유권 강화 이후).
- 결제·환불 중복 결과 차단.

### 7.2 업무 서비스 통합 테스트(DDL 선언형 제약만으로 불충분)

- 판매 시작 7일 전 KST 자정 날짜 계산 및 연·월 경계.
- 신규 경기 등록(BR-153): 잠금 후 `clock_timestamp()` 기준 판매 시작 이전 허용 / 정각·이후 거부, 잠금 대기 중 마감 경과 거부, 마감 전 검증·마감 후 커밋 허용.
- 신규 좌석 반영: 동일 원칙 — 잠금 후 DB 검증 시각이 판매 시작 전이면 커밋이 이후여도 반영, 정각 이상이면 미반영.
- 판매 시작 이전 신규 선점 금지, 시작 정각 허용, 경기 시작 정각 거부.
- 동일 좌석 100개 동시 선점 중 성공 1개, 동일 사용자 다른 좌석 동시 요청 최대 1개.
- Lazy 만료와 Scheduler 경합, 결제 정확히 만료 시각 승인, 만료 후 결제 거부.
- 홈구장 변경과 경기 등록 경합, 미래 홈경기만 변경 금지.
- 결제 실패 즉시 좌석 반환, 취소 승인 후 환불 미완료 재예매.
- 멱등 키 동일/상이 내용·다른 사용자·자정 만료·만료 후 동일 키 재사용, 결제/취소 업무 중복 차단.
- Kafka 발행 실패·중복 발행·중복 소비·환불 복구·Mock 알림 중복 방지.

### 7.3 테스트 보고 규칙

- `./gradlew test`의 **통과·실패·skipped** 건수 구분.
- Docker 미설치 또는 데몬 중지라면 통합 테스트 **미검증**이라고 표시.
- 실제 SQL 실행 검증 전에는 DDL을 '확정' 또는 '검증 완료'라고 보고하지 않는다.
- DB가 기존에 사용 중이면 기존 Flyway 이력·데이터를 확인하고 파괴적 마이그레이션을 임의 실행하지 않는다.

## 8. 상세 설계에서 아직 결정할 사항

- **업무 정책:** 신규 경기 등록 시각 판정은 **BR-153으로 확정**. 좌석 일괄등록 정렬 키·실패 응답은 **BO-03으로 확정**(`requirements.md` §4.4). 남은 업무 OPEN은 만료 외 고정 결제 실패 사유(BO-04) 등(`decisions.md` §2).
- **초기 데이터:** 9개 경기장에 각각 10,000석을 배분하는 가상 구역·행·좌석 번호 구성은 **BO-02로 확정**되었고 `V5__seed_virtual_seats.sql`로 적용·검증 완료(구역 10 × 행 20 × 좌석 50, 총 90,000석).
- **구현 선택:** ID 생성 전략, JPA 매핑, 현재 예약 탐색 방법과 역정합성 감지, 잠금 순서/데드락 재시도, Scheduler 주기, 결제 처리 중 멱등 키 점유, Outbox 재시도 주기, 이벤트 스키마/토픽, 카드 영속화 정책, 예외 HTTP 코드.
- **성능:** 경기당 `game_seats` 배치 생성, 시드 적재, 인덱스/쿼리 플랜, 조회 페이지 전략.

---

**개발 에이전트용 결론:** `requirements.md`를 정책 기준으로 삼는다. `V2__create_core_schema.sql`·`V3__create_indexes.sql`은 PostgreSQL 16.11에서 실행 및 `SchemaConstraintsIT`로 검증 완료됐다. `V4__seed_kbo_teams_and_stadiums.sql`(구단·경기장)과 `V5__seed_virtual_seats.sql`(BO-02 가상 좌석 90,000석)도 적용·검증 완료됐으며, JPA Entity/Repository와 `JpaEntityRepositoryIT`로 매핑을 확인했다. 경기(`games`)·경기별 좌석(`game_seats`)은 자동 생성하지 않으며, 경기 등록 시 생성은 Phase 3 업무 로직 대상이다.
