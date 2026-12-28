# React 시연용 데모 환경

개발 DB `ticket`(5432)과 부하 DB `ticket_load`(5433)과 **분리된** 환경이다.  
개발·부하 데이터는 삭제하거나 초기화하지 않는다.

경기 등록 API의 판매 시작 검증(BR-152, BR-153)은 바꾸지 않는다.  
이미 판매 중인 경기는 `demo/sql/fixture-onsale-game.sql`로 **ticket_demo에만** 넣는다.

## 구성

| 구성 | 개발 | 부하 테스트 | 시연 |
| --- | --- | --- | --- |
| Compose | `docker-compose.yml` | `docker-compose.load.yml` (`-p ticket-load`) | `docker-compose.demo.yml` (`-p ticket-demo`) |
| PostgreSQL | `localhost:5432` / `ticket` | `localhost:5433` / `ticket_load` | `localhost:5434` / `ticket_demo` |
| Redis | `6379` | `6380` | `6381` |
| Kafka | `9092` | `9094` | `9096` |
| App | profile `local`, `8080` | profile `load`, `8081` | profile `demo`, `8082` |

시연 Compose는 반드시 프로젝트 이름 `ticket-demo`로 실행한다.

## 실행

```powershell
docker compose -p ticket-demo -f docker-compose.demo.yml up -d
$env:SPRING_PROFILES_ACTIVE = "demo"
.\gradlew.bat bootRun
```

앱이 기동되면 Flyway V1~V6와 90,000석 시드가 `ticket_demo`에 적용된다.

다른 터미널에서 Fixture와 데모 계정을 준비한다.

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File demo\scripts\prepare-demo.ps1
```

준비 결과:

- 사직 판매 중 경기 2건, 전 구역 판매 좌석
  - 롯데 자이언츠 vs 삼성 라이온즈 (실행일 + 3일 18:30)
  - 롯데 자이언츠 vs KIA 타이거즈 (실행일 + 4일 18:30)
- 데모 사용자 `demo-user-001@example.com`, `demo-user-002@example.com`
- 각 사용자 테스트 카드 1장

`prepare-demo.ps1`을 다시 실행하면 기존 데모 경기와 예약·결제·알림을 비운 뒤 Fixture를 다시 넣는다.

비밀번호는 환경변수 `DEMO_USER_PASSWORD`로 바꿀 수 있다.  
관리자 계정은 demo 프로파일 시드를 사용한다.

## 초기화

업무 데이터만 지우고 시드·사용자·카드·경기는 유지한다.

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File demo\scripts\reset-demo.ps1
```

`demo/sql/*.sql`은 `ticket-demo-postgres` / `ticket_demo`가 아니면 실행을 거부한다.  
개발 DB `ticket`과 부하 DB `ticket_load`에는 이 SQL을 실행하지 않는다.

## React 연동

백엔드에는 CORS 설정이 없다. Vite 개발 서버에서 `/api`를 `http://localhost:8082`로 프록시하면 브라우저 CORS 없이 호출할 수 있다.

```ts
export default defineConfig({
  server: {
    proxy: {
      "/api": "http://localhost:8082",
      "/actuator": "http://localhost:8082",
    },
  },
});
```

시연 앱을 개발 프로파일 8080에 붙이려면 프록시 대상만 바꾸면 된다.  
판매 중 경기 Fixture는 데모 DB에서만 준비한다. 홈팀은 롯데 자이언츠, 상대는 삼성 라이온즈와 KIA 타이거즈다.
