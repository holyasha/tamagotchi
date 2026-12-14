# Задание 5. Надёжный запуск

Для Java, Keycloak, Nginx, PostgreSQL и Redis заданы проверки состояния. В `depends_on` используются условия `service_healthy`. PostgreSQL, Redis и Keycloak хранят данные в именованных томах. При воспроизведении `down` сохраняет эти тома.

```bash
docker compose --env-file .env.lab -f compose.lab.optimized.yaml up -d --wait --wait-timeout 600
docker compose --env-file .env.lab -f compose.lab.optimized.yaml ps
bash scripts/lab7-scenario.sh optimized --fault
```

В оптимизированном прогоне все семь контейнеров достигли `healthy` за 126,97 с. При сквозной проверке gateway подтвердил вход пользователя `editor` (`200`), создал питомца (`201`) и вернул рекомендации (`200`). [Статусы](raw/optimized-ps.txt) · [Время старта](raw/optimized-start-time.txt)

После остановки recommendation-service чтение питомца из PostgreSQL сохранило `200`, а запрос рекомендаций вернул `500` за 0,669 с. Журнал pet-service подтверждает тайм-аут соединения с recommendation-service. Это частичный отказ, при котором API питомцев доступен, а клиент рекомендаций исчерпывает попытки. После запуска зависимости Docker снова показал `healthy`, и запрос для того же питомца вернул `200` за 0,568 с. Записи pet-service и recommendation-service связываются по `request_id`. [Сценарий и журналы](raw/optimized-scenario.txt)

URL issuer сохраняется одинаковым для браузера и Java. Получение токенов, ключей JWKS и профиля выполняется по внутреннему адресу `keycloak:8080`. Nginx журналирует путь без параметров запроса.

Docker healthcheck записывает состояние контейнера. Compose может дождаться healthy при старте зависимости. Оркестратор использует readiness для управления трафиком, liveness для перезапуска контейнера и startup probe для защиты медленного старта от преждевременных проверок.
