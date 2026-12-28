# 별별 티켓

KBO 야구 티켓 예매 포트폴리오입니다.  
Spring Boot 모듈러 모놀리스 백엔드와 React 시연 화면으로, 좌석 선점 경쟁·결제 멱등성·Transactional Outbox·Kafka 비동기 처리를 PostgreSQL 트랜잭션으로 다룹니다.

결제는 외부 PG가 아니라 애플리케이션 내부 Mock 처리입니다. 실제 운영 서비스가 아닙니다.

## 화면

시연 화면 이름은 **별별 티켓**입니다. 예매 순서는 홈/경기 목록 → 구장 배치도 → 구역 좌석 선택 → Mock 결제 → 완료입니다.

| 홈 | 구장 배치도 |
| --- | --- |
| ![홈](docs/screenshots/01-home.png) | ![구장 배치도](docs/screenshots/05-stadium-map.png) |

| 구역 좌석 | 결제 |
| --- | --- |
| ![구역 좌석](docs/screenshots/06-seat-grid.png) | ![결제](docs/screenshots/13-payment.png) |

| 예매 완료 | 내 예매 |
| --- | --- |
| ![예매 완료](docs/screenshots/10-complete.png) | ![내 예매](docs/screenshots/08-my-reservations.png) |

나머지 화면: `docs/screenshots/`

## 주요 기능

- JWT 회원가입·로그인, `USER` / `ADMIN` 권한
- 공개 경기·좌석 조회, 구장 배치도에서 구역 선택 후 좌석 1석 선점
- 선점 유지 5분, Lazy 만료, 30초 Scheduler
- 테스트 카드 등록, Mock 결제, 예매 취소·환불 요청
- Transactional Outbox, Kafka 발행·소비, Mock 알림, Mock 환불 완료
- 영구 실패 메시지의 PostgreSQL 격리와 관리자 재처리
- Testcontainers 통합 테스트, k6 부하 측정

한 사용자는 한 경기에 활성 예약(`HELD` 또는 `CONFIRMED`)을 최대 1건만 가집니다.  
선점·결제·취소의 최종 판단은 백엔드가 합니다.

## Tech Stack

| 구분 | 버전 | 역할 |
| --- | --- | --- |
| Java | 21 | 백엔드 언어 |
| Spring Boot | 4.2.0 | REST, 보안, 트랜잭션, 스케줄링 |
| Gradle | 8.14.3 | 백엔드 빌드 |
| PostgreSQL | 16.11 | 업무 데이터의 최종 저장소 |
| Apache Kafka | 4.1.1 | 예매 확정·환불 요청 이벤트 전달 |
| Redis | 7.4.6 | Compose·Testcontainers에서 기동. 선점·캐시·세션에는 사용하지 않음 |
| Flyway | Boot BOM | `V1`~`V6` 스키마·시드 |
| React | 19.3.1 | 시연 UI |
| TypeScript | 7.0.2 | 프론트엔드 언어 |
| Vite | 8.4.4 | 프론트엔드 개발 서버·빌드 |
| React Router | 7.18.8 | 화면 라우팅 |
| Vitest | 5.1.2 | 프론트엔드 테스트 |

## 구조

백엔드는 저장소 루트의 Gradle 프로젝트입니다. 프론트엔드는 `frontend/`에 있습니다.

```
baseball_proj/
├── src/                      # Spring Boot 백엔드
│   ├── main/java/com/baseball/ticket/
│   │   ├── auth / user / team / stadium / game / seat
│   │   ├── reservation / payment / refund
│   │   ├── notification / outbox
│   │   └── common
│   ├── main/resources/db/migration/
│   └── test/
├── frontend/                 # React 시연 화면
│   ├── src/
│   ├── public/
│   ├── package.json
│   └── vite.config.ts
├── docs/                     # 요구사항, ERD, API, 동시성, 성능
├── demo/                     # 시연 DB Fixture·계정 준비
├── loadtest/                 # k6 부하 테스트
├── docker-compose.yml        # 개발 인프라
├── docker-compose.demo.yml   # 시연 인프라
├── docker-compose.load.yml   # 부하 테스트 인프라
├── build.gradle
├── settings.gradle
└── README.md
```

## Prerequisites

- JDK 21+
- Node.js (프론트엔드)
- Docker / Docker Compose

