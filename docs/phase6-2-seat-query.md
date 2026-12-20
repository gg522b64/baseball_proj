# Phase 6-2 좌석 조회 성능 병목 분석 및 개선 전후 비교

성능 목표값은 두지 않았다. 측정하지 않은 수치는 적지 않았다.  
Phase 6-1의 15초 Baseline은 `docs/phase6-1-baseline.md`에 그대로 보존한다.

## 1. 실행 환경과 통제

| 항목 | 값 |
| --- | --- |
| 일시 | 2026-12-21 00:16–01:11 KST |
| CPU | AMD Ryzen 5 7500F, 6코어 / 12스레드 |
| 메모리 | 15.6 GB |
| Spring Boot | 4.2.0, profile `load`, port 8081 |
| PostgreSQL | 16.11, `localhost:5433` / `ticket_load` |
| Hikari Baseline | maximumPoolSize=10 |
| Fixture | gameId=1, sectionId=11, 전체 10,000석 / 구역 1,000석 |
| k6 | C 시나리오, Warm-up 2 VU 8초 후 본측정 |
| 개발 DB | `ticket` 좌석 90,104석 유지. 부하 DB만 사용 |

백그라운드: Cursor, Chrome, WSL, 개발 Compose(`5432/6379/9092`)가 켜져 있었다. 개발 앱 8080은 내려 두었다.  
측정 시작 전 CPU 부하는 약 17%, 여유 메모리는 약 3.0 GB였다. Pool 30 측정 직전 CPU 부하는 47%였다.

실험은 한 번에 설정 하나만 바꿨다. 실패한 Pool 20 첫 기동 결과(`connection refused`)는 사용하지 않았다.

### pg_stat_statements 적용

부하 PostgreSQL에만 적용했다. 개발 DB는 변경하지 않았다.

`docker-compose.load.yml`:

```yaml
command: ["postgres", "-c", "shared_preload_libraries=pg_stat_statements", "-c", "pg_stat_statements.track=all", "-c", "pg_stat_statements.max=10000"]
```

부하 DB에서 `CREATE EXTENSION pg_stat_statements`를 실행했다.  
이 설정과 컨테이너 재기동 이후의 당일 Pool 10 재측정이 6-2 비교 Baseline이다. Phase 6-1 수치와는 환경이 다르다.

## 2. Baseline 검토

Phase 6-1 C 시나리오:

- 전체 응답 1,428,201 bytes, 구역 142,821 bytes
- RPS 10/50/100 VU ≈ 200 / 219 / 223
- 전체 p95 72.41 → 354.61 → 772.15 ms
- 구역 p95 28.67 → 290.17 → 668.73 ms
- Hikari pending 최대 약 90
- PostgreSQL CPU 최대 466%

Hikari 포화는 확인됐지만, 그것만으로 근본 원인을 단정하지 않았다.

당일 Pool 10 재측정(15초):

| VU | 전체 p50/p95/p99 | 구역 p50/p95/p99 | 성공 | RPS | pending 최대 |
| --- | --- | --- | --- | --- | --- |
| 10 | 50.84 / 78.98 / 89.88 | 14.86 / 36.48 / 52.94 | 2782 | 185.5 | 0 |
| 50 | 239.15 / 392.49 / 551.86 | 196.00 / 305.36 / 396.51 | 3034 | 202.3 | 38 |
| 100 | 497.42 / 811.36 / 1205.34 | 445.56 / 725.08 / 1051.04 | 2944 | 196.3 | 88 |

기술 오류율은 0이었다. DB lock wait는 0이었다.

## 3. 구간별 병목 계측

좌석 조회 1건은 `games` 조회, 구역 조회 시 `sections` 조회, `clock_timestamp()`, 좌석 native SQL, Object[] 매핑, DTO 생성, JSON 직렬화로 구성된다. Entity 전체 적재는 없다.

### 실측

Pool 10, VU 1, 10초, Warm-up 이후:

