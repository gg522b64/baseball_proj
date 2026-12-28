# 메시징: Outbox, Kafka, 멱등 소비

이 문서는 결제·취소 이후의 비동기 처리를 설명한다.  
전달 보장은 **at-least-once**다. Kafka Exactly-once를 구현했다고 보지 않는다.

Producer의 `enable.idempotence=true`는 같은 Producer 세션의 재시도 중복을 줄이는 설정이다.  
Consumer가 같은 이벤트를 두 번 받을 수 있다는 전제는 그대로 유지한다.

## 1. Transactional Outbox를 선택한 이유

결제 성공과 “알림을 보내라”는 기록이 서로 다른 저장소에 있으면 다음이 생긴다.

- DB는 커밋됐는데 Kafka 발행이 실패하면 알림이 빠진다.
- Kafka는 발행됐는데 DB가 롤백되면 없는 예매의 알림이 나간다.

이 프로젝트는 결제·취소 트랜잭션 안에서 `outbox_events`에 `PENDING` 행을 함께 저장한다.

- 결제 성공: `RESERVATION_CONFIRMED`
- 취소 성공: `REFUND_REQUESTED`

API는 Kafka 응답을 기다리지 않는다.  
Kafka가 내려가 있어도 결제·취소 커밋은 유지되고, Outbox는 `PENDING`으로 남는다.  
`OutboxKafkaUnavailableIT.paymentAndCancelCommitWhenKafkaIsUnavailableAndRefundStaysRequested`가 이를 확인한다.

Outbox 행의 UNIQUE는 `(event_type, aggregate_type, aggregate_id)`다.  
현재는 예약당 이벤트 타입별 1건만 만든다.

트레이드오프:

- 발행은 최대 2초 주기 Scheduler와 재시도 지연만큼 늦어질 수 있다.
- Publisher는 이벤트 1건마다 Kafka ack를 기다린 뒤 `PUBLISHED`로 바꾼다. 처리량은 단순하지만, 한 행 잠금 시간은 별도로 측정하지 않았다.

## 2. Kafka 발행 성공과 DB 커밋 실패

Publisher는 `OutboxPublisherService.publishOne()`에서 다음 순서로 동작한다.

1. `PENDING`이고 `next_attempt_at <= clock_timestamp()`인 행 1건을 `FOR UPDATE SKIP LOCKED`로 잡는다.
2. Kafka로 보내고 `send().get(timeout)`으로 ack를 확인한다.
3. 그 다음에야 `PUBLISHED`와 `published_at`을 저장한다.

Kafka 발행이 성공한 뒤 `PUBLISHED` 갱신 전에 트랜잭션이 실패하면, 행 잠금이 풀리고 이벤트는 `PENDING`으로 남는다.  
다음 주기에 같은 `eventId`가 다시 발행된다.

`OutboxPublisherIT.republishesWhenKafkaSucceededButPublishedUpdateFailed`는 이 경우 Kafka에 같은 이벤트가 2건 남는 것을 확인한다.  
중복 발행을 없애는 대신, Consumer가 중복을 무시하도록 설계했다.

발행 실패, timeout, ack 이후 DB 갱신 실패는 모두 재시도 대상이다.  
재시도 간격은 1초부터 두 배씩 늘고 최대 60초다.  
한 이벤트의 실패가 다른 `PENDING` 이벤트 발행을 막지 않는 것은 `OutboxPublisherIT.failedEventDoesNotBlockAnotherPendingEvent`에서 확인했다.

여러 Publisher가 있어도 `SKIP LOCKED` 때문에 같은 행을 동시에 처리하지 않는다.

## 3. At-least-once와 중복 이벤트

중복이 생기는 경로:

- Kafka 발행 성공 후 Outbox `PUBLISHED` 갱신 실패
- Consumer가 DB 커밋 후 오프셋 승인 전에 종료
- Consumer 재시작 후 같은 오프셋 재전달
- 관리자 재처리

따라서 Consumer는 “한 번만 온다”고 가정하지 않는다.  
업무 효과는 한 번만 남아야 한다.

- 예매 확정 알림: 같은 `eventId`로 알림 1건
- 환불: `REQUESTED`에서 `COMPLETED`로 한 번만 전이

## 4. `consumed_events`를 이용한 멱등 처리

Consumer는 업무 처리 전에 다음을 실행한다.

```sql
INSERT INTO consumed_events (consumer_name, event_id, processed_at)
VALUES (?, ?, ?)
ON CONFLICT (consumer_name, event_id) DO NOTHING
```

삽입된 행이 1이면 이번 Consumer가 처음 처리하는 이벤트다.  
0이면 이미 처리된 이벤트이므로 업무를 반복하지 않고 성공으로 끝낸다.

`consumed_events` PK는 `(consumer_name, event_id)`다.  
Outbox FK는 두지 않는다. 외부에서 들어온 `eventId`도 기록할 수 있게 하기 위해서다.

