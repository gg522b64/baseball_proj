# 테스트

이 문서는 실제 테스트 코드와 실행 방법을 기준으로 한다.  
현재 전체 회귀 결과는 **180건 통과, 실패 0, skipped 0**이다. Docker가 실행 중인 환경 기준이다.

Docker가 없으면 `@Testcontainers(disabledWithoutDocker = true)` 테스트는 skip된다.  
skip이 있으면 통합 테스트를 검증한 것으로 보지 않는다.

## 1. 테스트 구성

| 구분 | 클래스 수 | 건수 | Docker |
| --- | --- | --- | --- |
| JUnit 단위 테스트 | 13 | 32 | 불필요 |
| Testcontainers 통합 테스트 | 18 | 148 | 필요 |
| 합계 | 31 | 180 | |

단위 테스트는 Spring 컨텍스트 없이 정책·봉투·예외 매핑을 검증한다.  
통합 테스트는 실제 PostgreSQL 16.11, 필요 시 Kafka 4.1.1, Redis 7.4.6 컨테이너를 사용한다.

공통 Testcontainers 설정 `IntegrationTestContainers`는 기본적으로 `app.kafka.consumer-enabled=false`를 넣는다.  
Consumer 검증이 필요한 `KafkaConsumerIT`, `KafkaConsumerFailureIT`, `KafkaConsumerIsolationIT`만 Consumer를 켠다.

Outbox·Kafka 통합 테스트는 `app.outbox.scheduler-enabled=false`로 두고, 테스트가 Publisher를 직접 호출한다.

## 2. JUnit 단위 테스트

| 클래스 | 건수 | 검증 내용 |
| --- | --- | --- |
| `BusinessExceptionTest` | 2 | 기본·사용자 메시지 |
| `GlobalExceptionHandlerTest` | 6 | 업무 오류, 404, 405, JSON 오류, 검증 실패, 500 |
| `JwtTokenProviderTest` | 5 | 발급·검증, 만료, 다른 시크릿, 형식 오류, 짧은 시크릿 |
| `GameRegistrationServiceTest` | 5 | 판매 시작 KST 계산, 등록 마감 경계 |
| `GameTimePolicyTest` | 3 | 선점 가능 구간, 만료 시각 경계, 취소 마감 경계 |
| `CardExpiryPolicyTest` | 1 | 유효기간 당일 KST 종료까지 유효 |
| `IdempotencyExpiryTest` | 1 | 완료일 다음 날 00:00 KST 만료 |
| `PaymentRandomTest` | 1 | 실패율 0%·100% |
| `OutboxRetryPolicyTest` | 1 | 지수 백오프와 상한 |
| `OutboxEventEnvelopeTest` | 2 | 카드·인증 필드 미포함, JSONB 공백 정리 |
| `KafkaEventEnvelopeTest` | 2 | 지원 봉투 파싱, 미지원 버전 거부 |
| `KafkaConsumerErrorClassifierTest` | 2 | 격리 후보와 재시도 대상 분류 |
| `NotificationQueryServiceTest` | 1 | page size 정규화 |

## 3. Testcontainers 통합 테스트

| 클래스 | 건수 | 검증 내용 |
| --- | --- | --- |
| `TicketApplicationIT` | 2 | 컨텍스트 기동, health |
| `SchemaConstraintsIT` | 11 | Flyway V1~V6, PK/FK/UNIQUE/부분 UNIQUE/CHECK |
| `JpaEntityRepositoryIT` | 3 | `ddl-auto=validate`, 시드 90,000석, 잠금 조회 |
| `AuthIntegrationIT` | 4 | 가입·로그인, JWT, USER/ADMIN, ADMIN 시드 |
| `TeamStadiumSectionIT` | 7 | 구단·경기장·구역, 홈구장 공유와 변경 제한 |
| `SeatBulkRegistrationIT` | 19 | 100석 한도, 부분 성공, 판매 시작 전 보충 |
| `GameRegistrationIT` | 8 | 경기 등록, `game_seats` 생성, 홈구장 변경 경합 |
| `PublicGameQueryIT` | 5 | 공개 조회, 개인정보 미포함, `reservable` |
| `SeatHoldIT` | 12 | 선점, 만료, 동시성, 롤백 |
| `TestCardIT` | 4 | 마지막 4자리 저장, 만료 거부, 본인 카드만 조회 |
| `PaymentIT` | 13 | Mock 결제, 멱등 키, 만료·Scheduler 경합 |
| `CancellationIT` | 15 | 취소, 즉시 좌석 반환, 멱등 키, 동시 취소 |
| `ReservationQueryIT` | 10 | 본인 예약 목록·상세, 소유권 404, 상태별 결제·환불·취소 가능 여부, 조회 시 Lazy 만료 없음 |
| `OutboxPublisherIT` | 10 | 발행, 재시도, 중복 발행, Kafka pause |
| `OutboxKafkaUnavailableIT` | 1 | Kafka 불가 시 결제·취소 커밋 |
| `KafkaConsumerIT` | 14 | 알림, 환불 완료, 중복 소비, pause 복구 |
| `KafkaConsumerFailureIT` | 2 | 영구 실패 격리, 일시 실패 재시도 |
| `KafkaConsumerIsolationIT` | 8 | 격리 커밋, 재처리, 권한, 데이터 불일치 |

