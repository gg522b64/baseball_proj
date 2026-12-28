# 동시성과 정합성

이 문서는 좌석 선점·만료·결제·취소에서 어떤 경쟁이 생기고, 코드가 그 경쟁을 어떻게 막는지 설명한다.  
잠금은 `PESSIMISTIC_WRITE`이며 PostgreSQL에서는 `SELECT ... FOR UPDATE`로 실행된다.  
단순히 잠금을 건다는 사실보다, 잠금이 없으면 어떤 잘못된 상태가 커밋되는지를 기준으로 적는다.

업무 정책 문장은 `docs/requirements.md`, 결정 이력은 `docs/decisions.md` §1.9~1.11을 본다.

## 1. 동일 좌석 선점 경쟁

여러 사용자가 같은 경기의 같은 좌석을 동시에 선점하면, 잠금이 없을 때 다음이 가능하다.

1. 두 트랜잭션이 모두 `game_seats.status = AVAILABLE`을 읽는다.
2. 둘 다 활성 예약이 없다고 판단한다.
3. 둘 다 `HELD` 예약과 좌석 `HELD`를 저장한다.

결과적으로 한 좌석에 활성 예약이 두 건 생긴다.

현재 구현은 대상 `game_seats` 행을 먼저 잠근 뒤에 상태를 다시 읽는다.  
한 트랜잭션이 좌석을 `HELD`로 바꾸고 커밋할 때까지 다른 트랜잭션은 같은 행에서 대기한다.  
대기에서 풀린 쪽은 갱신된 상태를 보고 `SEAT_NOT_AVAILABLE`로 실패한다.

같은 사용자가 같은 경기의 서로 다른 좌석을 동시에 요청하는 경쟁도 있다.  
좌석 행만 잠그면 두 요청이 서로 다른 좌석을 잡고, 둘 다 “이 사용자의 활성 예약 없음”을 볼 수 있다.  
그래서 선점은 **요청 사용자 행을 먼저 잠가** 같은 사용자의 선점 요청을 직렬화한다.

## 2. 사용자 행 잠금과 경기 좌석 행 잠금

### 사용자 행

`UserRepository.findByIdForUpdate`로 요청 사용자를 잠근다.

막는 경쟁:

- 같은 사용자가 같은 경기에 두 좌석을 동시에 선점하는 경우
- 같은 사용자의 결제·취소가 겹치는 경우

다른 사용자끼리는 사용자 행이 다르므로 이 잠금 때문에 서로 기다리지 않는다.

### 경기 좌석 행

`GameSeatRepository.findByIdForUpdate`로 `game_seats`를 잠근다.

막는 경쟁:

- 동일 좌석에 대한 동시 선점
- 선점과 만료 Scheduler
- 결제와 만료
- 취소와 다른 사용자의 재선점

선점 경로에서는 대상 좌석뿐 아니라, 그 사용자의 기존 활성 예약이 가리키는 좌석도 함께 잠근다.  
만료된 자기 선점을 정리한 뒤 새 좌석을 잡는 과정에서 좌석 상태가 중간에 바뀌지 않게 하기 위해서다.

### 예약 행

`reservations` 행 잠금은 상태 전이를 직렬화한다.

막는 경쟁:

- 만료 처리와 결제
- 결제와 취소
- 같은 예약에 대한 동시 취소

`game_seats.status`와 `reservations.status`는 같은 트랜잭션에서 함께 바꾼다.  
한쪽만 커밋되면 조회 결과와 실제 예약이 어긋난다.

## 3. 잠금 획득 순서

데드락을 피하려면 모든 경로가 같은 종류의 행을 같은 순서로 잡아야 한다.  
현재 코드의 순서는 다음과 같다.

| 경로 | 잠금 순서 |
| --- | --- |
| 선점 | 요청 사용자 → `game_seats` ID 오름차순 → `reservations` ID 오름차순 → `clock_timestamp()` |
| 결제 | `idempotency_keys` → 요청 사용자 → `game_seats` → `reservations` → `clock_timestamp()` |
| 취소 | 결제와 동일 |
| 만료 Scheduler / Lazy 정리 | `game_seats` → `reservations` → `clock_timestamp()`. 사용자 행은 잠그지 않음 |
| 경기 등록 | 경기장 → 홈 구단 → `clock_timestamp()` |
| 홈경기장 변경 | 경기장 → 구단 → `clock_timestamp()` |
| 좌석 일괄 등록 | 경기장 → `clock_timestamp()` |

