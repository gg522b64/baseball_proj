# Phase 6-1 k6 Baseline 측정

성능 목표값은 두지 않았다. 이 문서는 독립 부하 테스트 환경에서 측정한 Baseline과 병목 후보만 기록한다.  
측정 이후 애플리케이션·인덱스·커넥션 풀·캐시 최적화는 하지 않았다.

## 1. 테스트 실행 환경

| 항목 | 값 |
| --- | --- |
| 일시 | 2026-12-20 22:04–22:09 KST |
| CPU | AMD Ryzen 5 7500F, 6코어 / 12스레드 |
| 메모리 | 15.6 GB |
| OS | Windows |
| Java | 21.0.11 |
| Spring Boot | 4.2.0, profile `load`, port 8081 |
| k6 | Grafana k6 v2.4.0 |
| PostgreSQL | 16.11, `localhost:5433` / `ticket_load`, `max_connections=100` |
| Redis | 7.4.6, `localhost:6380` |
| Kafka | 4.1.1, `localhost:9094` |
| HikariCP | 기본값 max 10 (변경하지 않음) |
| Flyway | 부하 DB V1~V6 |
| 물리 좌석 | 부하 DB 90,000석. 개발 DB `ticket` 90,104석은 유지 |

개발 Compose(`5432/6379/9092`, DB `ticket`)와 부하 Compose(`-p ticket-load`)를 분리했다.  
판매 중 경기는 `loadtest/sql/fixture-onsale-game.sql`로 부하 DB에만 넣었다. 경기 등록 API의 BR-152/BR-153은 변경하지 않았다.

업무 데이터 초기화는 `loadtest/sql/reset-business.sql`만 사용한다. 개발 DB에는 실행하지 않는다.

## 2. k6 스크립트

| 파일 | 시나리오 |
| --- | --- |
| `loadtest/k6/a-hold-contention.js` | 동일 좌석 100명 선점 |
| `loadtest/k6/b-hold-distinct.js` | 서로 다른 좌석 100명 선점 |
| `loadtest/k6/c-seat-query.js` | 전체 10,000석 / 구역 1,000석 조회 |
| `loadtest/k6/d-payment-idempotency.js` | 동일 예약·동일 멱등 키 동시 결제 |
| `loadtest/k6/e-prepare-payments.js` | Kafka 측정용 다수 선점·결제 |
| `loadtest/scripts/run-baseline.ps1` | Warm-up 이후 반복 실행 |

k6 VU 시작은 같은 밀리초를 보장하지 않는다.  
동일 좌석 100명 동시 선점의 정합성 보장은 `SeatHoldIT.allowsOnlyOneWinnerAmongOneHundredConcurrentHolds`의 CountDownLatch 테스트를 기준으로 한다.

## 3. 사용자 수와 실행 조건

공통:

- 사용자 `load-user-001@example.com` …, 카드 등록 완료
- Fixture 경기 id=1, 잠실, 판매 중, 대상 구역 sectionId=11
- A/B/D는 3회 반복, C는 VU 10/50/100을 각 2회, 조회 구간 15초
- A/B/C/D는 Warm-up 후 본 측정

| 시나리오 | VU | 반복/시간 | 데이터 조건 |
| --- | --- | --- | --- |
| A | Warm-up 2, 본측정 100 | VU당 1회 | 동일 좌석 `seatIds[0]` |
| B | Warm-up 2, 본측정 100 | VU당 1회 | 서로 다른 좌석 100개 |
| C | Warm-up 2, 본측정 10/50/100 | 15초 | 전체 조회 후 구역 조회 |
| D | Warm-up 1, 본측정 20 | VU당 1회 | 예약 1건, 동일 Idempotency-Key |
| E | 50 결제 후 Kafka 정상 처리, 이어서 Kafka pause 중 20 결제 | 1회 | Outbox·알림 완료까지 대기 |

전체 Baseline 실행 시간은 약 315초였다.

## 4. p50·p95·p99 및 처리량

지연은 해당 업무 요청만의 Trend이다. 로그인·Warm-up은 제외했다. 단위는 ms.

### A. 동일 좌석 선점 (`hold_duration`)

| 회차 | 성공 | 충돌 | p50 | p95 | p99 | 성공 1건 지연 |
| --- | --- | --- | --- | --- | --- | --- |
| 1 | 1 | 99 | 327.84 | 608.23 | 633.47 | 22.10 |
| 2 | 1 | 99 | 346.77 | 613.95 | 635.06 | 18.31 |
| 3 | 1 | 99 | 341.00 | 609.09 | 637.81 | 19.24 |

