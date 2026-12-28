# API

실제 Controller와 DTO를 기준으로 정리한다.  
이 프로젝트는 Mock 결제·Mock 환불·Mock 알림을 사용한다. 실제 PG나 실제 발송 채널 API는 없다.

기본 경로 prefix는 `/api/v1`이다.  
인증이 필요한 API는 `Authorization: Bearer {accessToken}`을 사용한다.  
오류 응답은 공통으로 다음 형태다.

```json
{
  "timestamp": "2026-12-21T00:00:00Z",
  "code": "SEAT_NOT_AVAILABLE",
  "message": "이미 선점되었거나 판매된 좌석입니다.",
  "path": "/api/v1/games/1/seats/10/holds"
}
```

시각 필드는 ISO-8601이다. 업무 판정 시간대는 `Asia/Seoul`이다.

## 1. 인증과 권한

| 구분 | 접근 |
| --- | --- |
| 공개 | `POST /auth/signup`, `POST /auth/login`, `GET /games`, `GET /games/**`, `/actuator/health`, `/actuator/info` |
| USER | 그 외 인증 API. `GET /api/v1/reservations` 포함 |
| ADMIN | `/api/v1/admin/**` |

세션은 사용하지 않는다. JWT Access Token만 발급하며 기본 만료는 30분이다.  
토큰 시크릿은 환경변수로 주입한다. 이 문서에는 값을 적지 않는다.

## 2. 공개 조회 API

인증 없이 호출한다.

### `GET /api/v1/games`

등록된 경기 목록. 시작 시각, ID 오름차순.

응답 항목: `id`, `homeTeamId`, `homeTeamName`, `awayTeamId`, `awayTeamName`, `stadiumId`, `stadiumName`, `stadiumCity`, `startsAt`, `salesStartsAt`, `sectionPrices[]` (`sectionId`, `sectionCode`, `price`)

### `GET /api/v1/games/{gameId}`

경기 상세. 없으면 `404 NOT_FOUND`.

### `GET /api/v1/games/{gameId}/seats?sectionId=`

경기장 물리 좌석 목록. `sectionId`는 선택이다.

응답 항목:

- `seatId`, `sectionCode`, `rowLabel`, `seatNumber`
- `onSale`: 해당 경기 판매 구역이면 true
- `price`: 판매 구역이 아니면 null
- `gameSeatStatus`: `AVAILABLE` / `HELD` / `SOLD`. `game_seats`가 없으면 null
- `reservable`: 판매 중이고 판매 구역이며 상태가 `AVAILABLE`일 때만 true

미판매 구역 좌석과 판매 시작 이후 추가된 물리 좌석도 조회되지만 `reservable=false`다.  
페이지네이션은 없다. 전체 조회는 경기장 좌석 전체를 반환한다.

## 3. 인증 API

### `POST /api/v1/auth/signup`

요청: `email`, `password` (8~72자)  
성공: `201` `{ id, email, role, createdAt }`  
중복 이메일: `409 DUPLICATE_EMAIL`

비밀번호는 BCrypt로 해시한다.

### `POST /api/v1/auth/login`

요청: `email`, `password`  
성공: `200` `{ accessToken, tokenType, expiresIn }`  
실패: `401 INVALID_CREDENTIALS`

### `GET /api/v1/auth/me`

성공: `200` `{ id, email, role }`  
토큰 없음·무효: `401 UNAUTHORIZED` 또는 `INVALID_TOKEN`

### `GET /api/v1/admin/ping`

ADMIN 확인용. `{ status, email, role }`

## 4. 관리자 API

모두 ADMIN JWT가 필요하다. USER는 `403 FORBIDDEN`, 미인증은 `401`이다.

### 구단

| 메서드 | 경로 | 설명 |
| --- | --- | --- |
| POST | `/api/v1/admin/teams` | `{ name }` 등록, `201` |
| GET | `/api/v1/admin/teams` | 목록 |
| GET | `/api/v1/admin/teams/{teamId}` | 상세 |
| PUT | `/api/v1/admin/teams/{teamId}/home-stadium` | `{ stadiumId }` 지정·변경 |

구단명 중복은 `409 DUPLICATE_TEAM`.  
미래 홈경기가 있으면 홈경기장 변경은 `409 HOME_STADIUM_CHANGE_BLOCKED`.

### 경기장·구역

| 메서드 | 경로 | 설명 |
| --- | --- | --- |
| POST | `/api/v1/admin/stadiums` | `{ name, city, referenceCapacity? }` |
| GET | `/api/v1/admin/stadiums` | 목록 |
| GET | `/api/v1/admin/stadiums/{stadiumId}` | 상세 |
| POST | `/api/v1/admin/stadiums/{stadiumId}/sections` | `{ code, name }` |
| GET | `/api/v1/admin/stadiums/{stadiumId}/sections` | 구역 목록 |
| GET | `/api/v1/admin/stadiums/{stadiumId}/sections/{sectionId}` | 구역 상세 |