| 구간 | 전체 조회 p50 | 구역 조회 p50 |
| --- | --- | --- |
| k6 duration | 26.48 ms | 7.59 ms |
| waiting (TTFB) | 17.90 ms | 6.54 ms |
| receiving (본문 수신) | 8.51 ms | 1.05 ms |
| Hikari acquire MAX | 1.9 ms | 1.9 ms |
| 좌석 SQL mean (`pg_stat_statements`) | 8.27 ms | 2.13 ms |
| games / sections / clock mean | 각 0.01 ms 이하 | 각 0.01 ms 이하 |

VU 100, Pool 10:

- 전체 waiting p50 477.93 ms, receiving p50 13.68 ms
- Hikari acquire MAX 1.72 s
- 좌석 SQL mean은 10+50+100 혼합 구간에서 전체 24.85 ms, 구역 3.21 ms
- wait event는 주로 `CPU:running`, 일부 `Client:ClientRead`
- lock wait 0
- 앱 CPU 최대 0.302
- GC 누적 0.742 s, max 0.012 s
- PostgreSQL CPU 최대 461.10%

### 추정치

매핑, DTO 생성, JSON 직렬화는 별도 타이머로 나누지 못했다.

- 전체 조회 VU 1: TTFB 17.90 ms − SQL 8.27 ms − acquire/부가쿼리 ≈ **약 9.6 ms** 가 매핑+DTO+JSON 추정
- 구역 조회 VU 1: TTFB 6.54 ms − SQL 2.13 ms ≈ **약 4.4 ms** 추정
- VU 100에서 waiting 478 ms는 SQL mean 25 ms보다 훨씬 크다. 대기열·커넥션 대기·응답 생성/전송 경합이 겹친 값이다.

EXPLAIN ANALYZE / BUFFERS (유휴, 캐시 hit):

- 전체 조회 Execution Time 8.001 ms, `game_seats` Seq Scan 10,000행, Sort 1,010 kB, shared hit 737
- 구역 조회 Execution Time 2.528 ms, 그래도 `game_seats` Seq Scan 10,000행 후 필터, shared hit 603
- `uq_seats_section_row_number`, `pk_game_section_prices`, `idx_gsp_section_game`는 사용됐다
- `idx_game_seats_game_section`은 기존 구역 SQL에서 사용되지 않았다
- `uq_game_seats_game_seat`도 이 조회 계획에서는 사용되지 않았다

원인 정리:

1. 고부하 지연의 대부분은 TTFB 대기이며, 단건 SQL 시간만으로 설명되지 않는다.
2. Hikari max 10은 VU 50/100에서 포화된다. Pool을 키우면 pending은 줄지만 PostgreSQL CPU와 SQL mean이 커진다.
3. 구역 조회는 1,000석만 필요한데도 `game_seats` 10,000행을 Seq Scan한다.
4. 전체 응답 1.43 MB의 수신 시간은 VU 1에서 8.51 ms다. 고부하에서는 receiving p50이 커지기도 했다.
5. lock wait와 GC pause는 이번 조회의 주원인으로 보이지 않았다.

## 4. 원인 분석 결과

| 후보 | 측정 근거 | 판단 |
| --- | --- | --- |
| Hikari 포화 | VU100 pending 88, acquire MAX 1.72 s | 증상. Pool 20/30은 CPU·p99를 악화시켜 폐기 |
| 좌석 SQL | 유휴 전체 8.0 ms / 구역 2.5 ms. 부하 시 mean 상승 | 구역 Seq Scan은 확인된 비효율 |
| 매핑/DTO/JSON | 분리 실측 없음. VU1 추정 수 ms | 고부하 수백 ms의 단독 원인으로 보지 않음 |
| 응답 크기 | 1,428,201 bytes, VU1 receiving 8.51 ms | 전송량 병목. 압축으로 전송량 감소 확인 |
| DB lock | lock wait 0 | 조회 경로의 원인 아님 |
| GC | max pause 12–22 ms | 수백 ms 지연의 주원인 아님 |

## 5. 적용한 변경 사항

측정으로 효과가 확인된 변경만 남겼다.

1. **구역 조회 SQL**  
   `GameQueryService.listSeats`에서 `sectionId`가 있으면  
   `LEFT JOIN game_seats gs ON gs.game_id = :gameId AND gs.seat_id = s.id AND gs.section_id = :sectionId`  
   로 바꿔 `idx_game_seats_game_section`을 쓰게 했다.  
   전체 조회 SQL은 그대로 두었다. 스키마 변경은 없다. Flyway V1~V6는 수정하지 않았다.