100건이 약 0.6–0.8초에 끝났다. 처리량은 짧은 버스트라 지속 RPS로 보지 않는다.

### B. 서로 다른 좌석 선점 (`hold_duration`)

| 회차 | 성공 | p50 | p95 | p99 | 100건 완료 |
| --- | --- | --- | --- | --- | --- |
| 1 | 100 | 79.64 | 135.02 | 135.56 | 약 0.2초 |
| 2 | 100 | 74.98 | 133.98 | 135.52 | 약 0.2초 |
| 3 | 100 | 78.06 | 128.39 | 131.27 | 약 0.2초 |

### C. 공개 좌석 조회

응답 크기: 전체 1,428,201 bytes, 구역 142,821 bytes.

조회 처리량은 본측정 15초 동안의 성공 조회 수(전체+구역) / 15 이다.

| VU | 회차 | 전체 p50/p95/p99 | 구역 p50/p95/p99 | 조회 성공 | 조회 RPS |
| --- | --- | --- | --- | --- | --- |
| 10 | 1 | 50.60 / 72.41 / 89.82 | 13.30 / 28.67 / 43.29 | 3002 | 200.1 |
| 10 | 2 | 50.09 / 70.05 / 89.51 | 13.77 / 29.01 / 40.01 | 3036 | 202.4 |
| 50 | 1 | 224.33 / 354.61 / 470.26 | 177.37 / 290.17 / 412.74 | 3290 | 219.3 |
| 50 | 2 | 229.17 / 343.84 / 469.07 | 186.58 / 294.58 / 376.08 | 3246 | 216.4 |
| 100 | 1 | 449.53 / 772.15 / 877.63 | 400.22 / 668.73 / 819.53 | 3350 | 223.3 |
| 100 | 2 | 437.64 / 746.77 / 918.14 | 394.06 / 673.40 / 796.07 | 3368 | 224.5 |

VU를 10에서 100으로 올려도 조회 RPS는 약 200에서 224로만 증가했고, 지연은 크게 늘었다.

단건 `EXPLAIN ANALYZE` (부하 DB, 캐시 hit):

- 전체 10,000석: Execution Time 39.312 ms, `game_seats` Seq Scan 10,000행
- 구역 1,000석: Execution Time 3.158 ms, 그래도 `game_seats` Seq Scan 10,000행 후 필터

### D. 결제 멱등성 (`pay_duration`)

| 회차 | 2xx | 5xx | p50 | p95 | p99 |
| --- | --- | --- | --- | --- | --- |
| 1 | 20 | 0 | 181.31 | 208.66 | 209.86 |
| 2 | 20 | 0 | 60.88 | 78.06 | 84.94 |
| 3 | 20 | 0 | 53.33 | 76.56 | 78.76 |

20건 모두 200이었다. 첫 요청 이후는 동일 키 재응답이다.

### E. Kafka 비동기

| 항목 | 값 |
| --- | --- |
| 50건 선점+결제 k6 구간 | 3,617 ms |
| 결제 시작부터 Outbox 0·알림 50까지 | 5,838 ms |
| 정상 처리 후 Consumer lag | `ticket-reservation-confirmed` lag 0 |
| Kafka pause 중 PENDING Outbox | 20 |
| unpause 후 Outbox 0·알림 20까지 | 2,256 ms |

50건 결제 구간의 hold p50 59.51 ms, pay p50 97.99 ms.

## 5. 비즈니스 실패와 기술적 실패

| 시나리오 | 비즈니스 성공 | 비즈니스 충돌 | 기술 실패 | HTTP 5xx |
| --- | --- | --- | --- | --- |
| A 3회 | 각 1 | 각 99 (409) | 0 | 0 |
| B 3회 | 각 100 | 0 | 0 | 0 |
| C 6회 | 전부 200 | 0 | 0 | 0 |
| D 3회 | 각 20 | 0 | 0 | 0 |
| E 50+20 | 선점·결제 모두 성공 | 0 | 0 | 0 |

A의 409는 좌석 선점 충돌이다. 기술 실패로 보지 않는다.  
Baseline 구간의 애플리케이션 로그에서 deadlock은 없었다.

## 6. DB 상태 정합성

| 시나리오 | 검증 |
| --- | --- |
| A 3회 | 대상 좌석 활성 예약 1, `game_seats.status=HELD` |
| B 3회 | 경기 활성 예약 100 |
| D 3회 | payments 1, 예약 `CONFIRMED`, 좌석 `SOLD`, `RESERVATION_CONFIRMED` Outbox 1 |
| E 정상 | Outbox PUBLISHED 50, notifications 50, consumed_events 50, PENDING 0 |
| E 복구 | Outbox PUBLISHED 20, notifications 20, PENDING 0 |

