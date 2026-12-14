# Задание 4. Безопасный запуск

Три Java-образа содержат `USER 10001:10001`. Dockerfile передаёт этот UID и GID при копировании JAR. Для Java-контейнеров Compose включает `read_only`, `no-new-privileges`, `init`, ограничение 256 MiB и tmpfs для `/tmp`. Лог-файлы приложений направляются в `/tmp`, а стандартный поток остаётся доступен через `docker compose logs`.

В `.env.lab` хранятся пароль PostgreSQL, пароль администратора Keycloak, OAuth-секреты клиентов gateway и pet-service и пароль демонстрационного пользователя. Compose передаёт значения во время запуска. `.gitignore` и `.dockerignore` исключают `.env.lab`. Проверка пяти сгенерированных значений в `history`, `inspect` и конфигурационных ресурсах JAR дала ноль совпадений для каждого из трёх оптимизированных образов. [Проверка секретов](raw/optimized-secret-check.txt)

```bash
bash scripts/lab7-security.sh
bash scripts/lab7-measure.sh optimized
```

| Сервис | UID:GID процесса и JAR | Read-only | Лимит JVM | Память в покое | OOMKilled |
|---|---|---|---|---:|---|
| pet-service | 10001:10001 | `true` | 256 MiB | 231,1 MiB | `false` |
| gateway-service | 10001:10001 | `true` | 256 MiB | 236,4 MiB | `false` |
| recommendation-service | 10001:10001 | `true` | 256 MiB | 168,4 MiB | `false` |

Контейнерный лимит во всех трёх случаях равен 268 435 456 байтам. Java подтвердила `cgroupv2` и видимый лимит `256.00M`. Проверка внутри контейнеров подтвердила отсутствие `mvn`, `javac` и `/workspace/src`. Суммарная память процессов в покое составила 635,9 MiB по одному снимку `docker stats` через 10 секунд после сквозного запроса. [Вывод команд](raw/optimized-security.txt) · [Память](raw/optimized-memory.txt)

В отдельном прогоне runtime-матрицы pet-service завершился при старте с `OOMKilled=true`. Поэтому в итоговых Dockerfile доля heap уменьшена с 70% до 55%, для приложения задано два активных процессора, а для процесса healthcheck — один процессор и heap до 24 MiB. Ограничение контейнера осталось 256 MiB. Таблица выше относится к первому успешному прогону и отдельно от повторных измерений после настройки. [Запись OOM](raw/runtime-before-tuning.txt)