업무 처리와 `consumed_events` 기록은 한 PostgreSQL 트랜잭션이다.  
알림 저장이 실패하면 소비 기록도 롤백되고, 재전달 때 다시 처리한다.  
`KafkaConsumerIT.rollsBackConsumedEventWhenBusinessWriteFails`가 이를 확인한다.

추가 방어:

- `notifications UNIQUE(event_id)`
- 환불 상태가 이미 `COMPLETED`이면 다시 완료하지 않음

`KafkaConsumerIT.concurrentConsumersCreateOneNotification`은 같은 봉투를 두 스레드가 동시에 처리해도 알림이 1건임을 확인한다.

## 5. Kafka 오프셋 acknowledgment 순서

Consumer 설정:

- `enable-auto-commit: false`
- Listener `ackMode = MANUAL_IMMEDIATE`
- 실패 시 `DefaultErrorHandler`가 오프셋을 성공 처리하지 않고 1초 간격으로 재시도

정상 처리 순서:

1. 메시지를 받는다.
2. 이미 격리된 `(topic, partition, offset)`이면 업무를 건너뛴다.
3. Consumer 업무 트랜잭션을 커밋한다.
4. 그 다음에 `acknowledgment.acknowledge()` 한다.

업무 커밋 전에 프로세스가 죽으면 오프셋이 승인되지 않아 같은 메시지가 다시 온다.  
이미 커밋된 이벤트는 `consumed_events` 때문에 업무가 반복되지 않는다.

격리 경로도 같다. 실패 기록 커밋이 끝나기 전에는 오프셋을 승인하지 않는다.  
`KafkaConsumerIsolationIT.isolationCommitFailureKeepsRedeliveryAndDoesNotAck`가 격리 커밋 실패 시 재전달을 확인한다.

## 6. 예매 확정 알림

`ReservationConfirmedConsumerService`는 `RESERVATION_CONFIRMED`만 처리한다.

검증:

- Envelope 버전·타입·aggregate
- `reservationId`와 `aggregateId` 일치
- 예약 존재, 소유자 일치
- 예약 상태가 `CONFIRMED` 또는 `CANCELLED`

결제가 커밋된 뒤 사용자가 바로 취소하면, 알림 Consumer가 늦게 도착할 수 있다.  
그래서 `CANCELLED`도 허용한다. 좌석·결제 상태를 Consumer가 다시 바꾸지는 않는다.

성공 시 사용자에게 Mock 알림을 저장한다.  
예: `예매가 확정되었습니다. 예약번호 {reservationId}`

실제 이메일·SMS는 보내지 않는다.  
조회는 인증 사용자 `GET /api/v1/notifications`이며 본인 알림만 반환한다.

메시지에는 카드번호, JWT, 비밀번호를 넣지 않는다.

## 7. 비동기 Mock 환불 완료

취소 트랜잭션은 환불을 `REQUESTED`로 만들고 좌석을 즉시 반환한다.  
환불 완료는 `RefundRequestedConsumerService`가 수행한다.

검증:

- 환불 행 `FOR UPDATE`
- payload의 `reservationId`, `paymentId`, `refundId`, `amount`가 DB와 일치
- 결제가 `SUCCEEDED`

`REQUESTED`이면 `COMPLETED`와 `completed_at`을 DB 시각으로 기록한다.  
이미 `COMPLETED`이면 다시 완료하지 않는다.  
Consumer는 좌석을 다시 바꾸지 않는다. 좌석 반환은 취소 시점에 끝났다.

이 환불은 외부 PG 취소가 아니다. 애플리케이션 DB의 Mock 상태 전이다.

Kafka pause 동안 환불이 `REQUESTED`로 남고, 복구 후 `COMPLETED`가 되는 것은  
`KafkaConsumerIT.keepsRefundRequestedWhileKafkaPausedThenCompletesAfterRecovery`에서 확인했다.

## 8. 영구 실패 메시지의 파티션 차단

Consumer가 잘못된 메시지를 계속 재시도하면, 같은 파티션의 이후 오프셋을 읽지 못한다.  
현재 메시지 Key는 `reservationId`이므로, 한 예약의 실패가 같은 파티션에 있는 다른 예약 이벤트까지 막을 수 있다.

Dead Letter Topic은 두지 않았다.  
대신 확인된 형식 오류만 제한 횟수만큼 재시도한 뒤 PostgreSQL에 격리하고, 오프셋을 승인해 파티션을 진행시킨다.

오류 분류:

- **격리 후보:** 잘못된 Envelope, 지원하지 않는 버전·타입·aggregate, 복구 불가능한 payload 형식 오류
- **재시도 유지:** DB 장애, 트랜잭션 충돌, 데이터 불일치, 알 수 없는 예외

데이터 불일치를 자동 격리하지 않는 이유는, 일시적으로 아직 커밋되지 않은 상태를 영구 실패로 오인하지 않기 위해서다.  
`KafkaConsumerIsolationIT.dataMismatchIsNotIsolatedAutomatically`가 이를 확인한다.

