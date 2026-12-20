. (Join-Path $PSScriptRoot "common.ps1")

Wait-HttpOk "$BaseUrl/actuator/health"

for ($i = 1; $i -le 110; $i++) {
    $email = "load-user-{0:D3}@example.com" -f $i
    try {
        Invoke-RestMethod -Method Post -Uri "$BaseUrl/api/v1/auth/signup" -ContentType "application/json" -Body (@{
            email = $email
            password = $UserPassword
        } | ConvertTo-Json) | Out-Null
    } catch {
        # 이미 있으면 로그인으로 재사용한다.
    }

    $token = (Invoke-RestMethod -Method Post -Uri "$BaseUrl/api/v1/auth/login" -ContentType "application/json" -Body (@{
        email = $email
        password = $UserPassword
    } | ConvertTo-Json)).accessToken

    $headers = @{ Authorization = "Bearer $token" }
    $cards = Invoke-RestMethod -Method Get -Uri "$BaseUrl/api/v1/cards" -Headers $headers
    if (-not $cards -or $cards.Count -eq 0) {
        $expires = (Get-Date).AddYears(2).ToString("yyyy-MM-dd")
        Invoke-RestMethod -Method Post -Uri "$BaseUrl/api/v1/cards" -Headers $headers -ContentType "application/json" -Body (@{
            alias = "load-card"
            cardNumber = "4111111111111111"
            expiresOn = $expires
            brand = "VISA"
        } | ConvertTo-Json) | Out-Null
    }
}

Write-Output "users and cards ready"
