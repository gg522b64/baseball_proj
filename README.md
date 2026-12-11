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

- `BusinessExceptionTest`, `GlobalExceptionHandlerTest`: Docker 불필요
- `TicketApplicationIT`: Docker 필요 (`@Testcontainers(disabledWithoutDocker = true)`). Docker가 없으면 skip됨 — 실행 여부는 Gradle 결과의 `skipped` 건수로 확인

## Configuration Profiles

- `local` (기본): `localhost`의 PostgreSQL / Redis / Kafka
- 통합 테스트: Testcontainers로 동적 프로퍼티 주입

## Phase Status

- [x] Phase 1 — 프로젝트 초기 생성 (단위 테스트 8건 + Testcontainers IT 2건 + Compose 인프라·Flyway·Health 검증 완료. 상세: `docs/phase1-bootstrap.md`)
- [ ] Phase 2 — ERD / DB
- [ ] Phase 3 — 인증·구단·경기·좌석
- [ ] Phase 4 — 예매·결제
- [ ] Phase 5 — Outbox / Kafka / 환불 / 알림
- [ ] Phase 6 — 부하 테스트 / MCP / 문서화

자세한 진행 메모는 `docs/`를 참고합니다.