Docker가 실행 중이어야 Compose 인프라와 Testcontainers 통합 테스트가 동작합니다.

## 시연 실행

개발 DB `ticket`(5432)과 부하 DB `ticket_load`(5433)과 분리된 시연 환경을 사용합니다.  
자세한 내용은 `demo/README.md`, `frontend/README.md`를 참고합니다.

```powershell
# 1) 시연 인프라
docker compose -p ticket-demo -f docker-compose.demo.yml up -d

# 2) 백엔드 (profile demo, port 8082)
$env:SPRING_PROFILES_ACTIVE = "demo"
.\gradlew.bat bootRun

# 3) Fixture·데모 계정 (다른 터미널)
powershell -NoProfile -ExecutionPolicy Bypass -File demo\scripts\prepare-demo.ps1

# 4) 프론트엔드
cd frontend
npm install
$env:VITE_PROXY_TARGET = "http://localhost:8082"
npm run dev
```

브라우저에서 `http://localhost:5173`을 엽니다.  
Vite가 `/api`와 `/actuator`를 백엔드로 전달하므로 별도 CORS 설정은 필요 없습니다.

Unix에서는 `.\gradlew.bat` 대신 `./gradlew`를 사용합니다.

### 데모 계정

| 역할 | 이메일 | 비밀번호 |
| --- | --- | --- |
| 사용자 | `demo-user-001@example.com` | `DemoUser123!` |
| 사용자 | `demo-user-002@example.com` | `DemoUser123!` |
| 관리자 | `demo-admin@example.com` | `DemoAdmin123!` |

사용자 비밀번호는 준비 시 `DEMO_USER_PASSWORD`로 바꿀 수 있습니다.  
관리자 계정은 demo 프로파일 시드입니다. 관리자 백오피스 화면은 없고, 관리자 API만 있습니다.  
각 데모 사용자에게는 테스트 카드 1장이 준비됩니다.

업무 데이터만 초기화:

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File demo\scripts\reset-demo.ps1
```

## 개발 실행

개발 인프라는 기본 Compose입니다.

```powershell
docker compose up -d
.\gradlew.bat bootRun
curl http://localhost:8080/actuator/health
```

개발 DB에는 경기가 자동 생성되지 않습니다. 프론트엔드를 개발 백엔드에 붙이려면 `frontend`에서 `VITE_PROXY_TARGET` 없이 `npm run dev`를 실행합니다. 기본 프록시 대상은 `http://localhost:8080`입니다.

## 환경

| 구성 | 개발 | 부하 테스트 | 시연 |
| --- | --- | --- | --- |
| Compose | `docker-compose.yml` | `docker-compose.load.yml` (`-p ticket-load`) | `docker-compose.demo.yml` (`-p ticket-demo`) |
| PostgreSQL | `localhost:5432` / `ticket` | `localhost:5433` / `ticket_load` | `localhost:5434` / `ticket_demo` |
| Redis | `6379` | `6380` | `6381` |
| Kafka | `9092` | `9094` | `9096` |
| App | profile `local`, `8080` | profile `load`, `8081` | profile `demo`, `8082` |

- `local` (기본): `localhost`의 PostgreSQL / Redis / Kafka
- 통합 테스트: Testcontainers로 동적 프로퍼티 주입

## 화면 경로

| 경로 | 설명 |
| --- | --- |
| `/` | 홈, 예매 가능 경기 |
| `/games` | 경기 목록 |
| `/games/:gameId` | 좌석 선택으로 이동 |
| `/games/:gameId/seats` | 구장 배치도 |
| `/games/:gameId/seats?sectionId=` | 구역 좌석 선택·선점 |
| `/login`, `/signup` | 로그인·회원가입 |
| `/reservations/:reservationId/payment` | Mock 결제 |
| `/reservations/:reservationId/complete` | 예매 완료 |
| `/my/reservations` | 내 예매 목록 |
| `/my/reservations/:reservationId` | 예매 상세·취소·환불 상태 |
| `/cards` | 테스트 카드 |
| `/notifications` | 알림 |

JWT Access Token만 사용합니다. 토큰은 `sessionStorage`에 저장하고, 기본 만료는 30분입니다.

## Database

Flyway 마이그레이션은 `src/main/resources/db/migration`에 있습니다. 적용된 파일은 수정하지 않고 새 버전으로만 추가합니다.

