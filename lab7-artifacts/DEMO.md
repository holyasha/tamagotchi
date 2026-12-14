# Демонстрация лабораторной № 7

Запускайте команды в Bash из корня проекта в Ubuntu. Для повторной сборки нужны Docker Engine с Compose и BuildKit, Python 3, `curl` и доступ к реестрам образов и Maven Central. Для обоих вариантов Java используется один локальный порт `18088`. При переключении стендов сначала выполните `down` для предыдущего варианта. Именованные тома сохранятся.

## Подготовка перед защитой

```bash
docker version --format '{{.Server.Version}}'
docker compose version
bash scripts/lab7-init.sh

docker compose --env-file .env.lab -f compose.lab.baseline.yaml build
docker compose --env-file .env.lab -f compose.lab.optimized.yaml build
```

Скрипт подготовки создаёт `.env.lab` с отдельными случайными паролями. Если файл уже есть, команда сохраняет его. Используйте тот же файл при повторных запусках с прежними томами PostgreSQL и Keycloak. Для демонстрации на другой машине сценарий подготовки создаст новые пароли.

## Сравнение образов

```bash
docker image ls --format '{{.Repository}}:{{.Tag}} {{.Size}}' --filter 'reference=tamagotchi/*:*'
docker image history tamagotchi/pet:baseline
docker image history tamagotchi/pet:optimized
docker image inspect tamagotchi/pet:optimized --format '{{.Config.User}} {{len .RootFS.Layers}}'
```

По `history` покажите, в какой стадии хранятся Maven и JDK, и какие файлы `COPY --from=builder` переносит в runtime. Для эксперимента с зависимостями откройте Dockerfile и сопоставьте порядок `COPY pom.xml`, `dependency:go-offline` и `COPY src` с `CACHED` в выводе BuildKit.

## Сквозная проверка и отказ

```bash
docker compose --env-file .env.lab -f compose.lab.baseline.yaml up -d --no-build --wait --wait-timeout 600
bash scripts/lab7-scenario.sh baseline
docker compose --env-file .env.lab -f compose.lab.baseline.yaml down

docker compose --env-file .env.lab -f compose.lab.optimized.yaml up -d --no-build --wait --wait-timeout 600
docker compose --env-file .env.lab -f compose.lab.optimized.yaml ps
bash scripts/lab7-scenario.sh optimized --fault
```

Сценарий выполняет вход в Keycloak, проверяет сессию в gateway, создаёт питомца, запрашивает рекомендации и выводит журналы по идентификатору питомца. Вариант `--fault` временно останавливает `recommendation-service`, проверяет, что чтение питомца остаётся доступным, и повторяет запрос после восстановления. В браузере используйте `http://tamagotchi.localhost:18088` и пользователя `editor` с локальным паролем `LAB_EDITOR_PASSWORD`.

```bash
docker compose --env-file .env.lab -f compose.lab.optimized.yaml exec -T pet-service id
docker compose --env-file .env.lab -f compose.lab.optimized.yaml exec -T pet-service stat -c '%u:%g %n' /app/app.jar
cid=$(docker compose --env-file .env.lab -f compose.lab.optimized.yaml ps -q pet-service)
docker inspect "$cid" --format 'readOnly={{.HostConfig.ReadonlyRootfs}} memory={{.HostConfig.Memory}} OOMKilled={{.State.OOMKilled}}'
```

## Повторение замеров

```bash
# Выполнять по очереди, запуская down между двумя стендами
bash scripts/lab7-measure.sh baseline --build
docker compose --env-file .env.lab -f compose.lab.baseline.yaml down
bash scripts/lab7-measure.sh optimized --build
bash scripts/lab7-cache.sh
bash scripts/lab7-runtime.sh
bash scripts/lab7-go.sh
```

Каждый скрипт замеров пишет новый запуск в `evidence/raw/`. Замеры `--build` используют `--no-cache` для сборочных слоёв и оставляют скачанные базовые образы в Docker. Для короткой демонстрации кеша выполните `bash scripts/lab7-cache.sh --quick`. Для сопоставимых чисел запускайте один эксперимент за раз и фиксируйте конфигурацию машины.

После демонстрации остановите лабораторный стенд.

```bash
docker compose --env-file .env.lab -f compose.lab.optimized.yaml down
```
