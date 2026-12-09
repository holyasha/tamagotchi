#Requires -Version 7.0
$ErrorActionPreference = 'Stop'

$gateway = 'http://localhost:28088'
$rabbit = 'http://127.0.0.1:25673/api'
$rabbitUser = $env:RABBITMQ_USER ?? 'course'
$rabbitPassword = $env:RABBITMQ_PASSWORD ?? 'course-dev-only'
$rabbitHeaders = @{ Authorization = 'Basic ' + [Convert]::ToBase64String(
    [Text.Encoding]::UTF8.GetBytes("${rabbitUser}:${rabbitPassword}")) }
$dlq = "$rabbit/queues/%2F/tamagotchi.audit.dlq.v1"

function Invoke-Pr10Compose {
    & docker compose @args
    if ($LASTEXITCODE -ne 0) { throw "Docker Compose returned $LASTEXITCODE for $args" }
}

function Read-Pr10Json([string]$Service, [string]$Sql) {
    $result = $Sql | docker compose exec -T $Service sh -c 'exec psql -v ON_ERROR_STOP=1 -X -At -U "$POSTGRES_USER" -d "$POSTGRES_DB"'
    if ($LASTEXITCODE -ne 0) { throw "Could not query $Service" }
    if ($result) { $result | ConvertFrom-Json }
}

function Wait-Pr10([string]$Label, [scriptblock]$Probe) {
    $deadline = [DateTime]::UtcNow.AddSeconds(75)
    do {
        $result = & $Probe
        if ($result) { return $result }
        Start-Sleep -Seconds 1
    } while ([DateTime]::UtcNow -lt $deadline)
    throw "Timed out: $Label"
}

