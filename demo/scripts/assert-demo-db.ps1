# 데모 SQL이 개발 DB나 부하 DB에 실행되지 않게 막는다.
param(
    [string]$Container = "ticket-demo-postgres",
    [string]$Database = "ticket_demo"
)

if ($Container -ne "ticket-demo-postgres" -or $Database -ne "ticket_demo") {
    throw "데모 SQL은 ticket-demo-postgres / ticket_demo 에서만 실행한다."
}

$running = docker ps --filter "name=^/${Container}$" --format "{{.Names}}"
if (-not $running) {
    throw "컨테이너 $Container 가 실행 중이 아니다. docker compose -p ticket-demo -f docker-compose.demo.yml up -d"
}