경기장 `(name, city)` 중복은 `409 DUPLICATE_STADIUM`.  
같은 경기장 구역 코드 중복은 `409 DUPLICATE_SECTION`.

### 좌석 일괄 등록

`POST /api/v1/admin/stadiums/{stadiumId}/seat-registrations`  
성공 HTTP는 `200`이다. 일부 좌석이 중복·실패여도 한도 초과가 아니면 200과 집계 본문을 반환한다.

```json
{
  "ranges": [
    { "sectionCode": "S01", "rowLabel": "A", "seatFrom": 1, "seatTo": 10 }
  ]
}
```

한 요청의 확장 좌석 수는 100석을 넘을 수 없다. 초과 시 `400 SEAT_LIMIT_EXCEEDED`이며 저장하지 않는다.

응답: `requestCount`, `successCount`, `duplicateCount`, `failureCount`, `limitQuantity`, `seats[]`, `failures[]`  
부분 성공을 허용한다. 판매 시작 전 경기에만 새 물리 좌석의 `game_seats`를 보충한다.

### 경기

| 메서드 | 경로 | 설명 |
| --- | --- | --- |
| POST | `/api/v1/admin/games` | 경기 등록, `201` |
| GET | `/api/v1/admin/games` | 관리자 목록 |
| GET | `/api/v1/admin/games/{gameId}` | 관리자 상세 |
| GET | `/api/v1/admin/games/{gameId}/seats` | 좌석 조회. 공개 조회와 같은 본문, `sectionId` 없음 |

등록 요청:

```json
{
  "homeTeamId": 1,
  "awayTeamId": 2,
  "stadiumId": 1,
  "startsAt": "2026-12-28T09:00:00Z",
  "sectionPrices": [{ "sectionId": 11, "price": 15000 }]
}
```

관리자 경기 응답은 팀·경기장 표시명 없이 ID와 `createdAt`, `sectionPrices`를 반환한다.

등록 오류 예:

- `400 GAME_TEAMS_MUST_DIFFER`, `HOME_STADIUM_MISMATCH`, `GAME_START_NOT_FUTURE`
- `409 GAME_REGISTRATION_CLOSED`, `DUPLICATE_GAME`

## 5. 좌석 선점

`POST /api/v1/games/{gameId}/seats/{seatId}/holds`  
인증 USER. 요청 본문 없음. 성공 `201`.

```json
{
  "reservationId": 100,
  "gameId": 1,
  "seatId": 10,
  "gameSeatId": 50,
  "status": "HELD",
  "priceSnapshot": 15000,
  "heldAt": "2026-12-21T01:00:00Z",
  "holdExpiresAt": "2026-12-21T01:05:00Z"
}
```

주요 오류:

| HTTP | code | 의미 |
| --- | --- | --- |
| 401 | `UNAUTHORIZED` | 미인증 |
| 404 | `NOT_FOUND` | 경기 없음 |
| 409 | `HOLD_WINDOW_CLOSED` | 판매 시작 전 또는 경기 시작 이후 |
| 409 | `SEAT_NOT_ON_SALE` | 판매 대상 좌석이 아님 |
| 409 | `SEAT_NOT_AVAILABLE` | 이미 선점·판매됨 |
| 409 | `ACTIVE_HOLD_EXISTS` | 같은 경기에 유효 선점 있음 |
| 409 | `CONFIRMED_RESERVATION_EXISTS` | 같은 경기에 확정 예매 있음 |

선점 유효 시간은 5분이다. 만료 시각과 같으면 아직 유효하다.

선점 응답의 `reservationId`를 결제·취소·예약 조회에 사용한다.

## 5.1 예약 조회

인증 USER. 본인 예약만 반환한다. 다른 사용자 예약과 없는 예약은 `404 NOT_FOUND`다.  
조회는 읽기 전용이며, 만료된 `HELD`를 이 API가 `EXPIRED`로 바꾸지 않는다.

### `GET /api/v1/reservations`

본인 예약 목록. `createdAt DESC`. 없으면 빈 배열.

### `GET /api/v1/reservations/{reservationId}`

본인 예약 상세. 목록 항목과 같은 본문이다.