선점·결제·취소는 좌석 다음에 예약을 잠근다.  
Scheduler도 좌석 다음에 예약을 잠근다.  
결제와 Scheduler가 같은 좌석에서 만나면, 한쪽이 좌석과 예약을 모두 잡은 뒤에만 상태를 바꾼다.

결제·취소가 멱등 키를 사용자보다 먼저 잠그는 이유:

- 같은 키의 동시 요청을 좌석 잠금 전에 직렬화한다.
- `idempotency_keys`에 `(reservation_id, user_id)` FK가 있어, 키 행을 만들기 전에 예약 소유권만 잠금 없이 확인한다.

선점이 여러 좌석·예약을 잠글 때는 ID 오름차순으로 잡는다.  
한 요청이 좌석 10을 먼저 잡고 다른 요청이 좌석 3을 먼저 잡는 교차 대기를 줄이기 위해서다.

경기장 행은 선점 경로에서 잠그지 않는다.  
잠그면 같은 경기의 서로 다른 좌석 선점까지 한 줄로 묶인다. Phase 6-1의 서로 다른 좌석 100명 선점에서 lock wait 0이 관측된 것과 맞다.

## 4. 부분 UNIQUE 인덱스의 역할

서비스 잠금이 있어도, 버그나 잠금 누락이 있으면 DB가 마지막에 막아야 한다.  
`V3__create_indexes.sql`의 부분 UNIQUE가 그 역할이다.

```sql
CREATE UNIQUE INDEX uq_reservations_active_user_game
    ON reservations (user_id, game_id)
    WHERE status IN ('HELD', 'CONFIRMED');

CREATE UNIQUE INDEX uq_reservations_active_game_seat
    ON reservations (game_seat_id)
    WHERE status IN ('HELD', 'CONFIRMED');
```

일반 UNIQUE와 다른 점:

- `EXPIRED`, `PAYMENT_FAILED`, `CANCELLED` 이력은 여러 건 남을 수 있다.
- 활성 상태만 유일하면 되므로, 만료·실패 후 재선점이 가능하다.

선점 INSERT가 이 인덱스와 충돌하면 `SeatHoldService`는 `DataIntegrityViolationException`을 업무 오류로 바꾼다.

- `uq_reservations_active_user_game` → `ACTIVE_HOLD_EXISTS`
- 그 외 제약 충돌 → `SEAT_NOT_AVAILABLE`

부분 UNIQUE는 잠금을 대체하지 않는다.  
잠금이 없으면 충돌이 나더라도 어느 요청이 이겼는지 응답을 안정적으로 만들기 어렵고, 좌석 상태와 예약 상태를 한 번에 맞추기도 어렵다.  
잠금이 정상 경로를 직렬화하고, 인덱스는 활성 예약 중복 커밋을 막는다.

## 5. 5분 선점 만료

선점 성공 시 `hold_expires_at = held_at + 5분`이다.  
만료 판정은 `GameTimePolicy.isHoldExpired`이며, **만료 시각과 같으면 아직 유효**하고 그 이후에만 만료다.

만료되면 같은 트랜잭션에서:

- 예약 `HELD` → `EXPIRED`
- 좌석 `HELD` → `AVAILABLE`

### Lazy 처리

다음 요청이 해당 좌석이나 사용자의 만료된 선점을 만나면, 그 요청 트랜잭션 안에서 정리한다.

- 다른 사용자의 선점 요청
- 같은 사용자의 새 선점 요청

결제 요청은 만료된 선점을 발견하면 `HOLD_EXPIRED`로 거부한다.  
이 거부 자체는 만료 정리를 커밋하지 않는다. 좌석 반환은 Lazy 선점 경로나 Scheduler가 수행한다.

### Scheduler 처리

`HoldExpirationScheduler`는 30초마다 `HoldExpirationService.expireDueHolds()`를 호출한다.