| 버전 | 파일 | 내용 |
| --- | --- | --- |
| V1 | `V1__baseline.sql` | 베이스라인 |
| V2 | `V2__create_core_schema.sql` | 핵심 도메인 테이블, PK/FK/복합 FK/UNIQUE/CHECK |
| V3 | `V3__create_indexes.sql` | 부분 UNIQUE 인덱스 및 조회·만료 인덱스 |
| V4 | `V4__seed_kbo_teams_and_stadiums.sql` | KBO 구단 10개, 경기장 9개 (잠실 공유: LG·두산) |
| V5 | `V5__seed_virtual_seats.sql` | 경기장당 구역 10 × 행 20 × 좌석 50 = 10,000석, 총 90,000석 |
| V6 | `V6__create_failed_consumer_events.sql` | Consumer 실패 이벤트 격리 테이블 |

경기(`games`)와 경기별 좌석(`game_seats`)은 시드에서 만들지 않습니다. ADMIN이 경기를 등록할 때 생성합니다.  
시연·부하 환경의 판매 중 경기는 각 Fixture SQL로 해당 DB에만 넣습니다.  
JPA는 `ddl-auto=validate`로 스키마와 맞는지 확인합니다.

## Tests

백엔드:

```powershell
.\gradlew.bat test
```

- 단위 테스트 32건: Docker 불필요
- Testcontainers 통합 테스트 148건: Docker 필요
- 현재 백엔드 전체: **180건** (`docs/testing.md` 기준, Docker 실행 환경)

Docker가 없으면 `@Testcontainers(disabledWithoutDocker = true)` 테스트는 skip됩니다. skip이 있으면 통합 테스트를 검증한 것으로 보지 않습니다.

프론트엔드:

```powershell
cd frontend
npm run typecheck
npm test
npm run build
```

프론트엔드 테스트는 **6건**입니다.

부하 테스트는 개발 DB와 분리된 `ticket_load`에서만 수행합니다. 실행 방법은 `loadtest/README.md`를 참고합니다.

## 문서

| 문서 | 내용 |
| --- | --- |
| `docs/requirements.md` | 업무 정책 |
| `docs/decisions.md` | 기술 결정 |
| `docs/erd.md` | ERD·스키마 |
| `docs/architecture.md` | 구성과 설계 |
| `docs/api.md` | REST API |
| `docs/concurrency.md` | 잠금·선점 경쟁 |
| `docs/messaging.md` | Outbox·Kafka |
| `docs/performance.md` | 부하 측정 요약 |
| `docs/testing.md` | 테스트 구성 |
| `docs/phase1-bootstrap.md` | Phase 1 기록 |
| `docs/phase2-db-schema.md` | Phase 2 기록 |
| `docs/phase6-1-baseline.md` | k6 Baseline |
| `docs/phase6-2-seat-query.md` | 좌석 조회 개선 |
| `demo/README.md` | 시연 환경 |
| `frontend/README.md` | 프론트엔드 실행 |
| `loadtest/README.md` | 부하 테스트 실행 |

## 범위

구현한 것:

- 백엔드 예매 흐름, Mock 결제·환불·알림, Outbox·Kafka, 실패 이벤트 격리
- React 시연 화면
- Testcontainers 통합 테스트, k6 Baseline과 좌석 조회 개선 측정

범위 밖:

- 실제 카드사·PG 연동, 실제 알림 발송
- MCP 서버
- Redis를 이용한 선점·캐시·세션
- 관리자 백오피스 화면
- 다중 좌석 예매, 다중 인스턴스 운영, 실제 트래픽, SLA

## Phase Status

- [x] Phase 1 — 프로젝트 초기 생성
- [x] Phase 2 — ERD / DB
- [x] Phase 3 — 인증·구단·경기·좌석
- [x] Phase 4 — 예매·결제
- [x] Phase 5 — Outbox / Kafka / 환불 / 알림
- [x] Phase 6 — 부하 테스트 / 문서화 (6-1 Baseline, 6-2 좌석 조회 개선)
- [x] React 시연 화면 — 홈, 배치도, 좌석 선택, 결제, 내 예매, 알림
- [ ] MCP 서버 — 요구사항에만 있고 구현하지 않음
