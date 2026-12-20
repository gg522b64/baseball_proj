# Baseball Ticket Reservation System

KBO 야구 티켓 예매 백엔드 포트폴리오 프로젝트입니다.

모듈러 모놀리스 Spring Boot 애플리케이션을 중심으로, 좌석 선점·결제 멱등성·Transactional Outbox·Kafka 비동기 처리 등
동시성과 데이터 정합성 역량을 코드와 테스트로 증명하는 것을 목표로 합니다.

## Tech Stack (Phase 1 확정)

| 구분 | 버전 | 근거 |
| --- | --- | --- |
| Java | 21.0.11 | 로컬 JDK 확인, LTS |
| Spring Boot | 4.2.0 | Maven Central / start.spring.io 기본값, OSS 지원 ~2027-12-31 |
| Gradle | 8.14.3 | Spring Boot 4.2 요구사항(8.14+) 충족 |
| PostgreSQL | 16.11 | Docker Hub 태그 확인 |
| Redis | 7.4.6 | Docker Hub 태그 확인 |
| Apache Kafka | 4.1.1 (`apache/kafka`) | Boot BOM Kafka 클라이언트 4.4.x와 로컬 단일 노드용 |
| Flyway | 12.11.0 | Spring Boot 4.2.0 BOM |
| Testcontainers | 2.0.5 | Spring Boot 4.2.0 BOM |
| JUnit | 6.1.x | Spring Boot 4.2.0 BOM |

## Module Layout

```
com.baseball.ticket
├── auth / user / team / stadium / game / seat
├── reservation / payment / refund / notification / outbox
├── common        # 예외, 보안 등 공통
└── infrastructure # 필요 시 외부 어댑터
```

핵심 예매 시스템은 단일 Spring Boot 앱이며, MCP 서버는 Phase 6에서 별도 실행 단위로 추가합니다.

## Prerequisites

- JDK 21+
- Docker / Docker Compose (로컬 인프라 및 Testcontainers IT)

Docker Desktop(또는 Docker Engine)이 실행 중이어야 Compose 인프라와 `TicketApplicationIT`가 동작합니다.

## Quick Start

```bash
# 1) 인프라
docker compose up -d

# 2) 애플리케이션
./gradlew bootRun

# 3) Health
curl http://localhost:8080/actuator/health
```

## Tests

```bash
./gradlew test
```

- `BusinessExceptionTest`(2건), `GlobalExceptionHandlerTest`(6건), `JwtTokenProviderTest`(5건), `GameRegistrationServiceTest`(5건), `GameTimePolicyTest`(3건), `CardExpiryPolicyTest`(1건), `IdempotencyExpiryTest`(1건), `PaymentRandomTest`(1건), `OutboxRetryPolicyTest`(1건), `OutboxEventEnvelopeTest`(2건), `KafkaEventEnvelopeTest`(2건), `KafkaConsumerErrorClassifierTest`(2건), `NotificationQueryServiceTest`(1건): Docker 불필요
- `TicketApplicationIT`(2건): Docker 필요 (`@Testcontainers(disabledWithoutDocker = true)`)
- `SchemaConstraintsIT`(11건): Docker 필요. 실제 PostgreSQL 16.11에서 Flyway V1~V6를 적용하고 DB 제약(PK/FK/복합 FK/UNIQUE/부분 UNIQUE/CHECK)을 검증
- `JpaEntityRepositoryIT`(3건): Docker 필요. `ddl-auto=validate` 매핑 검증, 시드 데이터(구단·경기장·가상 좌석 90,000석) 검증, 복합 키·JSONB·UUID·잠금 조회 검증
- `AuthIntegrationIT`(4건), `TeamStadiumSectionIT`(7건), `SeatBulkRegistrationIT`(19건), `GameRegistrationIT`(8건), `PublicGameQueryIT`(5건), `SeatHoldIT`(12건), `TestCardIT`(4건), `PaymentIT`(13건), `CancellationIT`(15건), `OutboxPublisherIT`(10건), `OutboxKafkaUnavailableIT`(1건), `KafkaConsumerIT`(14건), `KafkaConsumerFailureIT`(2건), `KafkaConsumerIsolationIT`(8건): Docker 필요

Docker가 없으면 Testcontainers 기반 테스트는 skip됩니다. 실행 여부는 Gradle 결과의 `skipped` 건수로 확인하세요.

현재 전체 테스트: **170건** (실패 0 / 오류 0 / skipped 0, Docker 실행 환경 기준).

## Database

Flyway 마이그레이션은 `src/main/resources/db/migration`에 있으며, 적용된 파일은 수정하지 않고 새 버전으로만 추가합니다.

| 버전 | 파일 | 내용 |
| --- | --- | --- |
| V1 | `V1__baseline.sql` | 베이스라인 (placeholder, 수정 금지) |
| V2 | `V2__create_core_schema.sql` | 핵심 도메인 16개 테이블, PK/FK/복합 FK/UNIQUE/CHECK |
| V3 | `V3__create_indexes.sql` | 부분 UNIQUE 인덱스(활성 예약 중복 차단) 및 조회·만료 인덱스 |
| V4 | `V4__seed_kbo_teams_and_stadiums.sql` | KBO 구단 10개, 경기장 9개, 홈경기장 매핑 (잠실 공유: LG·두산) |
| V5 | `V5__seed_virtual_seats.sql` | BO-02 확정 가상 좌석: 경기장당 구역 10 × 행 20 × 좌석 50 = 10,000석, 총 90,000석 |
| V6 | `V6__create_failed_consumer_events.sql` | Consumer 실패 이벤트 격리 테이블. `UNIQUE(topic, partition_id, record_offset)` |

- 경기(`games`)와 경기별 좌석(`game_seats`)은 시드에서 자동 생성하지 않습니다. 경기 등록 시 생성은 Phase 3 업무 로직 대상입니다.
- JPA Entity와 Repository는 `ddl-auto=validate`로 스키마와 일치함을 검증합니다.
- 설계 근거와 미확정 항목: `docs/erd.md`, `docs/decisions.md`, 업무 정책 기준: `docs/requirements.md`

## Configuration Profiles

- `local` (기본): `localhost`의 PostgreSQL / Redis / Kafka
- 통합 테스트: Testcontainers로 동적 프로퍼티 주입

## Phase Status

- [x] Phase 1 — 프로젝트 초기 생성 (단위 테스트 8건 + Testcontainers IT 2건 + Compose 인프라·Flyway·Health 검증 완료. 상세: `docs/phase1-bootstrap.md`)
- [x] Phase 2 — ERD / DB (Flyway V2~V5 PostgreSQL 16.11 적용 검증, JPA Entity 16개·Repository, 구단·경기장·가상 좌석 90,000석 시드, 통합 테스트 24건 통과. 상세: `docs/phase2-db-schema.md`, `docs/erd.md`)
- [x] Phase 3 — 인증·구단·경기·좌석 (3-1~3-5 완료)
- [x] Phase 4 — 예매·결제 (4-1 선점·만료, 4-2 카드·Mock 결제, 4-3 취소·환불 요청 생성)
- [x] Phase 5 — Outbox / Kafka / 환불 / 알림 (5-1 Publisher, 5-2 Consumer·환불 COMPLETED·Mock 알림, 5-3 실패 이벤트 PostgreSQL 격리·재처리)
- [ ] Phase 6 — 부하 테스트 / MCP / 문서화 (6-1 k6 Baseline 측정 완료. 상세: `docs/phase6-1-baseline.md`, 실행: `loadtest/README.md`)

자세한 진행 메모는 `docs/`를 참고합니다.