통합 테스트는 각 테스트 전에 필요한 업무 데이터를 만들고, 컨테이너 DB에 Flyway를 적용한다.  
로컬 개발 DB `ticket`을 통합 테스트가 사용하지 않는다.

## 4. 동시성 테스트

정합성의 기준은 k6가 아니라 CountDownLatch로 시작을 맞춘 통합 테스트다.

- `SeatHoldIT.allowsOnlyOneWinnerAmongOneHundredConcurrentHolds`: 100요청 중 성공 1, 충돌 99
- `SeatHoldIT.allowsOnlyOneHoldWhenSameUserRequestsTwoSeatsConcurrently`
- `SeatHoldIT.lazyExpiryAndSchedulerCanRunTogether`
- `PaymentIT.concurrentSameKeyReturnsSinglePaymentResult`
- `PaymentIT.paymentAndSchedulerRaceLeavesSingleValidTransition`
- `CancellationIT.concurrentCancellationsCreateSingleRefund`
- `CancellationIT.paymentAndCancellationRaceKeepsConsistentState`
- `GameRegistrationIT.serializesHomeStadiumChangeAgainstGameRegistration`
- `GameRegistrationIT.serializesConcurrentDuplicateGameRegistration`
- `SeatBulkRegistrationIT.serializesConcurrentRegistrationOfTheSameNewSeat`
- `KafkaConsumerIT.concurrentConsumersCreateOneNotification`
- `OutboxPublisherIT.concurrentPublishersDoNotLoseTheEvent`

자세한 잠금 설명은 `docs/concurrency.md`를 본다.

## 5. Kafka 장애 및 재처리 테스트

- Kafka pause 중 결제 커밋, 복구 후 발행: `OutboxPublisherIT`
- Kafka 컨테이너 중지 상태에서 결제·취소 커밋: `OutboxKafkaUnavailableIT`
- Kafka 발행 성공 후 `PUBLISHED` 갱신 실패 시 재발행: `OutboxPublisherIT.republishesWhenKafkaSucceededButPublishedUpdateFailed`
- 중복 이벤트 1회 처리: `KafkaConsumerIT`
- 업무 실패 시 `consumed_events` 롤백: `KafkaConsumerIT.rollsBackConsumedEventWhenBusinessWriteFails`
- Kafka pause 중 환불 `REQUESTED` 유지 후 복구: `KafkaConsumerIT`
- 영구 실패 격리 후 같은 파티션 후속 메시지 처리: `KafkaConsumerFailureIT`
- 격리 커밋 실패 시 오프셋 미승인: `KafkaConsumerIsolationIT`
- 관리자 재처리와 USER 차단: `KafkaConsumerIsolationIT`

이 테스트들은 Exactly-once를 검증하지 않는다. 중복 전달 후 업무 효과가 한 번만 남는지를 본다.

## 6. k6 부하 테스트

부하 테스트는 개발 DB와 분리된 `ticket_load`에서만 수행한다.

| 파일 | 시나리오 |
| --- | --- |
| `loadtest/k6/a-hold-contention.js` | 동일 좌석 100명 선점 |
| `loadtest/k6/b-hold-distinct.js` | 서로 다른 좌석 100명 선점 |
| `loadtest/k6/c-seat-query.js` | 전체 10,000석 / 구역 1,000석 조회 |
| `loadtest/k6/d-payment-idempotency.js` | 동일 예약·동일 멱등 키 동시 결제 |
| `loadtest/k6/e-prepare-payments.js` | Kafka 측정용 다수 선점·결제 |

측정 기록:

- Phase 6-1 Baseline: `docs/phase6-1-baseline.md`
- Phase 6-2 좌석 조회 개선: `docs/phase6-2-seat-query.md`
- 포트폴리오 요약: `docs/performance.md`

k6는 처리량·지연·비즈니스 충돌을 본다. 동일 좌석 100명 동시 선점의 승자 1명 보장은 `SeatHoldIT`를 기준으로 한다.

## 7. 테스트 실행 명령어

Windows:

```powershell
.\gradlew.bat test
```

캐시를 무시하고 다시 실행:

```powershell
.\gradlew.bat cleanTest test
```

특정 클래스:

```powershell
.\gradlew.bat test --tests com.baseball.ticket.reservation.SeatHoldIT
```

부하 인프라와 앱:

```powershell
docker compose -p ticket-load -f docker-compose.load.yml up -d
$env:SPRING_PROFILES_ACTIVE = "load"
.\gradlew.bat bootRun
```

Baseline 스크립트:

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File loadtest\scripts\run-baseline.ps1
```

부하 앱은 port 8081, DB `localhost:5433/ticket_load`를 사용한다.  
개발 앱 8080, 개발 DB 5432와 섞지 않는다.

## 8. 테스트 DB 준비 및 초기화

### 통합 테스트

1. Docker Engine을 실행한다.
2. `.\gradlew.bat test`가 Testcontainers로 PostgreSQL을 띄운다.
3. 애플리케이션 통합 테스트는 Flyway `V1`~`V6`를 적용한다.
4. `SchemaConstraintsIT`는 Spring 없이 Flyway를 직접 적용한 뒤, 매 테스트 전에 도메인 테이블을 `TRUNCATE`한다.
5. 컨테이너는 테스트 JVM 종료 시 정리된다. 개발 DB를 비우지 않는다.

시드 `V4`·`V5`는 통합 테스트 DB에도 적용된다.  
`JpaEntityRepositoryIT`가 구단 10, 경기장 9, 가상 좌석 90,000석을 확인한다.

### 부하 테스트 DB

1. `docker compose -p ticket-load -f docker-compose.load.yml up -d`
2. 부하 앱 기동 시 Flyway가 `ticket_load`에 적용된다.
3. `loadtest/sql/fixture-onsale-game.sql`로 판매 중 경기를 넣는다.
4. 업무 데이터만 초기화할 때는 `loadtest/sql/reset-business.sql`을 사용한다.

```powershell
Get-Content loadtest\sql\reset-business.sql | docker exec -i ticket-load-postgres psql -U ticket -d ticket_load
```

이 SQL은 예약·결제·환불·Outbox·알림·멱등 키·실패 이벤트를 지우고 `game_seats.status`를 `AVAILABLE`로 되돌린다.  
시드, 테스트 사용자, 카드, Fixture 경기는 유지한다.  
**개발 DB `ticket`에는 실행하지 않는다.**

Phase 6-2부터 부하 PostgreSQL에만 `pg_stat_statements`를 켠다.

## 9. 현재 통과 결과와 검증 한계

통과 결과:

- Phase 6-2 회귀: `.\gradlew.bat cleanTest test` → 30 suites, 170 tests, failures 0, errors 0, skipped 0
- `PublicGameQueryIT` 5건 통과
- 문서화 시점 재실행: `.\gradlew.bat cleanTest test` → 30 suites, 170 tests, failures 0, errors 0, skipped 0
- 예약 조회 API 추가 후: `.\gradlew.bat cleanTest test` → 31 suites, 180 tests, failures 0, errors 0, skipped 0
- `ReservationQueryIT` 10건 통과

검증한 것:

- 스키마 제약, 인증·권한, 경기 등록, 선점 경쟁, Mock 결제·취소 멱등성, 본인 예약 조회
- Outbox 재시도, at-least-once 중복 소비, 실패 이벤트 격리·재처리
- 로컬 k6 Baseline과 좌석 조회 개선 전후

검증하지 못한 것:

- Docker 없는 환경의 통합 테스트. skip이면 미검증이다
- 다중 애플리케이션 인스턴스
- Kafka 다중 브로커, 리밸런스, 디스크 장애
- 실제 PG, 실제 알림 발송
- MCP 서버. 구현되어 있지 않다
- 개선 전 좌석 조회 60초 측정
- 환불 완료까지의 k6 지연
- 운영 트래픽, 장시간 soak, 목표 RPS 합의

예약 조회 API 추가 시 기존 선점·결제·취소 로직과 Flyway V1~V6는 변경하지 않았다.
