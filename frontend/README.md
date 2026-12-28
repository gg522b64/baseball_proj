# 다이아몬드 티켓 프론트엔드

React + TypeScript + Vite로 만든 야구 티켓 예매 시연 화면입니다.  
기존 Spring Boot REST API만 사용하며, 백엔드와 독립적으로 실행합니다.

## 실행

백엔드를 먼저 실행합니다. 기본 프록시 대상은 `http://localhost:8080`입니다.

시연용 데모 백엔드는 `http://localhost:8082`입니다. 개발 DB와 부하 DB는 사용하지 않습니다.

```powershell
# 저장소 루트에서 데모 인프라·앱·Fixture
docker compose -p ticket-demo -f docker-compose.demo.yml up -d
$env:SPRING_PROFILES_ACTIVE = "demo"
.\gradlew.bat bootRun
powershell -NoProfile -ExecutionPolicy Bypass -File demo\scripts\prepare-demo.ps1
```

프론트엔드:

```powershell
cd frontend
npm install
$env:VITE_PROXY_TARGET = "http://localhost:8082"
npm run dev
```

브라우저에서 `http://localhost:5173`을 엽니다.  
Vite가 `/api`와 `/actuator`를 백엔드로 전달하므로 별도 CORS 설정은 필요 없습니다.

개발 프로파일 백엔드(`8080`)에 붙이려면 `VITE_PROXY_TARGET`을 지정하지 않으면 됩니다.  
개발 DB에는 경기가 자동 생성되지 않으므로, 경기가 없으면 빈 목록 화면이 나옵니다.

데모 계정:

- `demo-user-001@example.com`
- `demo-user-002@example.com`

비밀번호는 데모 준비 시 `DEMO_USER_PASSWORD`를 따릅니다. 기본값은 `demo/README.md`와 준비 스크립트를 참고합니다.

업무 데이터만 초기화:

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File demo\scripts\reset-demo.ps1
```

## 주요 화면

| 경로 | 설명 |
| --- | --- |
| `/games` | 경기 목록 |
| `/games/:gameId` | 경기 상세, 판매 구역 |
| `/games/:gameId/seats?sectionId=` | 구역별 좌석 선택·선점 |
| `/login`, `/signup` | 로그인·회원가입 |
| `/reservations/:reservationId/payment` | Mock 결제 |
| `/reservations/:reservationId/complete` | 예매 완료 |
| `/my/reservations` | 내 예매 목록 |
| `/my/reservations/:reservationId` | 예매 상세·취소·환불 상태 |
| `/cards` | 테스트 카드 |
| `/notifications` | 알림 |

## 인증

JWT Access Token만 사용합니다. Refresh Token API는 없습니다.  
토큰은 `sessionStorage`에 저장합니다. 탭을 닫으면 사라지고, 새로고침 후에는 유지됩니다.  
만료는 30분이며, 만료되면 재로그인이 필요합니다.

## 스크립트

```powershell
npm run typecheck
npm test
npm run build
```

## 제약

- 실제 PG, 실제 카드 결제를 연결하지 않습니다.
- 관리자 백오피스는 없습니다.
- 좌석 상태는 실시간 푸시가 아니라 구역 조회와 주기적 재조회로 갱신합니다.
- 화면의 판매 여부·카운트다운은 안내용이며, 선점·결제·취소의 최종 판단은 백엔드가 합니다.
