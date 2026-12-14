# Задание 1. Baseline

Наивные Dockerfile пакуют приложение в одной стадии Maven + JDK. Корневой контекст используется для pet-service, отдельные каталоги используются для gateway-service и recommendation-service.

| Образ | `docker image ls` | `inspect .Size`, байт | Слои RootFS |
|---|---:|---:|---:|
| `tamagotchi/pet:baseline` | 1,22 GB | 436 422 255 | 13 |
| `tamagotchi/gateway:baseline` | 1,18 GB | 416 919 332 | 13 |
| `tamagotchi/recommendation:baseline` | 1,03 GB | 348 567 160 | 13 |
| **Сумма** | **≈ 3,43 GB** | **1 201 908 747** | **39** |

[Вывод image ls](raw/java-image-ls.txt) · [Вывод inspect](raw/java-image-inspect.txt)

```bash
docker image inspect tamagotchi/pet:baseline --format '{{.Size}} bytes {{len .RootFS.Layers}} layers'
docker image history --no-trunc tamagotchi/pet:baseline --format '{{.Size}} {{.CreatedBy}}'
bash scripts/lab7-measure.sh baseline --build
```

| Три крупнейших слоя pet-service | Размер | Содержимое |
|---|---:|---|
| `RUN … BINARY_URL=…` из Temurin | 308 MB | Установка полного JDK в `/opt/java/openjdk` |
| `RUN mvn … package && … javac …` | 232 MB | Maven-кеш, JAR и класс healthcheck |
| `ADD … in /` из Ubuntu | 87,6 MB | Корневая файловая система Ubuntu |

Слой `COPY . .` добавил 881 kB исходников и других файлов контекста. [История pet-service](raw/history-tamagotchi-pet-baseline.txt)

Во втором прогоне из готовых образов время до `healthy` у всех семи сервисов составило **108,47 с**. Постоянные тома сохранились после первого прерванного запуска. Через gateway сквозной сценарий подтвердил вход (`200`), создание питомца (`201`) и три рекомендации (`200`). [Время](raw/baseline-start-time.txt) · [Статусы](raw/baseline-ps.txt) · [Ответы и журналы](raw/baseline-scenario.txt)

| Сервис | Память в покое | `docker compose stop -t 15` |
|---|---:|---:|
| pet-service | 360,5 MiB | 1,63 с |
| gateway-service | 317,5 MiB | 3,24 с |
| recommendation-service | 218,8 MiB | 1,11 с |
| **Сумма** | **896,8 MiB** | **5,98 с** |

Один снимок `docker stats` через 10 секунд после сквозного запроса. Время остановки измерено по одному контейнеру за раз. [Память](raw/baseline-memory.txt) · [Артефакты времени](raw/)

Холодная сборка трёх Java-образов с `--no-cache` заняла 290,67 с. Базовые образы были доступны в Docker. После прогрева окончательного контекста повторная сборка без изменений заняла 11,29 с и дала девять шагов `CACHED`. Промежуточный прогон с изменениями в контексте вызвал повторную сборку и не входит в этот результат. [Холодная сборка](raw/final-builds/baseline-cold-time.txt) · [Повторная сборка](raw/final-builds/baseline-unchanged-time.txt) · [BuildKit CACHED](raw/final-builds/baseline-unchanged.log)