```json
{
  "reservationId": 100,
  "status": "CONFIRMED",
  "gameId": 1,
  "homeTeamId": 1,
  "homeTeamName": "LG 트윈스",
  "awayTeamId": 2,
  "awayTeamName": "두산 베어스",
  "stadiumId": 1,
  "stadiumName": "서울 잠실야구장",
  "stadiumCity": "서울",
  "startsAt": "2026-12-24T09:30:00Z",
  "salesStartsAt": "2026-12-16T15:00:00Z",
  "seatId": 10,
  "gameSeatId": 50,
  "sectionCode": "S01",
  "sectionName": "테스트 구역 01",
  "rowLabel": "A",
  "seatNumber": 1,
  "gameSeatStatus": "SOLD",
  "priceSnapshot": 15000,
  "heldAt": "2026-12-21T01:00:00Z",
  "holdExpiresAt": "2026-12-21T01:05:00Z",
  "confirmedAt": "2026-12-21T01:02:00Z",
  "cancelledAt": null,
  "paymentId": 20,
  "paymentStatus": "SUCCEEDED",
  "paymentFailureReason": null,
  "refundId": null,
  "refundStatus": null,
  "refundRequestedAt": null,
  "refundCompletedAt": null,
  "cancellable": true
}
```

`cancellable`은 기존 취소 정책과 같다. `CONFIRMED`이고 결제가 `SUCCEEDED`이며 DB 시각이 경기 시작 2시간 전 이하일 때만 true다.  
결제·환불이 없으면 해당 필드는 null이다.

## 6. 테스트 카드

실제 카드 결제가 아니다. 등록 시 숫자 16자리를 검증하고, DB와 조회 응답에는 마지막 4자리만 남긴다.

### `POST /api/v1/cards`

```json
{
  "alias": "테스트카드",
  "cardNumber": "4111111111111111",
  "expiresOn": "2028-12-31",
  "brand": "VISA"
}
```

`brand`는 `VISA` 또는 `MASTERCARD`. 성공 `201`.  
만료 카드는 `400 CARD_EXPIRED`. 형식 오류는 `400 INVALID_REQUEST`.

응답: `id`, `alias`, `numberLast4`, `expiresOn`, `brand`, `createdAt`

### `GET /api/v1/cards`

본인 카드 목록. 전체 카드번호는 반환하지 않는다.

## 7. Mock 결제

`POST /api/v1/reservations/{reservationId}/payments`  
헤더 `Idempotency-Key` 필수. 본문 `{ "cardId": 1 }`.

성공·Mock 실패 모두 HTTP `200`이다. 실패 여부는 `paymentStatus`로 구분한다.

```json
{
  "paymentId": 20,
  "reservationId": 100,
  "cardId": 1,
  "amount": 15000,
  "paymentStatus": "SUCCEEDED",
  "failureReason": null,
  "reservationStatus": "CONFIRMED",
  "seatStatus": "SOLD",
  "processedAt": "2026-12-21T01:02:00Z"
}
```

고정 실패 사유는 카드 만료 `CARD_EXPIRED`다.  
확률 실패는 `app.payment.failure-rate` 기본 0.0이며, 발생 시 저장 사유는 `MOCK_DECLINED`다.

결제 실패 시 예약은 `PAYMENT_FAILED`, 좌석은 `AVAILABLE`이 된다.  
같은 예약에 다른 키로 다시 결제하면 새 결제를 만들지 않고 기존 실패 결과를 반환한다. 성공하려면 새 선점이 필요하다.  
이미 성공한 예약도 다른 키로 다시 호출하면 기존 결제 1건을 반환한다.

주요 오류:

| HTTP | code | 의미 |
| --- | --- | --- |
| 400 | `INVALID_REQUEST` | 키 형식 오류, 본문 검증 실패 |
| 404 | `NOT_FOUND` | 다른 사용자 예약·카드, 없는 예약 |
| 409 | `HOLD_EXPIRED` | 선점 만료 |
| 409 | `RESERVATION_NOT_PAYABLE` | `HELD`가 아님 |
| 409 | `IDEMPOTENCY_KEY_MISMATCH` | 같은 키, 다른 요청 |
| 409 | `IDEMPOTENCY_IN_PROGRESS` | 같은 키 처리 중 |

같은 키·같은 요청의 재호출은 현재 결제 결과를 반환한다.  
결제 가능 시각은 잠금 후 DB 시각이 `hold_expires_at` 이하일 때다. 경기 시작 이후여도 유효한 선점은 결제할 수 있다.

## 8. 예매 취소

`POST /api/v1/reservations/{reservationId}/cancellations`  
헤더 `Idempotency-Key` 필수. 본문 없음. 성공 `200`.

```json
{
  "reservationId": 100,
  "reservationStatus": "CANCELLED",
  "seatStatus": "AVAILABLE",
  "paymentId": 20,
  "refundId": 7,
  "refundStatus": "REQUESTED",
  "cancelledAt": "2026-12-21T02:00:00Z",
  "refundRequestedAt": "2026-12-21T02:00:00Z"
}
```

취소 직후 환불은 `REQUESTED`다. Kafka Consumer가 이후 `COMPLETED`로 바꾼다.  
좌석은 환불 완료를 기다리지 않고 `AVAILABLE`이 된다.

