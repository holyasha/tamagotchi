# Практическая работа № 9. Запуск и проверка «Тамагочи»

Проверяем `GET /api/pets/{id}/recommendation` в основном проекте. Описание защиты и результаты тестов собраны в [отчёте](../../README-PR9.md).

## 1. Запуск стенда

Понадобятся JDK 21, Maven, PowerShell 7 и запущенный Docker Desktop. Откройте четыре окна или вкладки PowerShell и выполняйте блоки по порядку. Терминал 1 понадобится дальше для проверок. В терминалах 2–4 оставьте `mvn spring-boot:run` работать.

### Терминал 1. Docker и команды проверки

Выполните из корня проекта.

```powershell
Set-Location -LiteralPath 'C:\SEMSIX\SEVEN\PKP\tamagotchi'
docker compose up -d postgres keycloak redis toxiproxy otel-collector
docker compose ps
Invoke-RestMethod http://localhost:8085/realms/tamagotchi/.well-known/openid-configuration |
    Select-Object issuer
```

Дождитесь статуса `healthy` у PostgreSQL и Redis. Команда проверки Keycloak должна показать `http://localhost:8085/realms/tamagotchi` в поле `issuer`. Если Keycloak ещё загружается, повторите последнюю команду после паузы.

В том же терминале обновите настройки уже запущенных контейнеров. Скрипт регистрирует новый адрес шлюза в существующем realm Keycloak. Toxiproxy перечитает конфигурацию при перезапуске, если в нём остался старый адрес сервиса рекомендаций.

```powershell
./scripts/update-local-gateway-redirect.ps1
$proxy = Invoke-RestMethod http://localhost:8474/proxies/recommendation -UserAgent 'tamagotchi-pr9'
if ($proxy.upstream -ne 'host.docker.internal:28083') {
    docker compose restart toxiproxy
}
```

### Терминал 2. Сервис рекомендаций

```powershell
Set-Location -LiteralPath 'C:\SEMSIX\SEVEN\PKP\tamagotchi\recommendation-service'
mvn spring-boot:run
```

Дождитесь строки `Started RecommendationServiceApplication`. Порт сервиса — `28083`, порт проверки готовности — `29083`.

### Терминал 3. Сервис питомцев

```powershell
Set-Location -LiteralPath 'C:\SEMSIX\SEVEN\PKP\tamagotchi'
mvn spring-boot:run
```

Это основное приложение, его `pom.xml` лежит в корне проекта. Дождитесь строки `Started TamagotchiApplication`. Порт API — `28080`, порт метрик и проверки готовности — `29080`.

### Терминал 4. Шлюз и веб-клиент

```powershell
Set-Location -LiteralPath 'C:\SEMSIX\SEVEN\PKP\tamagotchi\gateway-service'
mvn spring-boot:run
```

Дождитесь строки `Started GatewayServiceApplication`. Порт веб-клиента — `28088`, порт проверки готовности — `29088`.

### Вернитесь в терминал 1. Проверка готовности

Выполните из корня проекта.

```powershell
foreach ($port in 29083, 29080, 29088) {
    $health = Invoke-RestMethod "http://localhost:$port/actuator/health/readiness"
    [pscustomobject]@{ Port = $port; Status = $health.status }
}
./scripts/set-diagnostic-mode.ps1 -Mode NORMAL
```

Если PowerShell сообщает, что `set-diagnostic-mode.ps1` не подписан после скачивания проекта, выполните `Unblock-File -LiteralPath 'scripts/set-diagnostic-mode.ps1'` из корня и повторите команду с `-Mode NORMAL`.

Ожидаемый статус на всех трёх портах — `UP`. Если готовность есть, а рекомендации сразу деградируют, проверьте Toxiproxy. Прокси `recommendation` должен быть включён, его upstream — `host.docker.internal:28083`, список `toxics` — пустой.

```powershell
Invoke-RestMethod http://localhost:8474/proxies/recommendation -UserAgent 'tamagotchi-pr9' |
    Select-Object name, enabled, upstream, toxics
```