function Send-Pr10Event([string]$Payload) {
    $body = @{
        properties = @{ content_type = 'application/json'; delivery_mode = 2 }
        routing_key = 'pet.created.v1'; payload_encoding = 'string'; payload = $Payload
    } | ConvertTo-Json -Compress
    $result = Invoke-RestMethod -Method Post -Uri "$rabbit/exchanges/%2F/tamagotchi.events.v1/publish" `
        -Headers $rabbitHeaders -ContentType 'application/json' -Body $body -TimeoutSec 10
    if (!$result.routed) { throw 'The event was not routed to the audit queue' }
}

function Read-Pr10Duplicates {
    $metrics = (Invoke-WebRequest http://127.0.0.1:29081/actuator/prometheus -TimeoutSec 10).Content
    if ($metrics -is [byte[]]) { $metrics = [Text.Encoding]::UTF8.GetString($metrics) }
    $line = [regex]::Match($metrics, '(?m)^pet_audit_events_total\{result="duplicate"\}\s+(\S+)')
    if (!$line.Success) { throw 'The duplicate counter is missing' }
    [double]::Parse($line.Groups[1].Value, [Globalization.CultureInfo]::InvariantCulture)
}

Push-Location (Split-Path -Parent $PSScriptRoot)
$brokerStopped = $false
try {
    $session = [Microsoft.PowerShell.Commands.WebRequestSession]::new()
    $page = Invoke-WebRequest -Uri "$gateway/oauth2/authorization/keycloak" -WebSession $session -TimeoutSec 20
    $action = [Net.WebUtility]::HtmlDecode([regex]::Match($page.Content,
        '<form id="kc-form-login"[^>]*action="([^"]+)"').Groups[1].Value)
    if (!$action -or ([uri]$action).GetLeftPart([UriPartial]::Authority) -ne 'http://localhost:8085') {
        throw 'Expected the local Keycloak login form on port 8085'
    }
    $loginCookies = ($page.Headers['Set-Cookie'] | ForEach-Object { ($_ -split ';', 2)[0] }) -join '; '
    $null = Invoke-WebRequest -Method Post -Uri $action -WebSession $session -TimeoutSec 20 `
        -Headers @{ Cookie = $loginCookies } -ContentType 'application/x-www-form-urlencoded' `
        -Body @{ username = 'editor'; password = 'editor' }
    $null = $session.Headers.Remove('Cookie')
    $me = Invoke-RestMethod -WebSession $session -Uri "$gateway/bff/me" -TimeoutSec 10
    if ($me.name -ne 'editor') { throw 'Editor login failed' }
    $csrf = Invoke-RestMethod -WebSession $session -Uri "$gateway/bff/csrf" -TimeoutSec 10
    $dlqBefore = [int](Invoke-RestMethod -Uri $dlq -Headers $rabbitHeaders -TimeoutSec 10).messages_ready

    $brokerStopped = $true
    Invoke-Pr10Compose stop rabbitmq | Out-Host
    $name = 'pr10-' + [guid]::NewGuid().ToString('N').Substring(0, 8)
    $body = @{ name = $name; species = 'cat' } | ConvertTo-Json -Compress
    $response = Invoke-RestMethod -Method Post -WebSession $session -Uri "$gateway/api/pets" -TimeoutSec 15 `
        -Headers @{ ($csrf.headerName) = $csrf.token } -ContentType 'application/json' -Body $body `
        -StatusCodeVariable creationStatus
    if ($creationStatus -ne 201) { throw "Unexpected create status: $creationStatus" }
    $petId = [guid]$response.id
    $outboxSql = @"
SELECT json_build_object('eventId', event_id, 'publishedAt', published_at, 'attempts', attempt_count, 'payload', payload::text)
FROM outbox_events WHERE event_type = 'pet.created.v1' AND payload -> 'data' ->> 'petId' = '$petId';
"@
    $event = Wait-Pr10 'pending event with at least one attempt' {
        $row = Read-Pr10Json postgres $outboxSql
        if ($row.attempts -ge 1 -and !$row.publishedAt) { $row }
    }
    $eventId = [guid]$event.eventId
    $auditSql = @"
SELECT json_build_object('auditRows', (SELECT count(*) FROM audit_entries WHERE event_id = '$eventId'),
                         'inboxRows', (SELECT count(*) FROM processed_messages WHERE event_id = '$eventId'));
"@
    $before = Read-Pr10Json audit-postgres $auditSql
    if ($before.auditRows -ne 0 -or $before.inboxRows -ne 0) { throw 'The new event reached audit while RabbitMQ was stopped' }
    Write-Host "BROKER OFF  HTTP=$creationStatus  PetId=$petId  EventId=$eventId  Attempts=$($event.attempts)  Published=false  AuditRows=0"

    Invoke-Pr10Compose up -d --wait --wait-timeout 60 rabbitmq | Out-Host
    $brokerStopped = $false
    $delivered = Wait-Pr10 'publisher confirm and audit commit' {
        $row = Read-Pr10Json postgres $outboxSql
        $audit = Read-Pr10Json audit-postgres $auditSql
        if ($row.publishedAt -and $audit.auditRows -eq 1 -and $audit.inboxRows -eq 1) { $row }
    }
    Write-Host "RECOVERED   EventId=$eventId  Attempts=$($delivered.attempts)  Published=true  InboxRows=1  AuditRows=1"

    $duplicateBefore = Read-Pr10Duplicates
    Send-Pr10Event $event.payload
    Send-Pr10Event $event.payload
    $duplicates = Wait-Pr10 'two duplicate deliveries' {
        $difference = (Read-Pr10Duplicates) - $duplicateBefore
        if ($difference -ge 2) { $difference }
    }
    $after = Read-Pr10Json audit-postgres $auditSql
    if ($after.auditRows -ne 1 -or $after.inboxRows -ne 1) { throw 'A duplicate changed the audit or inbox row count' }
    Write-Host "DUPLICATES  EventId=$eventId  Observed=$duplicates  InboxRows=1  AuditRows=1"

    Send-Pr10Event '{"invalid":true}'
    $dlqIncrease = Wait-Pr10 'dead-letter message' {
        $count = [int](Invoke-RestMethod -Uri $dlq -Headers $rabbitHeaders -TimeoutSec 10).messages_ready
        if ($count -gt $dlqBefore) { $count - $dlqBefore }
    }
    [pscustomobject]@{
        Status = 'OK'; PetId = $petId; EventId = $eventId; Attempts = $delivered.attempts
        InboxRows = $after.inboxRows; AuditRows = $after.auditRows
        DuplicatesObserved = $duplicates; DlqIncrease = $dlqIncrease
    }
} finally {
    try {
        if ($brokerStopped) { Invoke-Pr10Compose up -d rabbitmq | Out-Host }
    } finally {
        Pop-Location
    }
}
