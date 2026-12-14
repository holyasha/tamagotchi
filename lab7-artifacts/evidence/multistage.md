# Задание 2. Multi-stage

| Сервис | Baseline | Alpine JRE | Изменение по округлённым размерам | Слои, до → после |
|---|---:|---:|---:|---:|
| pet-service | 1,22 GB | 444 MB | ≈ −776 MB | 13 → 8 |
| gateway-service | 1,18 GB | 438 MB | ≈ −742 MB | 13 → 8 |
| recommendation-service | 1,03 GB | 366 MB | ≈ −664 MB | 13 → 8 |
| **Всего** | **≈ 3,43 GB** | **≈ 1,248 GB** | **≈ −2,182 GB** | **39 → 24** |

Сумма полей `inspect .Size` составляет 1 201 908 747 байт у baseline и 402 089 075 байт у optimized. Docker Engine с containerd хранит образы в нескольких представлениях. `image ls`, `inspect .Size` и размеры отдельных слоёв в `history` следует сравнивать в пределах одной и той же команды. [Выводы Docker](raw/java-image-ls.txt) · [Метаданные образов](raw/java-image-inspect.txt)

Docker Engine 28.5.2, Docker Compose 2.40.3, 12 CPU и 3 753 070 592 доступных Docker байта памяти. После исправления пути копирования JAR оптимизированная сборка заняла 306 с при частично прогретом кеше. Немедленная пересборка без изменений заняла 59 с. Время первой попытки, прерванной ошибкой копирования, в итоговое время не входит. [Время первого прогона](raw/initial-wsl-build-times.txt)

Корень репозитория служит контекстом pet-service, gateway-service и recommendation-service используют свои каталоги. `.dockerignore` исключает скомпилированный `target`, служебные файлы Git, локальные `.env`, журналы и документацию. Из корневого контекста также исключены инфраструктурные конфигурации, демонстрация Go и сценарии защиты. `COPY` из builder переносит в runtime `/workspace/target/*.jar` и скомпилированный `HealthCheck`. Maven, JDK, исходники и загруженные зависимости остаются на стадии builder и могут храниться в кеше BuildKit.

```bash
docker image ls --format '{{.Repository}}:{{.Tag}} {{.Size}}' --filter 'reference=tamagotchi/*:*'
docker image history --no-trunc tamagotchi/pet:optimized
docker run --rm --entrypoint sh tamagotchi/pet:optimized -ec 'java -version; ! command -v mvn; ! command -v javac; test ! -e /workspace/src'
bash scripts/lab7-measure.sh optimized --build
```

В оптимизированном Dockerfile используется exec-форма `ENTRYPOINT`, а Compose запускает контейнер с `init: true`. JVM получает сигнал остановки. Крупнейшие слои итогового pet-service содержат JRE (165 MB), прикладной JAR (78,7 MB) и пакеты Alpine из Temurin (44 MB). Слои на 308 MB и 232 MB из baseline отсутствуют в runtime. [История pet-service](raw/history-tamagotchi-pet-optimized.txt) · [Проверка состава](raw/optimized-security.txt)

| Сервис | Остановка baseline | Остановка multi-stage |
|---|---:|---:|
| pet-service | 1,63 с | 2,64 с |
| gateway-service | 3,24 с | 2,97 с |
| recommendation-service | 1,11 с | 0,98 с |
| **Сумма последовательных остановок** | **5,98 с** | **6,59 с** |

Каждый процесс завершился быстрее 10 с. Pet-service прибавил 1,01 с в этом прогоне, поэтому ускорение остановки всей системы не подтверждается. [Записи `stop`](raw/)