### Prometheus и Grafana при необходимости

Для работы № 9 метрики доступны напрямую на порту `29080`. Если нужны Prometheus и Grafana, запустите их из корня в терминале 1. Prometheus по умолчанию доступен на [порту 19090](http://localhost:19090/). Перезапуск позволяет уже существующему контейнеру перечитать адреса приложений.

```powershell
Set-Location -LiteralPath 'C:\SEMSIX\SEVEN\PKP\tamagotchi'
docker compose up -d prometheus grafana
docker compose restart prometheus
```

## 2. Штатный ответ

1. Откройте [веб-клиент](http://localhost:28088/) и войдите через Keycloak под локальной учебной учётной записью `editor` с паролем `editor`.
2. Откройте список питомцев. Если список пуст, создайте питомца через форму на той же странице.
3. Откройте DevTools → Console на странице веб-клиента. Выполните блок и оставьте вкладку открытой для остальных шагов.

```javascript
globalThis.pr9 = {
  async get(path) {
    const response = await fetch(path, {
      cache: 'no-store',
      headers: { Accept: 'application/json' }
    });
    return { status: response.status, body: await response.json() };
  }
};
pr9.id = (await pr9.get('/api/pets')).body[0].id;
pr9.card = `/api/pets/${pr9.id}`;
pr9.recommendation = `${pr9.card}/recommendation`;
console.log(await pr9.get(pr9.recommendation));
```

Для метрик объявите функцию в терминале из корня. Вызывайте её в том же окне после каждого этапа.

```powershell
function Show-Pr9Metrics {
    (Invoke-WebRequest http://localhost:29080/actuator/prometheus).Content -split '\r?\n' |
        Where-Object { $_ -match '^pet_recommendation_(breaker_state|breaker_transitions_total|bulkhead_available|results_total|attempts_total)\b' }
}
Show-Pr9Metrics
```

**Скриншот 1. Штатное чтение.** Разверните ответ в консоли браузера. В кадре должны быть HTTP 200, непустой `recommendations`, `degraded: false`, `reason: null`. В терминале зафиксируйте `pet_recommendation_breaker_state{state="closed"}` со значением `1` и четыре свободных слота `pet_recommendation_bulkhead_available`.

## 3. Сбой и независимые маршруты

Включите диагностический режим, в котором recommendation-service отвечает 503.

```powershell
./scripts/set-diagnostic-mode.ps1 -Mode FAIL -Seconds 90
```

Сразу запустите блок в консоли браузера. Он отправляет запросы до открытия выключателя, затем проверяет список, карточку и неверный UUID в том же окне сбоя.

```javascript
{
  const attempts = [];
  for (let number = 1; number <= 12; number++) {
    const { status, body } = await pr9.get(pr9.recommendation);
    attempts.push({ number, status, degraded: body.degraded, reason: body.reason });
    if (body.reason === 'CIRCUIT_OPEN') break;
  }
  console.table(attempts);
  const paths = ['/api/pets', pr9.card, '/api/pets/invalid-uuid/recommendation'];
  console.table(await Promise.all(paths.map(async path => ({
    path,
    status: (await pr9.get(path)).status
  }))));
}
```

При старте с одним успешным запросом первые четыре операции в `FAIL` вернут `DEPENDENCY_UNAVAILABLE`, следующая — `CIRCUIT_OPEN`. При наличии предыдущих обращений число операций может отличаться. Оба ответа приходят с HTTP 200 и `degraded=true`. Список и карточка отвечают 200, маршрут с неверным UUID — 400. После сценария ещё раз выполните `Show-Pr9Metrics`.

**Скриншот 2. Сбой и изоляция.** Снимите обе таблицы в консоли. В кадре должны быть `DEPENDENCY_UNAVAILABLE`, `CIRCUIT_OPEN` и статусы `200`, `200`, `400` для трёх проверенных маршрутов.

**Скриншот 3. Метрики при открытом выключателе.** Снимите терминал с `pet_recommendation_breaker_state{state="open"} 1.0`, переходом `CLOSED → OPEN` и счётчиками результатов для двух причин деградации. Автоматический переход по таймеру отключён, поэтому метрики можно снять, пока нет новых запросов рекомендаций.

## 4. Восстановление

Верните штатный режим и дождитесь завершения 10-секундной паузы выключателя.

```powershell
./scripts/set-diagnostic-mode.ps1 -Mode NORMAL
Start-Sleep -Seconds 11
```

В браузере выполните один пробный запрос.

```javascript
console.log(await pr9.get(pr9.recommendation));
```

**Скриншот 4. `HALF_OPEN`.** Сразу выполните `Show-Pr9Metrics`. В кадре должны быть `pet_recommendation_breaker_state{state="half_open"} 1.0` и переход `OPEN → HALF_OPEN`. Первый пробный запрос уже вернул рекомендации.

Повторите браузерную команду ещё один раз и снимите метрики после второго ответа.

**Скриншот 5. Восстановление.** Снимите ответ с HTTP 200, `degraded: false`, `reason: null` и метрики `state="closed"` со значением `1` и переход `HALF_OPEN → CLOSED`.

## 5. Ограничение параллельных запросов

В терминале включите задержку ответа на 750 мс.

```powershell
./scripts/set-diagnostic-mode.ps1 -Mode SLOW -Seconds 90
```

В браузере одновременно отправьте пять запросов рекомендаций и один запрос списка питомцев.

```javascript
{
  const paths = [...Array(5).fill(pr9.recommendation), '/api/pets'];
  console.table(await Promise.all(paths.map(async (path, index) => {
    const { status, body } = await pr9.get(path);
    return { number: index + 1, path, status, reason: body.reason ?? null };
  })));
}
```

Хотя бы один из пяти запросов рекомендаций должен получить `CAPACITY_LIMIT`, а список питомцев — HTTP 200. Если все вызовы успели разойтись во времени, повторите блок. `Show-Pr9Metrics` после серии показывает накопительный счётчик `pet_recommendation_results_total{outcome="CAPACITY_LIMIT"}`. Число свободных слотов возвращается к четырём после завершения запросов. Автотест ниже удерживает четыре вызова одновременно и проверяет, что в этот момент свободных слотов ноль.

**Скриншот 6. Bulkhead.** Снимите таблицу с `CAPACITY_LIMIT` и HTTP 200 для `/api/pets`. Добавьте показания счётчика `outcome="CAPACITY_LIMIT"` из терминала.

Верните штатный режим.

```powershell
./scripts/set-diagnostic-mode.ps1 -Mode NORMAL
```

## 6. Негативная проверка и автотесты

Неверный UUID уже проверен во время сбоя на шаге 3. Чтобы вручную проверить запрос без токена, подставьте UUID питомца и обратитесь к pet-service напрямую.

```powershell
$petId = 'aec76e26-790a-411d-828a-87cbfc3ff6da'
(Invoke-WebRequest "http://localhost:28080/api/pets/$petId/recommendation" -SkipHttpErrorCheck).StatusCode
```

Ожидаемый статус — 401. Автотесты также проверяют 403 при отсутствии нужной роли, 404 для отсутствующего питомца, число внешних вызовов при `OPEN`, восстановление и освобождение слотов. Запустите их из корня репозитория. Для этой команды Docker не требуется.

```powershell
mvn '-Dtest=RecommendationResilienceTest,HttpFailuresTest,TimeBudgetTest' test
```

**Скриншот 7. Проверки ошибок и автотесты.** Снимите `401` и итог Maven с `Tests run: 8, Failures: 0, Errors: 0, Skipped: 0` и `BUILD SUCCESS`. На снимке шага 3 уже видна проверка `400`.

По окончании оставьте режим `NORMAL`. Если учебный стенд больше не нужен, завершите приложения в их терминалах через `Ctrl+C` и выполните `docker compose stop`.
