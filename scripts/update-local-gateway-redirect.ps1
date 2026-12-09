$ErrorActionPreference = 'Stop'

$keycloak = 'http://localhost:8085'
$gateway = 'http://localhost:28088'
$callback = "$gateway/login/oauth2/code/keycloak"
$token = Invoke-RestMethod -Method Post -Uri "$keycloak/realms/master/protocol/openid-connect/token" `
    -ContentType 'application/x-www-form-urlencoded' -Body @{
        grant_type = 'password'
        client_id = 'admin-cli'
        username = 'admin'
        password = 'admin-dev-only'
    }
$headers = @{ Authorization = "Bearer $($token.access_token)" }
$clientUrl = "$keycloak/admin/realms/tamagotchi/clients"
$clients = Invoke-RestMethod -Uri "${clientUrl}?clientId=tamagotchi-bff" -Headers $headers
if ($clients.Count -ne 1) {
    throw 'В realm tamagotchi должен быть один клиент tamagotchi-bff.'
}
$client = $clients[0]
if ($callback -notin $client.redirectUris -or $gateway -notin $client.webOrigins) {
    $client.redirectUris = @($client.redirectUris + $callback | Select-Object -Unique)
    $client.webOrigins = @($client.webOrigins + $gateway | Select-Object -Unique)
    Invoke-RestMethod -Method Put -Uri "$clientUrl/$($client.id)" -Headers $headers `
        -ContentType 'application/json' -Body ($client | ConvertTo-Json -Depth 20) | Out-Null
}
Write-Host "Keycloak принимает вход через $gateway"