2. **HTTP gzip**  
   응답 필드와 기본 API는 유지하고, `Accept-Encoding: gzip` 요청에만 압축한다.

```yaml
server:
  compression:
    enabled: true
    mime-types: application/json
    min-response-size: 1024
```

페이지네이션과 응답 필드 삭제는 적용하지 않았다.

## 6. 각 실험의 설정값

| 실험 | Pool | SQL | 압축 | VU | 시간 |
| --- | --- | --- | --- | --- | --- |
| 당일 Baseline | 10 | 기존 | off | 10/50/100 | 15s |
| Pool 20 | 20 | 기존 | off | 10/50/100 | 15s |
| Pool 30 | 30 | 기존 | off | 10/50/100 | 15s |
| SQL 개선 | 10 | 구역 `game_seats.section_id` | off | 10/50/100 | 15s |
| 압축 | 10 | SQL 개선 유지 | on | 10/50/100 | 15s |
| 안정 상태 | 10 | SQL 개선 유지 | on | 50/100 | 60s |

## 7. Hikari Pool 비교

| Pool | VU | 전체 p50/p95/p99 | 구역 p50/p95/p99 | RPS | pending | PG CPU 최대 |
| --- | --- | --- | --- | --- | --- | --- |
| 10 | 10 | 50.84 / 78.98 / 89.88 | 14.86 / 36.48 / 52.94 | 185.5 | 0 | 미측정 |
| 20 | 10 | 50.96 / 73.75 / 87.89 | 14.95 / 29.98 / 39.76 | 193.1 | 0 | 미측정 |
| 30 | 10 | 47.30 / 67.20 / 86.40 | 12.56 / 26.61 / 40.48 | 206.9 | 0 | 미측정 |
| 10 | 50 | 239.15 / 392.49 / 551.86 | 196.00 / 305.36 / 396.51 | 202.3 | 38 | 미측정 |
| 20 | 50 | 210.81 / 362.33 / 474.82 | 147.64 / 263.48 / 324.28 | 223.2 | 24 | 미측정 |
| 30 | 50 | 201.03 / 387.21 / 487.76 | 126.99 / 251.16 / 377.11 | 222.0 | 7 | 미측정 |
| 10 | 100 | 497.42 / 811.36 / 1205.34 | 445.56 / 725.08 / 1051.04 | 196.3 | 88 | 461.10% |
| 20 | 100 | 424.04 / 781.94 / 1244.17 | 364.18 / 651.95 / 895.54 | 232.8 | 77 | 787.71% |
| 30 | 100 | 410.83 / 803.20 / 1042.51 | 295.37 / 623.28 / 925.17 | 227.3 | 67 | 1028.77% |

Pool 20/30은 일부 p50과 RPS를 올렸지만 VU100 PostgreSQL CPU가 크게 증가했고, Pool 20의 전체 조회 p99는 Baseline보다 나빴다.  
SQL mean도 전체 조회 기준 24.85 → 33.27 → 38.72 ms로 커졌다.  
가장 높은 RPS만으로 고르지 않고 Pool 10을 유지했다.

## 8. SQL 개선 실험

구역 조회 EXPLAIN: Seq Scan 10,000행 → `idx_game_seats_game_section` Bitmap Index Scan 1,000행.  
Execution Time 2.528 ms → 1.355 ms, shared hit 603 → 192.

전체 조회에 `gs.section_id = s.section_id`를 넣은 후보는 Execution Time 12.284 ms로 기존 8.001 ms보다 느려 적용하지 않았다.

| VU | 전체 p50/p95/p99 | 구역 p50/p95/p99 | RPS | pending | PG CPU 최대 |
| --- | --- | --- | --- | --- | --- |
| 10 | 48.75 / 71.17 / 97.50 | 11.47 / 29.77 / 47.67 | 200.1 | 0 | 미측정 |
| 50 | 227.67 / 358.73 / 448.24 | 178.13 / 276.45 / 367.34 | 217.9 | 37 | 미측정 |
| 100 | 434.19 / 771.57 / 1076.23 | 384.30 / 675.54 / 930.46 | 224.9 | 85 | 466.25% |

