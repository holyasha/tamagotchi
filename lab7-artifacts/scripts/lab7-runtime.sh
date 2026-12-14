#!/usr/bin/env bash
set -euo pipefail
cd -- "$(dirname -- "$0")/.."

env_file=${LAB_ENV_FILE:-.env.lab}
compose=(docker compose --env-file "$env_file" -f compose.lab.optimized.yaml)
out="evidence/raw/runtime-$(date -u +%Y%m%dT%H%M%SZ)"
mkdir -p "$out"
tmp=$(mktemp -d)
container=''
cleanup() {
    if [[ -n $container ]]; then docker rm -f "$container" >/dev/null || true; fi
    rm -f -- "$tmp/override.yaml"
    rmdir -- "$tmp"
}
trap cleanup EXIT

"${compose[@]}" up -d --wait --wait-timeout 600 entry keycloak postgres redis
exec > >(tee "$out/results.txt") 2>&1
printf 'Лимит памяти каждого runtime-контейнера 512 MiB\n'
for service in pet-service recommendation-service; do
    name=${service%-service}
    context=.
    port=8080
    if [[ $name == recommendation ]]; then
        context=recommendation-service
        port=8083
    fi

    for variant in alpine jammy distroless; do
        case $variant in
            alpine) runtime=eclipse-temurin:21-jre-alpine; uid=10001 ;;
            jammy) runtime=eclipse-temurin:21-jre-jammy; uid=10001 ;;
            distroless) runtime=gcr.io/distroless/java21-debian12:nonroot; uid=65532 ;;
        esac
        image="tamagotchi/$name:runtime-$variant"
        for attempt in 1 2 3; do
            build_log="$out/build-$name-$variant-$attempt.log"
            if docker build --progress plain --build-arg "RUNTIME_IMAGE=$runtime" --build-arg "APP_UID=$uid" \
                    -t "$image" "$context" > "$build_log" 2>&1; then
                break
            fi
            tail -15 "$build_log" >&2
            if [[ $attempt == 3 ]] || ! grep -qiE 'TLS handshake timeout|i/o timeout|connection reset|unexpected EOF' "$build_log"; then
                exit 1
            fi
            sleep "$(( attempt * 5 ))"
        done
        docker image ls --format '{{.Repository}}:{{.Tag}} {{.Size}}' --filter "reference=$image"
        docker image inspect "$image" --format 'size_bytes={{.Size}} layers={{len .RootFS.Layers}} UID={{.Config.User}}'
        printf 'services:\n  %s:\n    image: %s\n    mem_limit: 512m\n' "$service" "$image" > "$tmp/override.yaml"

        started=$SECONDS
        container=$("${compose[@]}" -f "$tmp/override.yaml" run -d --no-deps -p "127.0.0.1::$port" "$service")
        addr=$(docker port "$container" "$port/tcp")
        until curl -fsS --noproxy '*' --max-time 3 "http://$addr/readyz"; do
            if (( SECONDS - started >= 180 )) || [[ $(docker inspect "$container" --format '{{.State.Running}}') != true ]]; then
                docker inspect "$container" --format 'status={{.State.Status}} OOMKilled={{.State.OOMKilled}}'
                docker logs "$container"
                exit 1
            fi
            sleep 0.3
        done 2> /dev/null
        printf '\nfirst_readiness=%s s\n' "$(( SECONDS - started ))"
        sleep 10
        docker stats --no-stream --format 'idle_memory={{.MemUsage}}' "$container"
        for attempt in {1..30}; do
            if [[ $(docker inspect "$container" --format '{{.State.Health.Status}}') == healthy ]]; then break; fi
            sleep 1
        done
        docker inspect "$container" --format 'Docker-health={{.State.Health.Status}} user={{.Config.User}}'
        if docker exec "$container" sh -c 'id'; then printf 'shell=available\n'; else printf 'shell=unavailable\n'; fi
        case $variant in
            alpine) packages=/lib/apk/db/installed; pattern='^P:' ;;
            jammy) packages=/var/lib/dpkg/status; pattern='^Package:' ;;
            distroless) packages=/var/lib/dpkg/status.d; pattern='^Package:' ;;
        esac
        if count=$(docker cp "$container:$packages" - 2>/dev/null | tar -xO | grep -c "$pattern"); then
            printf 'os_packages=%s\n' "$count"
        else
            printf 'os_packages=metadata-unavailable\n'
        fi
        docker stop "$container" >/dev/null
        docker rm "$container" >/dev/null
        container=''
    done
done

printf 'services:\n  pet-service:\n    image: tamagotchi/pet:runtime-distroless\n    mem_limit: 512m\n' > "$tmp/override.yaml"
container=$("${compose[@]}" -f "$tmp/override.yaml" run -d --no-deps \
    -e TAMAGOTCHI_DB_URL=jdbc:postgresql://missing-database.invalid:5432/tamagotchi pet-service)
for attempt in {1..120}; do
    if docker logs "$container" > "$out/diagnostic-full.log" 2>&1 &&
            grep -iE 'UnknownHostException|missing-database\.invalid' "$out/diagnostic-full.log" > "$out/diagnostic.txt"; then
        break
    fi
    sleep 1
done
test -s "$out/diagnostic.txt"
docker inspect "$container" --format 'user={{.Config.User}} running={{.State.Running}} health={{.State.Health.Status}}' >> "$out/diagnostic.txt"
