# Phase 1 — Bootstrap Notes

## 검증 결과 (2026-12-11)

| 항목 | 결과 | 근거 |
| --- | --- | --- |
| Gradle 빌드·bootJar | ✅ | `./gradlew test bootJar` 성공, `ticket-0.0.1-SNAPSHOT.jar` 생성 |
| 단위 테스트 | ✅ 8건 | `BusinessExceptionTest` 2, `GlobalExceptionHandlerTest` 6 (404·405·400·500 포함) |
| Testcontainers 통합 테스트 | ✅ 2건 | `TicketApplicationIT` (PostgreSQL 16.11, Redis 7.4.6, Kafka 4.1.1 컨테이너) |
| Flyway 적용 | ✅ | Testcontainers PostgreSQL과 로컬 Compose PostgreSQL 모두 `V1 baseline` success 기록 |
| Docker Compose 기동 | ✅ | `ticket-postgres`, `ticket-redis`, `ticket-kafka` 모두 `healthy` |
| Kafka healthcheck 명령 | ✅ | `/opt/kafka/bin/kafka-topics.sh --list` 성공 (토픽 0개) |
| Redis 연결 | ✅ | `redis-cli ping` → `PONG` |
| 애플리케이션 기동 (`bootRun`, local 프로파일) | ✅ | Tomcat 8080 기동 |
| Health Check | ✅ | `GET /actuator/health` → `{"status":"UP"}` |
| 예외 응답 | ✅ | 미등록 경로 404 `NOT_FOUND`, 허용되지 않은 메서드 405 |

### 검증 중 발견·수정한 문제

- **예외 매핑 버그 (수정 완료)**: `GlobalExceptionHandler`의 `Exception.class` catch-all이 프레임워크 예외까지 잡아 미등록 경로가 404가 아닌 500으로 응답했다.
  - 수정: `NoResourceFoundException`·`NoHandlerFoundException` → 404, `HttpRequestMethodNotSupportedException` → 405, `HttpMessageNotReadableException`·`MethodArgumentTypeMismatchException`·`MissingServletRequestParameterException` → 400, 그 외 미처리 예외만 500.
  - 500 응답 시 스택트레이스를 ERROR 로그로 남긴다.
  - 재현 테스트를 먼저 추가해 실패를 확인한 뒤 수정했다.
- 이전 단계에서는 테스트 구성(standalone MockMvc)을 바꿔 통과시켰을 뿐 근본 원인은 남아 있었다. 이번에 근본 수정했다.

## Decisions Made

1. **Spring Boot 4.2.0**
   - 2026-12 기준 OSS 지원 중인 최신 안정 라인
   - Java 17–27 호환, 로컬 JDK 21 사용
   - Boot 4 변경점: `spring-boot-starter-webmvc`, `spring-boot-starter-flyway`, `spring-boot-starter-kafka`, 기술별 test starter

2. **Gradle Wrapper 8.14.3**
   - Boot 4.2 Gradle Plugin 요구사항(8.14+ / 9.x) 충족
   - 전역 Gradle 미설치 환경 대비

3. **인프라 이미지**
   - `postgres:16.11`, `redis:7.4.6`, `apache/kafka:4.1.1` (Docker Hub 태그 검증 + Compose 기동 검증)

4. **패키지 구조**
   - 기능별 패키지(auth, team, reservation 등) 채택
   - Phase 1에서는 `package-info`와 `common`만 실코드 배치

5. **예외 응답 정책**
   - 공통 응답 형식: `ErrorResponse(timestamp, code, message, path)`
   - 프레임워크가 표현하는 클라이언트 오류(404/405/400)는 해당 상태 코드로 매핑
   - 명시하지 않은 예외만 500(`INTERNAL_ERROR`)

6. **보안 (임시)**
   - Phase 1은 Health 공개 + 나머지 `permitAll`. **Phase 3에서 JWT 기반 규칙으로 교체 필수**
   - 기본 생성 비밀번호 로그 억제를 위해 `InMemoryUserDetailsManager` 빈 등록(임시). Phase 3에서 제거

7. **Flyway**
   - `V1__baseline.sql`은 플레이스홀더 (`SELECT 1;`)
   - 도메인 테이블은 Phase 2 ERD 검토 후 추가

## Explicitly Not Done in Phase 1

- 예매 / 결제 / 환불 / Outbox 구현
- 가상 좌석 구역·행·번호 배치 결정
- JWT 라이브러리 추가, 회원가입·로그인, ADMIN 시드
- 도메인 Entity·Repository, 16개 테이블 DDL
- 구단·경기장 초기 데이터
- MCP 서버, k6 부하 테스트

## Open Items (non-blocking for Phase 1)

- JWT 라이브러리 선택 (jjwt vs nimbus 등)
- 가상 좌석 배치 규칙
- 멱등 키 저장 컬럼/해시 전략 세부
- Kafka 토픽 네이밍
- ADMIN 시드 계정 이메일/비밀번호 정책