구역 SQL mean은 3.21 ms에서 1.43 ms로 줄었다. VU100에서도 지연과 RPS가 개선되어 유지했다.  
다만 VU10 전체 조회 p99 97.50 ms는 Baseline 89.88 ms보다 나빴다.

## 9. HTTP 압축 실험

압축 전 Baseline은 SQL 개선이 반영된 비압축 측정이다.

전송 크기 (`Accept-Encoding: gzip`, Content-Length 없음, wire bytes 실측):

| 응답 | 비압축 | gzip |
| --- | --- | --- |
| 전체 10,000석 | 1,428,201 bytes | 61,951 bytes |
| 구역 1,000석 | 142,821 bytes | 6,319 bytes |

JSON 본문 자체는 그대로 1,428,201 / 142,821 bytes다. k6는 압축을 해제하므로 `response_bytes`는 변하지 않는다.

| 설정 | VU | 전체 p50/p95/p99 | 구역 p50/p95/p99 | RPS | 앱 CPU 최대 | PG CPU 최대 |
| --- | --- | --- | --- | --- | --- | --- |
| 압축 off | 10 | 48.75 / 71.17 / 97.50 | 11.47 / 29.77 / 47.67 | 200.1 | 0.316 | 미측정 |
| 압축 on | 10 | 46.40 / 67.47 / 88.90 | 11.13 / 25.84 / 39.97 | 212.9 | 0.330 | 미측정 |
| 압축 off | 50 | 227.67 / 358.73 / 448.24 | 178.13 / 276.45 / 367.34 | 217.9 | 0.308 | 미측정 |
| 압축 on | 50 | 214.16 / 320.35 / 397.50 | 172.57 / 274.14 / 369.57 | 229.6 | 0.321 | 미측정 |
| 압축 off | 100 | 434.19 / 771.57 / 1076.23 | 384.30 / 675.54 / 930.46 | 224.9 | 0.334 | 466.25% |
| 압축 on | 100 | 454.52 / 702.19 / 917.23 | 407.17 / 629.77 / 944.14 | 219.3 | 0.298 | 445.52% |

앱 CPU 최대는 VU10 0.316→0.330, VU50 0.308→0.321로 조금 올랐고, VU100은 0.334→0.298이었다.  
VU100 전체 조회 p50과 구역 p50/p99, RPS는 압축 전보다 나빠졌다.  
전송량 감소와 VU10/50 개선, VU100 전체 조회 p95/p99 개선을 근거로 압축을 유지했다.

## 10. 개선 전후 비교 (15초)

비교 기준은 당일 Pool 10 재측정이다. Phase 6-1 수치는 별도 보존한다.

### p50 / p95 / p99 (ms)

| VU | 구분 | 개선 전 전체 | 개선 후 전체 | 개선 전 구역 | 개선 후 구역 |
| --- | --- | --- | --- | --- | --- |
| 10 | p50 | 50.84 | 46.40 | 14.86 | 11.13 |
| 10 | p95 | 78.98 | 67.47 | 36.48 | 25.84 |
| 10 | p99 | 89.88 | 88.90 | 52.94 | 39.97 |
| 50 | p50 | 239.15 | 214.16 | 196.00 | 172.57 |
| 50 | p95 | 392.49 | 320.35 | 305.36 | 274.14 |
| 50 | p99 | 551.86 | 397.50 | 396.51 | 369.57 |
| 100 | p50 | 497.42 | 454.52 | 445.56 | 407.17 |
| 100 | p95 | 811.36 | 702.19 | 725.08 | 629.77 |
| 100 | p99 | 1205.34 | 917.23 | 1051.04 | 944.14 |

### RPS

| VU | 개선 전 | 개선 후 |
| --- | --- | --- |
| 10 | 185.5 | 212.9 |
| 50 | 202.3 | 229.6 |
| 100 | 196.3 | 219.3 |

### Hikari pending 최대

| VU | 개선 전 | 개선 후 |
| --- | --- | --- |
| 10 | 0 | 0 |
| 50 | 38 | 39 |
| 100 | 88 | 86 |

### PostgreSQL CPU 최대 (VU100)