취소 마감은 경기 시작 2시간 전이며, 마감 시각과 같으면 허용한다.

주요 오류:

| HTTP | code | 의미 |
| --- | --- | --- |
| 404 | `NOT_FOUND` | 다른 사용자 예약 |
| 409 | `RESERVATION_NOT_CANCELLABLE` | 확정 예매가 아님 |
| 409 | `CANCELLATION_CLOSED` | 취소 마감 이후 |
| 409 | `PAYMENT_NOT_SUCCEEDED` | 성공 결제 없음 |
| 409 | `IDEMPOTENCY_KEY_MISMATCH` | 같은 키, 다른 요청. 결제 키와 취소 키도 공유하므로 작업 종류가 다르면 불일치 |

이미 취소된 예약은 다른 키로 다시 요청해도 기존 환불을 반환한다.

## 9. 알림 조회

`GET /api/v1/notifications?page=&size=`  
인증 사용자. 본인 알림만 `createdAt DESC, id DESC`.

- `page` 기본 0, 음수면 `400 INVALID_REQUEST`
- `size` 기본 10, 0 이하면 10, 최대 100

```json
{
  "content": [
    {
      "id": 1,
      "eventId": "2d0c0a3e-....",
      "message": "예매가 확정되었습니다. 예약번호 100",
      "createdAt": "2026-12-21T01:02:05Z"
    }
  ],
  "page": 0,
  "size": 10,
  "totalElements": 1,
  "totalPages": 1
}
```

알림은 결제 API 응답 시점이 아니라 Kafka Consumer 처리 이후에 생긴다.

## 10. 실패 이벤트 관리 API

ADMIN 전용.

| 메서드 | 경로 | 설명 |
| --- | --- | --- |
| GET | `/api/v1/admin/failed-events` | 실패 이벤트 목록 |
| GET | `/api/v1/admin/failed-events/metrics` | 격리·재처리 건수 |
| GET | `/api/v1/admin/failed-events/{id}` | 상세. `payload` 포함 |
| PUT | `/api/v1/admin/failed-events/{id}/payload` | `{ "payload": "..." }` 수정 |
| POST | `/api/v1/admin/failed-events/{id}/reprocess` | 격리 이벤트 재처리 |
| GET | `/api/v1/admin/kafka/consumer-lag` | Consumer group lag |

목록 항목: `id`, `topic`, `partitionId`, `recordOffset`, `consumerName`, `eventId`, `errorType`, `errorReason`, `attemptCount`, `status`, `firstFailedAt`, `isolatedAt`, `reprocessStatus`, `reprocessResult`, `reprocessedAt`

metrics: `isolatedCount`, `reprocessPendingCount`, `reprocessSucceededCount`, `reprocessFailedCount`, `retryingCount`

재처리는 `ISOLATED` 상태만 가능하다. 성공해도 실패 기록은 삭제하지 않는다.  
재처리 실패 시 `400 INVALID_REQUEST`와 함께 실패 기록이 남는다.

`/actuator/info`는 `failedConsumerEvents` 지표를 포함한다. health 상세는 인증된 경우에만 보여 준다.

## 11. 공통 오류 코드

| HTTP | code |
| --- | --- |
| 400 | `INVALID_REQUEST`, `SEAT_LIMIT_EXCEEDED`, `GAME_TEAMS_MUST_DIFFER`, `HOME_STADIUM_MISMATCH`, `GAME_START_NOT_FUTURE`, `CARD_EXPIRED` |
| 401 | `UNAUTHORIZED`, `INVALID_CREDENTIALS`, `INVALID_TOKEN` |
| 403 | `FORBIDDEN` |
| 404 | `NOT_FOUND` |
| 405 | `METHOD_NOT_ALLOWED` |
| 409 | `DUPLICATE_EMAIL`, `DUPLICATE_TEAM`, `DUPLICATE_STADIUM`, `DUPLICATE_SECTION`, `HOME_STADIUM_CHANGE_BLOCKED`, `GAME_REGISTRATION_CLOSED`, `DUPLICATE_GAME`, `HOLD_WINDOW_CLOSED`, `SEAT_NOT_ON_SALE`, `SEAT_NOT_AVAILABLE`, `ACTIVE_HOLD_EXISTS`, `CONFIRMED_RESERVATION_EXISTS`, `HOLD_EXPIRED`, `RESERVATION_NOT_PAYABLE`, `IDEMPOTENCY_KEY_MISMATCH`, `IDEMPOTENCY_IN_PROGRESS`, `RESERVATION_NOT_CANCELLABLE`, `CANCELLATION_CLOSED`, `PAYMENT_NOT_SUCCEEDED` |
| 500 | `INTERNAL_ERROR` |

없는 경로는 `404 NOT_FOUND`, 허용되지 않은 메서드는 `405 METHOD_NOT_ALLOWED`다.
