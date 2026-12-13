# Phase 2 — ERD / DB / Entity / Seed Notes

## 검증 결과 (2026-12-11)

| 항목 | 결과 | 근거 |
| --- | --- | --- |
| Flyway V1~V5 적용 | ✅ | Testcontainers PostgreSQL 16.11 및 로컬 Compose PostgreSQL 16.11 모두 성공 (기존 V1 보존) |
| DB 제약 조건 통합 테스트 | ✅ 11건 | `SchemaConstraintsIT` (PK/FK/복합 FK/UNIQUE/부분 UNIQUE/CHECK/경계값) |
| JPA 매핑·시드 통합 테스트 | ✅ 3건 | `JpaEntityRepositoryIT` (`ddl-auto=validate`, Entity 16개·Repository 16개, V4·V5 시드 검증) |
| 전체 회귀 테스트 | ✅ 24건 | 단위 8 + IT 16 (실패 0 / 오류 0 / skipped 0) |
| Gradle 빌드·bootJar | ✅ | `./gradlew test bootJar` 성공 |

## 단계별 작업 내역

### Phase 2-1 — 핵심 DDL 및 인덱스 (`V2`, `V3`)
- `V2__create_core_schema.sql`: 핵심 도메인 16개 테이블, PK/FK/복합 FK, UNIQUE, CHECK 제약 정의
  - KST 기준 판매 시작 시각 제약(`sales_starts_at = 경기일 KST -7일 00:00`)
  - 멱등 키 만료 시각 제약(`expires_at = 완료일 다음 날 KST 00:00`)
  - `payments`·`idempotency_keys`의 `(reservation_id, user_id)` 복합 FK로 소유권 일치 보장
- `V3__create_indexes.sql`:
  - 활성 예약 부분 UNIQUE 인덱스(`WHERE status IN ('HELD', 'CONFIRMED')`): 동일 사용자·경기 중복 선점 및 동일 경기 좌석 중복 선점 차단
  - 조회·만료 정리·Outbox 폴링·알림 조회용 보조 인덱스
- `SchemaConstraintsIT`: 실제 PostgreSQL 16.11에서 제약 위반/허용 케이스 검증

### Phase 2-2 — JPA Entity·Repository 및 구단·경기장 시드 (`V4`)
- `SchemaConstraintsIT` 보강: 멱등 키 전역 유일성·상태 CHECK, 예약 시각 CHECK·`PAYMENT_FAILED` 재선점, 결제/환불 상태·사유 CHECK, 테스트 카드·Outbox CHECK 및 NULL 경계 테스트 추가
- **JPA Entity 16개 / Repository 16개** 구현 (`ddl-auto=validate` 통과)
  - `user`: `User` (`UserRole`)
  - `stadium`: `Stadium`, `Section`
  - `team`: `Team`
  - `seat`: `Seat`
  - `game`: `Game`, `GameSectionPrice` (`GameSectionPriceId`), `GameSeat` (`GameSeatStatus`)
  - `reservation`: `Reservation` (`ReservationStatus`)
  - `payment`: `TestCard` (`CardBrand`), `Payment` (`PaymentStatus`), `IdempotencyKey` (`IdempotencyOperationType`, `IdempotencyProcessingStatus`)
  - `refund`: `Refund` (`RefundStatus`)
  - `outbox`: `OutboxEvent` (`OutboxPublishStatus`), `ConsumedEvent` (`ConsumedEventId`)
  - `notification`: `Notification`
- `V4__seed_kbo_teams_and_stadiums.sql`:
  - KBO 경기장 9개(참고 수용인원 합계 184,278명), 구단 10개, 홈경기장 매핑(잠실야구장: LG·두산 공유)

### Phase 2-3 — BO-02 가상 좌석 시드 (`V5`)
- `V5__seed_virtual_seats.sql`:
  - BO-02 확정 배치를 `generate_series` 기반 set-based INSERT로 적재 (90,000건 개별 INSERT 미사용)
  - 경기장당 10구역(`S01`~`S10`, `테스트 구역 01`~`10`) × 20행(`A`~`T`) × 50좌석(`1`~`50`) = 10,000석
  - 9개 경기장 총 **90구역 / 90,000좌석** (예상치 못한 중복 충돌을 숨기지 않도록 엄격 INSERT 적용)
- `JpaEntityRepositoryIT`로 구역·행·좌석 수량, 번호 범위, 중복 없음, 구단·경기장 유지, `games`·`game_seats` 0건 검증

## Decisions Made

1. **Flyway 불변 원칙**
   - 적용된 마이그레이션(`V1`~`V5`)은 수정·삭제하지 않고 새 버전으로만 변경한다.
2. **JPA 매핑 정책**
   - 연관관계는 스칼라 FK ID 필드로 유지하고 불필요한 양방향 매핑·`EAGER` 로딩을 배제했다.
   - 복합 키(`GameSectionPrice`, `ConsumedEvent`)는 `@EmbeddedId`를 사용한다.
   - 자연키·복합키 엔티티(`GameSectionPrice`, `IdempotencyKey`, `OutboxEvent`, `ConsumedEvent`)만 `Persistable` + `@PostLoad/@PostPersist`로 불필요한 SELECT를 방지했다.
   - `TIMESTAMPTZ` → `Instant`, `DATE` → `LocalDate`, `UUID` → `UUID`, `JSONB` → `@JdbcTypeCode(SqlTypes.JSON)`로 매핑했다.
   - Phase 3~4 동시성 제어를 위해 주요 Repository에 `@Lock(LockModeType.PESSIMISTIC_WRITE)` 잠금 조회 메서드를 준비했다.
3. **시드 데이터 경계**
   - 경기장 참고 수용인원(`capacity`, 합계 184,278)과 가상 테스트 좌석(90,000석)은 별도 개념으로 유지한다.
   - 초기 시드는 ADMIN 좌석 일괄등록 100좌석 API 한도와 무관하며, `games`와 `game_seats`는 자동 생성하지 않는다.
4. **정책 문서 동기화**
   - BR-153(신규 경기 등록 시각 판정)과 BO-02(가상 좌석 배치) 확정을 `docs/requirements.md`, `docs/decisions.md`, `docs/erd.md`, `README.md`에 반영했다.

## Explicitly Not Done in Phase 2

- Controller / Service / DTO 및 비즈니스 API 구현
- 인증·인가 (JWT 도입, `SecurityConfig`의 임시 `permitAll` 및 `InMemoryUserDetailsManager` 제거, ADMIN 시드)
- 신규 경기 등록 시 BR-153 잠금·시각 검증 및 `game_seats` set-based 배치 생성
- 좌석 선점·만료 정리(Lazy + Scheduler)·결제·취소·환불·Outbox/Kafka 연동

## Open Items (Phase 3~5 대상)

- **업무 OPEN (`docs/decisions.md` §2)**
  - BO-03: 좌석 일괄등록 정렬 키·실패 응답은 이후 확정 (`requirements.md` §4.4)
  - BO-04: 카드 만료 외 고정 결제 실패 사유
- **기술 OPEN (`docs/decisions.md` §3)**
  - TO-01 ~ TO-08: 카드 저장 방식, 멱등 키 저장/만료/복구, Outbox/Consumer 제약, Lazy+Scheduler 주기, 잠금 순서, Kafka 토픽/스키마, JWT 라이브러리, ADMIN 시드 설정 주입
