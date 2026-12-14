# Go. Пять вариантов образа

Исходник `go-demo/` взят из архива преподавателя `09 - Docker_6_multi_stage.zip`. SHA-256 архива `1b446b5dd738b64d83c63dea5e038bd88d763822540a6eafabbcc31a12a208c`. Архив содержит Gin-сервис с `/health`, `/ready`, `/metrics` и graceful shutdown по SIGTERM. [Исходный архив](https://disk.yandex.ru/d/rLCTvj3qek_syA)

| Вариант | Базовая среда | `docker image ls` | Слои | Сборка | Shell | Пользователь |
|---|---|---:|---:|---:|---|---|
| v1 | `golang:1.24` | 1,92 GB | 12 | 216 с | Есть в базе SDK | По умолчанию |
| v2 | `golang:1.24-alpine3.20` | 998 MB | 10 | 111 с | Есть в базе SDK | По умолчанию |
| v3 | `alpine:3.20` | 32,8 MB | 5 | 196 с | Есть | `uid=100`, `gid=101` |
| v4 | `scratch` | 20,7 MB | 4 | 10 с | `sh` отсутствует | `appuser` |
| v5 | Distroless `static-debian12:nonroot` | 24,8 MB | 13 | 16 с | `sh` отсутствует | `65532:65532` |

Здесь порядок замеров `v3 → v4 → v5 → v2 → v1`. BuildKit переиспользовал общий builder, поэтому времена зависят и от кеша. Для v3, v4 и v5 все три HTTP-проверки вернули `200`. Логи содержат `Shutting down server` и `Server exiting` после `docker stop`. [Замеры](raw/go-20261210T163014Z/results.txt) · [v3](raw/go-20261210T163014Z/verified-v3.txt) · [v4](raw/go-20261210T163014Z/verified-v4.txt) · [v5](raw/go-20261210T163014Z/verified-v5.txt)

```bash
bash scripts/lab7-go.sh
```

Измеренный размер v4 примерно в 93 раза меньше v1. Первый прогон v1 прервался при загрузке базового образа из-за потери связи с BuildKit. Таблица содержит результаты завершённого прогона после восстановления Docker. [Первый прогон Go](raw/go-20261210T160901Z/build-v1.log)