격리 재시도 한도는 `app.kafka.isolation-retry-limit` 기본 3이다.  
첫 실패의 `attempt_count`는 1이고, 한도에 도달하면 `ISOLATED`로 바꾼다.

## 9. PostgreSQL 실패 이벤트 격리

격리 테이블은 Flyway `V6__create_failed_consumer_events.sql`의 `failed_consumer_events`다.  
원본 식별은 `UNIQUE(topic, partition_id, record_offset)`이다.

상태:

- `RETRYING`: 격리 후보로 기록됐지만 아직 한도 전
- `ISOLATED`: 파티션을 진행시키기 위해 격리 완료

격리 기록은 `consumed_events`의 업무 완료와 구분한다.  
격리된 메시지는 알림·환불 완료를 만들지 않는다.

재전달 시 이미 `ISOLATED`인 원본은 업무를 다시 실행하지 않고 건너뛴다.  
같은 원본의 실패 행은 하나만 유지한다.

`KafkaConsumerFailureIT.permanentFailureIsIsolatedAndLaterMessageOnSamePartitionIsProcessed`는  
같은 파티션의 독성 메시지 다음에 온 정상 예매 확정 이벤트가 처리되고, 해당 파티션 lag가 0이 되는 것을 확인한다.

## 10. 관리자 재처리

재처리는 ADMIN만 호출한다.

- `GET /api/v1/admin/failed-events`
- `GET /api/v1/admin/failed-events/{id}`
- `PUT /api/v1/admin/failed-events/{id}/payload`
- `POST /api/v1/admin/failed-events/{id}/reprocess`
- `GET /api/v1/admin/failed-events/metrics`
- `GET /api/v1/admin/kafka/consumer-lag`

재처리는 저장된 payload를 기존 Consumer 업무 로직에 다시 넣는다.  
`consumed_events` 멱등성이 그대로 적용되므로, 이미 처리된 이벤트를 재처리해도 알림·환불이 중복되지 않는다.

성공해도 실패 기록은 삭제하지 않는다.  
`reprocess_status`로 `NONE` / `SUCCEEDED` / `FAILED`를 구분한다.  
재처리 트랜잭션이 실패하면 업무 변경은 롤백되고, 실패 상태만 별도 트랜잭션으로 남긴다.

이미 재처리에 성공한 이벤트의 payload는 바꾸지 않는다.  
일반 USER는 재처리 API에 접근할 수 없다.

운영 확인용으로 `/actuator/info`에 `failedConsumerEvents` 지표를 넣는다. 별도 모니터링 서비스는 없다.

## 11. 실제 테스트 결과

관련 통합 테스트와 확인 내용:

| 테스트 | 결과 |
| --- | --- |
| `OutboxPublisherIT` 10건 | 발행·재시도·중복 발행·동시 Publisher·Kafka pause 중 결제 커밋 |
| `OutboxKafkaUnavailableIT` 1건 | Kafka 불가 시 결제·취소 커밋, 환불 `REQUESTED` 유지 |
| `KafkaConsumerIT` 14건 | 알림 생성, 환불 완료, 중복 소비, 재전달, 동시 소비, pause 복구 |
| `KafkaConsumerFailureIT` 2건 | 영구 실패 격리 후 같은 파티션 후속 처리, 일시 실패 재시도 |
| `KafkaConsumerIsolationIT` 8건 | 격리 커밋 실패, 재전달 중복 방지, 재처리, 권한, 데이터 불일치 미격리 |

Phase 6-1 k6 시나리오 E:

- 50건 결제 후 Outbox `PUBLISHED` 50, 알림 50, `consumed_events` 50, `PENDING` 0
- 결제 시작부터 Outbox 0·알림 50까지 5,838 ms
- Kafka pause 중 `PENDING` 20, unpause 후 2,256 ms 만에 Outbox 0·알림 20

이 수치는 로컬 부하 환경의 한 번 측정이다. 운영 지연을 의미하지 않는다.

## 12. 검증하지 못한 장애 시나리오

구현과 테스트로 확인하지 않은 항목:

- Kafka Exactly-once 트랜잭션 소비
- Consumer Group 리밸런스 중 중복·유실
- 브로커 디스크 장애, ISR 부족, 다중 브로커
- 네트워크 파티션에서 Producer ack와 Consumer 재전달이 동시에 꼬이는 경우
- 다중 애플리케이션 인스턴스의 Publisher·Consumer 경합
- Outbox Publisher가 한 행 잠금을 유지하는 시간
- 환불 완료까지의 k6 지연. Phase 6-1 E는 예매 확정 알림만 측정했다
- 한 Aggregate에 이후 이벤트 타입이 추가됐을 때의 격리 후 재처리 순서
- 실제 외부 알림 채널, 실제 PG 환불 API

현재 보장은 단일 앱, 단일 브로커, Testcontainers 및 로컬 Compose에서 확인한 at-least-once + DB 멱등 처리다.
