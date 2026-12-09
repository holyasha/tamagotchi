# Работа № 10. Проверка надёжной доставки событий в «Тамагочи»

Проверяем создание питомца через `POST /api/pets`, сохранение события `pet.created.v1` при остановленном RabbitMQ, доставку в аудит после запуска брокера и обработку дубликата.

## 1. Запуск стенда

Понадобятся JDK 21, Maven, PowerShell 7 и запущенный Docker Desktop. Откройте четыре терминала. Оставьте Java-приложения работать в терминалах 2–4.

### Терминал 1. Контейнеры и проверка

```powershell
Set-Location -LiteralPath 'C:\SEMSIX\SEVEN\PKP\tamagotchi'
docker compose up -d --wait --wait-timeout 120 postgres audit-postgres rabbitmq keycloak redis
docker compose ps
./scripts/update-local-gateway-redirect.ps1
```

`postgres` хранит питомцев и Outbox, `audit-postgres` — Inbox и журнал аудита. Порты на компьютере — `5432` и `25433` соответственно. RabbitMQ принимает AMQP на `25672`; панель управления открывается на [localhost:25673](http://localhost:25673/) с учебными учётными данными `course` / `course-dev-only`.

### Терминал 2. Сервис аудита

```powershell
Set-Location -LiteralPath 'C:\SEMSIX\SEVEN\PKP\tamagotchi\audit-service'
mvn spring-boot:run
```

### Терминал 3. Сервис питомцев

```powershell
Set-Location -LiteralPath 'C:\SEMSIX\SEVEN\PKP\tamagotchi'
mvn spring-boot:run
```

### Терминал 4. Шлюз и веб-клиент

```powershell
Set-Location -LiteralPath 'C:\SEMSIX\SEVEN\PKP\tamagotchi\gateway-service'
mvn spring-boot:run
```

Вернитесь в терминал 1. Проверьте готовность аудита, сервиса питомцев и шлюза.

```powershell
foreach ($port in 29081, 29080, 29088) {
    $health = Invoke-RestMethod "http://127.0.0.1:$port/actuator/health/readiness"
    [pscustomobject]@{ Port = $port; Status = $health.status }
}
```

У всех трёх должен быть статус `UP`. Веб-клиент доступен на [localhost:28088](http://localhost:28088/).

## 2. Основной сценарий и скриншоты

Выполните этот блок один раз в терминале 1. Скрипт создаёт тестового питомца, останавливает RabbitMQ и снова запускает его. Весь вывод сохраняется в `target/pr10-report.txt`. Когда увидите `Status : OK`, выполните в том же терминале команды для четырёх снимков ниже.

```powershell
New-Item -ItemType Directory -Path './target' -Force | Out-Null
$reportLog = Join-Path (Get-Location) 'target/pr10-report.txt'
Start-Transcript -Path $reportLog
try {
    ./scripts/verify-pr10.ps1 | Format-List | Out-Host
} finally {
    Stop-Transcript
}
```

### Скриншот 1. Создание питомца при остановленном RabbitMQ

```powershell
Select-String -LiteralPath $reportLog -Pattern '^BROKER OFF' -Raw
```

Снимите команду и строку `BROKER OFF`. На ней должны быть `HTTP=201`, `PetId`, `EventId`, `Published=false` и `AuditRows=0`. Это показывает, что питомец создан, а событие сохранено в Outbox и ждёт доставки.

### Скриншот 2. Доставка после запуска RabbitMQ

```powershell
Select-String -LiteralPath $reportLog -Pattern '^RECOVERED' -Raw
```

Снимите команду и строку `RECOVERED` с тем же `EventId`, `Published=true`, `InboxRows=1` и `AuditRows=1`.

### Скриншот 3. Повторная доставка

```powershell
Select-String -LiteralPath $reportLog -Pattern '^DUPLICATES' -Raw
```

Снимите команду и строку `DUPLICATES`. На ней должны быть тот же `EventId`, `Observed=2`, `InboxRows=1` и `AuditRows=1`. Два повтора оставили одну запись аудита.

### Скриншот 4. Некорректное сообщение в DLQ

```powershell
Select-String -LiteralPath $reportLog -Pattern '^\s*(Status|DlqIncrease)\s*:' -Raw
docker compose exec -T rabbitmq rabbitmqctl list_queues name messages_ready |
    Select-String -Pattern '^tamagotchi\.audit\.dlq\.v1\s' -Raw
```

Снимите вывод обеих команд. Ожидаются `Status : OK`, `DlqIncrease : 1` и строка `tamagotchi.audit.dlq.v1` с количеством ожидающих сообщений. Это количество может быть больше единицы, если в очереди есть сообщения от предыдущих прогонов.

### Дополнительный снимок. Строки в базах

Подставьте `EventId` из результата скрипта. В базе питомцев увидите `attempt_count` и `published_at`, в базе аудита — одну запись с тем же `event_id`.

```powershell
$eventId = [guid](Read-Host '839379dc-4f8a-4ffe-80d5-8554dcea05cf')
"SELECT event_id, attempt_count, published_at FROM outbox_events WHERE event_id = '$eventId';" |
    docker compose exec -T postgres psql -U course -d tamagotchi
"SELECT a.event_id, a.pet_id, i.processed_at, a.recorded_at FROM audit_entries a JOIN processed_messages i USING (event_id) WHERE event_id = '$eventId';" |
    docker compose exec -T audit-postgres psql -U audit -d audit
```

Снимите вывод обеих SQL-команд. На снимке должны быть одинаковые `event_id`, заполненное поле `published_at` и одна строка аудита.

### Дополнительный снимок. Автоматические тесты транзакций

Выполните из корня проекта при запущенном Docker. Тесты используют временные базы PostgreSQL и проверяют откат записи питомца при ошибке Outbox, откат Inbox при ошибке аудита и конкурентную доставку дубликатов.

```powershell
mvn '-Dtest=PetOutboxIntegrationTest' test
mvn -f audit-service/pom.xml '-Dtest=PetAuditIntegrationTest' test
```

Снимите итог каждой Maven-команды с `BUILD SUCCESS`, двумя выполненными тестами и `Skipped: 0`.

## 3. Что указать в отчёте

- Сервис питомцев записывает питомца и событие в одной транзакции PostgreSQL. Издатель отправляет событие вне неё и заполняет `published_at` после подтверждения RabbitMQ и проверки маршрутизации.
- При сбое издатель повторяет публикацию с тем же `eventId`. Например, процесс может завершиться после подтверждения RabbitMQ и до записи `published_at`. Задержка повтора постепенно растёт до 30 секунд. После восстановления брокера аудит догоняет сервис питомцев, а время доставки зависит от очереди и доступности потребителя.
- Сервис аудита фиксирует Inbox и запись аудита одной локальной транзакцией. Повторная доставка допустима, а один `eventId` даёт одну запись аудита. PostgreSQL и RabbitMQ остаются отдельными системами. Стенд использует один узел RabbitMQ, без гарантий кластера и глобального порядка событий.
- Обработчик делает исходную попытку и до двух повторов, после чего RabbitMQ отправляет отклонённое сообщение в `tamagotchi.audit.dlq.v1`. Схема и маршрутизация описаны в [контракте AsyncAPI](contracts/tamagotchi-asyncapi.yaml).

## 4. Работа с DLQ

В RabbitMQ Management проверьте `x-death` у сообщения и сопоставьте его с ошибкой в терминале аудита. Для просмотра выберите режим чтения с возвратом сообщения в очередь. Исправьте причину сбоя. Корректное событие можно опубликовать повторно в `tamagotchi.events.v1` с ключом `pet.created.v1` и исходным `eventId`. После проверки записи аудита подтвердите обработку конкретного сообщения в DLQ. Сообщение с нарушенной схемой разберите и исправьте перед повторной публикацией.