1. DB `clock_timestamp()`로 만료된 `HELD` 예약을 최대 100건 조회한다.
2. 예약마다 `REQUIRES_NEW` 트랜잭션에서 좌석 → 예약 순으로 잠근다.
3. 다시 상태와 만료 시각을 확인한 뒤에만 만료 처리한다.

Scheduler는 보조 정리다.  
Scheduler가 늦어도, 다음 선점 요청의 Lazy 처리와 결제 시각 검증이 만료된 선점의 결제를 막는다.  
정합성의 최종 기준은 요청 트랜잭션과 PostgreSQL이다.

## 6. 만료와 결제 사이의 경합

만료 시각 근처에서 결제와 Scheduler가 동시에 들어올 수 있다.

가능한 잘못된 결과:

- 결제가 `HELD`를 보고 진행하는 동안 Scheduler가 좌석을 `AVAILABLE`로 되돌림
- Scheduler가 만료 처리하는 동안 결제가 예약을 `CONFIRMED`로 바꿈
- 만료 시각이 지났는데도 결제가 성공함

현재 처리:

1. 결제와 Scheduler 모두 해당 `game_seats`를 잠근다.
2. 이어서 같은 `reservations` 행을 잠근다.
3. 잠금 이후에 `clock_timestamp()`를 읽는다.
4. 결제는 예약이 `HELD`이고 `now <= hold_expires_at`일 때만 성공한다.
5. Scheduler는 예약이 여전히 `HELD`이고 `now > hold_expires_at`일 때만 만료한다.

따라서 한 예약에 대해 커밋되는 결과는 하나다.

- 유효한 선점: 결제 성공, 예약 `CONFIRMED`, 좌석 `SOLD`
- 만료된 선점: 결제 409 `HOLD_EXPIRED`, 이후 만료 정리로 예약 `EXPIRED`, 좌석 `AVAILABLE`

`PaymentIT.paymentAndSchedulerRaceLeavesSingleValidTransition`이 두 경우를 모두 검증한다.

## 7. 결제·취소 멱등 키

결제와 취소는 `Idempotency-Key` 헤더가 필요하다.  
키 원문이 `idempotency_keys`의 PK다. 서비스 전역에서 유일하다.

처리 순서:

1. 키를 정규화한다. 공백·빈 값·255자 초과는 `INVALID_REQUEST`.
2. 예약 소유권만 잠금 없이 확인한다. 다른 사용자 예약은 `NOT_FOUND`.
3. 키 행을 `FOR UPDATE`로 잡거나, `INSERT ... ON CONFLICT DO NOTHING`으로 `PROCESSING`을 넣는다.
4. 같은 키·같은 요청 해시·`COMPLETED`이면 현재 결과를 다시 반환한다.
5. 같은 키인데 사용자·예약·작업 종류·요청 해시가 다르면 `IDEMPOTENCY_KEY_MISMATCH`.
6. 같은 키가 아직 `PROCESSING`이면 `IDEMPOTENCY_IN_PROGRESS`.
7. 업무 처리 후 키를 `COMPLETED`로 바꾸고, 완료일 다음 날 00:00 KST를 `expires_at`에 넣는다.

요청 해시는 SHA-256이다.

- 결제: `PAYMENT|{userId}|{reservationId}|{cardId}`
- 취소: `CANCELLATION|{userId}|{reservationId}`

키 점유, 결제 또는 취소, 키 완료는 한 트랜잭션이다.  
커밋 전에 실패하면 `PROCESSING` 행도 롤백된다.

멱등 키만으로는 부족하다. 키가 만료되어 삭제된 뒤에도 같은 예약을 다시 결제하면 안 된다.  
그 보호는 `payments UNIQUE(reservation_id)`, 예약 상태, 환불 `UNIQUE(payment_id)`가 담당한다.

이미 취소된 예약에 다른 키로 다시 취소를 요청하면, 새 환불을 만들지 않고 기존 환불을 반환한다.

## 8. DB 시각을 기준으로 검증하는 이유

`DatabaseClock`은 `SELECT clock_timestamp()`를 읽는다.

애플리케이션 `Instant.now()`를 쓰지 않는 이유:

- 서버마다 시계가 다를 수 있다.
- 잠금 대기 중에 판매 시작, 선점 만료, 취소 마감이 지날 수 있다.
- `now()`는 트랜잭션 시작 시각에 고정될 수 있어, 대기 후 판정에 맞지 않는다.

그래서 시간 검증은 **필요한 행 잠금을 획득한 뒤**의 `clock_timestamp()`로 한다.

경계:

- 신규 선점: `sales_starts_at <= now < starts_at`
- 선점 유효·결제 가능: `now <= hold_expires_at`
- 취소 가능: `now <= starts_at - 2시간`
- 경기 등록·좌석 보충: 경기장 잠금 후 `validated_at < sales_starts_at`

카드 만료만 KST 날짜 기준이다. 유효기간 당일 끝까지 유효하다.

## 9. Testcontainers 동시성 테스트 결과

동일 밀리초 시작이 필요한 정합성 검증은 k6가 아니라 Testcontainers 통합 테스트의 `CountDownLatch`를 기준으로 한다.

| 테스트 | 확인한 결과 |
| --- | --- |
| `SeatHoldIT.allowsOnlyOneWinnerAmongOneHundredConcurrentHolds` | 동일 좌석 100요청 중 201이 1건, 409가 99건. 활성 예약 1건, 좌석 `HELD` |
| `SeatHoldIT.allowsOnlyOneHoldWhenSameUserRequestsTwoSeatsConcurrently` | 같은 사용자의 동시 선점은 최대 1건 |
| `SeatHoldIT.allowsIndependentHoldsOnDifferentSeats` | 서로 다른 좌석은 각각 선점 가능 |
| `SeatHoldIT.lazyExpiryAndSchedulerCanRunTogether` | Lazy와 Scheduler가 겹쳐도 만료 예약은 `EXPIRED`, 새 선점 1건 |
| `SeatHoldIT.rollsBackReservationAndSeatTogetherOnTechnicalFailure` | 기술 실패 시 예약과 좌석이 함께 롤백 |
| `PaymentIT.concurrentSameKeyReturnsSinglePaymentResult` | 동일 키 동시 결제는 결제 1건 |
| `PaymentIT.paymentAndSchedulerRaceLeavesSingleValidTransition` | 유효 선점 결제는 성공, 만료 선점 결제는 409. 상태 불일치 없음 |
| `CancellationIT.concurrentCancellationsCreateSingleRefund` | 동시 취소는 환불 1건 |
| `CancellationIT.paymentAndCancellationRaceKeepsConsistentState` | 결제·취소 경합 후 상태 일치 |
| `GameRegistrationIT.serializesHomeStadiumChangeAgainstGameRegistration` | 홈구장 변경과 경기 등록이 직렬화됨 |
| `SeatBulkRegistrationIT.serializesConcurrentRegistrationOfTheSameNewSeat` | 같은 신규 좌석 동시 등록이 한 번만 성공 |

Phase 6-1 k6 동일 좌석 선점은 3회 모두 성공 1, 충돌 99, HTTP 5xx 0이었다.  
k6 VU 시작은 같은 밀리초를 보장하지 않으므로, 100명 동시 선점의 정합성 근거는 `SeatHoldIT`다.

현재 전체 회귀 테스트는 170건 통과, 실패 0, skipped 0이다. 상세는 `docs/testing.md`를 본다.

## 10. 트레이드오프와 남은 한계

- 동일 좌석 선점은 의도적으로 직렬화한다. 처리량을 위해 잠금을 빼지 않는다.
- 사용자 행 잠금은 같은 사용자의 요청만 묶는다. 사용자 수가 많아도 서로 다른 좌석은 병렬로 진행된다.
- 결제 만료 거부는 만료 정리를 커밋하지 않는다. 만료 직후 짧은 시간 동안 좌석이 `HELD`로 남을 수 있고, Lazy 또는 Scheduler가 반환한다.
- 다중 애플리케이션 인스턴스에서의 잠금 경합은 이번 측정·테스트 범위에 없다. 현재 검증은 단일 앱 + PostgreSQL이다.
- 데드락 자동 재시도는 구현하지 않았다. 잠금 순서로 교차 대기를 줄이는 방식이다.
