#!/usr/bin/env bash
set -euo pipefail
cd -- "$(dirname -- "$0")/.."

variant=${1:-optimized}
if [[ $variant != baseline && $variant != optimized ]]; then
    printf 'Использование: bash scripts/lab7-measure.sh [baseline|optimized] [--build]\n' >&2
    exit 2
fi
compose=(docker compose --env-file "${LAB_ENV_FILE:-.env.lab}" -f "compose.lab.$variant.yaml")
services=(pet-service gateway-service recommendation-service)
out="evidence/raw/$variant-$(date -u +%Y%m%dT%H%M%SZ)"
mkdir -p "$out"
printf 'Запись замеров в %s\n' "$out"
docker version --format '{{.Server.Version}}' > "$out/docker-version.txt"
docker compose version >> "$out/docker-version.txt"
docker info --format '{{.NCPU}} CPU; {{.MemTotal}} bytes RAM' >> "$out/docker-version.txt"

if [[ ${2:-} == --build ]]; then
    for mode in cold cached; do
        flags=()
        if [[ $mode == cold ]]; then flags+=(--no-cache); fi
        started=$SECONDS
        for service in "${services[@]}"; do
            "${compose[@]}" --progress plain build "${flags[@]}" "$service" \
                > "$out/build-$mode-$service.log" 2>&1
        done
        printf 'build %s %s s\n' "$mode" "$(( SECONDS - started ))" | tee -a "$out/times.txt"
    done
fi

for image in pet gateway recommendation; do
    ref="tamagotchi/$image:$variant"
    docker image ls --format '{{.Repository}}:{{.Tag}} {{.Size}}' --filter "reference=$ref"
    docker image inspect "$ref" --format '{{index .RepoTags 0}} {{.Size}} bytes {{len .RootFS.Layers}} layers UID={{.Config.User}}'
    docker image history --no-trunc --format '{{.Size}} {{.CreatedBy}}' "$ref" > "$out/history-$image.txt"
done | tee "$out/images.txt"

/usr/bin/time -p -o "$out/start-time.txt" "${compose[@]}" up -d --no-build --wait --wait-timeout 600 \
    > "$out/start.log" 2>&1
"${compose[@]}" ps | tee "$out/containers.txt"
bash scripts/lab7-scenario.sh "$variant" | tee "$out/scenario.txt"

sleep 10
mapfile -t ids < <("${compose[@]}" ps -q "${services[@]}")
docker stats --no-stream --format '{{.Name}} {{.MemUsage}} {{.MemPerc}}' "${ids[@]}" | tee "$out/memory.txt"

if [[ $variant == optimized ]]; then
    for service in "${services[@]}"; do
        printf '\n%s\n' "$service"
        id=$("${compose[@]}" ps -q "$service")
        docker inspect "$id" --format 'user={{.Config.User}} readOnly={{.HostConfig.ReadonlyRootfs}} memory={{.HostConfig.Memory}} OOMKilled={{.State.OOMKilled}}'
        "${compose[@]}" exec -T "$service" sh -ec '
            id
            stat -c "%u:%g %n" /app/app.jar
            ! command -v mvn && ! command -v javac && test ! -e /workspace/src
            java -XshowSettings:system -XX:ActiveProcessorCount=1 -Xmx24m -version 2>&1 | grep -E "Provider:|Memory Limit:|Memory & Swap Limit:"
        '
    done | tee "$out/security.txt"
fi

for service in gateway-service pet-service recommendation-service; do
    /usr/bin/time -p -o "$out/stop-$service.txt" "${compose[@]}" stop -t 15 "$service"
done