| 개선 전 | 개선 후 |
| --- | --- |
| 461.10% | 445.52% |

### 응답 크기

| 구분 | 개선 전 | 개선 후 |
| --- | --- | --- |
| 전체 JSON | 1,428,201 | 1,428,201 |
| 전체 gzip wire | 비압축과 동일 | 61,951 |
| 구역 JSON | 142,821 | 142,821 |
| 구역 gzip wire | 비압축과 동일 | 6,319 |

기술 오류율은 개선 전후 모두 0이었다.

## 11. 60초 안정 상태

최종 설정(Pool 10, SQL 개선, gzip)에서 측정했다. 개선 전 60초 값은 측정하지 않았다.

| VU | 전체 p50/p95/p99 | 구역 p50/p95/p99 | 성공 | RPS | pending | 앱 CPU 최대 | PG CPU 최대 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| 50 | 207.91 / 309.12 / 397.95 | 165.98 / 247.76 / 329.55 | 14124 | 235.4 | 38 | 0.319 | 미측정 |
| 100 | 430.17 / 717.82 / 872.94 | 386.36 / 655.66 / 832.14 | 13858 | 231.0 | 89 | 0.332 | 470.61% |

60초 VU100에서도 pending 89, waiting p50 416.02 ms가 남았다. GC max pause는 0.008 s였다.

## 12. 효과가 없어 폐기한 최적화

| 후보 | 이유 |
| --- | --- |
| Hikari maximumPoolSize=20 | RPS는 올랐지만 VU100 PG CPU 787.71%, 전체 p99 1244.17 ms |
| Hikari maximumPoolSize=30 | PG CPU 1028.77%, SQL mean 증가, VU100 RPS가 Pool 20보다 낮음 |
| 전체 조회에 `gs.section_id = s.section_id` 추가 | EXPLAIN 12.284 ms로 기존 8.001 ms보다 느림 |
| Pool 20 첫 VU10 측정 | 앱 재기동 실패로 `connection refused`. 결과 폐기 |

## 13. 정합성 및 회귀

| 항목 | 결과 |
| --- | --- |
| 전체 좌석 수 | 10,000 |
| 구역 좌석 수 | 1,000 |
| 정렬 | `sectionCode`, `rowLabel`, `seatNumber` 오름차순 |
| DB 대조 | 부하 DB 조회 결과와 status/price/onSale/reservable 불일치 0건 |
| 응답 필드 | `seatId, sectionCode, rowLabel, seatNumber, onSale, price, gameSeatStatus, reservable` 유지 |
| Flyway | 부하 DB V1~V6 |
| 개발 DB 좌석 | 90,104 유지 |
| `.\gradlew.bat cleanTest test` | 30 suites, 170 tests, failures 0, errors 0, skipped 0 |
| `PublicGameQueryIT` | 5 tests, failures 0 |

선점·결제·취소 정책, Consumer 격리·재처리 정책은 변경하지 않았다.

## 14. 남은 병목

1. VU 50/100에서 Hikari pending이 여전히 38–89다.
2. VU100 전체 조회 waiting p50이 400 ms대로, SQL mean보다 훨씬 크다.
3. 전체 조회는 여전히 `game_seats` 10,000행 Seq Scan과 1,010 kB Sort를 한다.
4. JSON 생성량 자체는 1.43 MB로 남아 있다. gzip은 전송량만 줄인다.
5. PostgreSQL CPU는 VU100에서 여전히 400%대다.

## 15. 추가 개선 후보

정책 변경이 필요한 항목은 적용하지 않았다.

| 후보 | 근거 | 주의 |
| --- | --- | --- |
| 페이지네이션 | 전체 10,000석 1.43 MB | 공개 API 계약 변경 |
| 응답 필드 축소 | JSON 생성·직렬화 비용 | 공개 API 계약 변경 |
| 조회 전용 커넥션/타임아웃 분리 | pending이 개선 후에도 남음 | Pool 확대만으로는 CPU가 악화됨 |
| 전체 조회 계획 재검토 | Seq Scan + Sort | 성급한 인덱스 추가는 이번에 이득이 없었음 |
| 캐시 | 조회 반복 | 좌석 상태 정합성 기준으로 쓰지 않음 |