D에서 Mock 결제 행이 1건이므로 동일 키 동시 요청이 결제를 중복 생성하지 않았다.

## 7. 발견한 성능 병목

측정으로 확인된 항목만 적는다.

1. **좌석 조회 커넥션 풀 포화**  
   Hikari max 10. C VU 50에서 pending 최대 38–39, VU 100에서 87–90. PostgreSQL active도 최대 10 근처. VU 증가 대비 RPS가 거의 늘지 않았다.

2. **전체 좌석 조회 응답 크기**  
   1회 1.43 MB. C 1회 실행에서 수신량 약 2.66–2.96 GB. VU 10에서 전체 조회 API p50 50 ms는 SQL 39 ms와 가깝다. VU 100에서 API p50 450 ms는 SQL 단건 시간보다 훨씬 크다.

3. **동일 좌석 선점의 행 잠금 대기**  
   A에서 hold p95 약 610 ms. 추가 샘플에서 PostgreSQL lock wait 최대 9, Hikari active 10, pending 28. 한 좌석에 대한 직렬화로 보이며, 성공 1건 지연은 약 20 ms다.

4. **서로 다른 좌석 선점**  
   B p95 약 130 ms. 고빈도 샘플에서 lock wait 0. 경기장 단위로 불필요하게 직렬화된 증거는 이번 측정에서 나오지 않았다. B 버스트가 약 0.2초라 Hikari peak는 샘플 해상도 한계가 있다.

5. **PostgreSQL CPU**  
   C VU 100 추가 측정에서 `ticket-load-postgres` CPU 360–466%. 조회 부하 때 DB CPU를 사용한다.

6. **JVM GC**  
   A 이후 GC pause 누적 0.156 s / max 0.003 s. C VU 100 이후 누적 1.259 s / max 0.009 s. 이번 Baseline에서 GC pause가 수백 ms 지연의 주원인으로 보이지는 않는다. Used heap은 C 이후 약 370 MB, max 약 5.3 GB.

7. **구역 조회 SQL**  
   구역 1,000석 조회도 `game_seats` 10,000행 Seq Scan을 한다. 단건 SQL은 3 ms라서, 현재 고부하 지연의 1차 원인으로 단정하지는 않는다.

## 8. 개선 후보 및 근거

최적화는 아직 적용하지 않았다. 후보는 Baseline 근거가 있는 것만 적는다.

| 후보 | 근거 | 주의 |
| --- | --- | --- |
| Hikari pool 크기 재측정 | C에서 max 10, pending 최대 90 | 값을 바꾸기 전에 동일 시나리오로 재측정 |
| 좌석 조회 응답 크기 축소 | 전체 1.43 MB, 실행당 수신 2.6 GB 이상 | 공개 API 계약을 바꾸려면 별도 합의 필요 |
| 구역 조회 시 `game_seats` 접근 범위 | Seq Scan 10,000행 | SQL 3 ms이므로 pool/응답 다음 순위 |
| Outbox Publisher의 Kafka ack 동안 행 잠금 | 현재 구현이 건별 트랜잭션에서 ack 대기 | 50건 처리는 약 2초대. 건별 잠금 시간은 미측정 |
| 동일 좌석 선점 잠금 | p95 610 ms, lock wait 관측 | 정합성 잠금이므로 제거 대상이 아님 |

캐시를 정합성 기준으로 도입하지 않는다.

## 9. 개선 전후 비교

이번 단계는 Baseline만 측정했다. 개선 전후 비교 데이터는 없다.  
이후 변경이 있으면 같은 Fixture, 같은 VU, 같은 반복 횟수로 이 문서의 수치와 비교한다.

## 10. 미검증 항목과 다음 작업

- 환불 완료까지의 지연은 측정하지 않았다. E는 예매 확정 알림만 확인했다.
- Outbox Publisher가 한 행 잠금을 유지하는 시간은 직접 재지 않았다.
- `pg_stat_statements`는 설치되어 있지 않다.
- k6는 100요청의 동일 밀리초 시작을 보장하지 않는다. 그 보장은 기존 `SeatHoldIT`에 있다.
- B의 Hikari peak는 버스트가 짧아 완전히 포착하지 못했다.
- 성능 목표값 합의, 개선 적용, 개선 후 재측정은 다음 작업이다.
