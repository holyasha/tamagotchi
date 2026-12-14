#!/usr/bin/env bash
set -euo pipefail
cd -- "$(dirname -- "$0")/.."

out="evidence/raw/go-$(date -u +%Y%m%dT%H%M%SZ)"
mkdir -p "$out"
go_alpine=${GO_ALPINE:-golang:1.24-alpine3.20}
variants=("$@")
if (( ${#variants[@]} == 0 )); then variants=(v1 v2 v3 v4 v5); fi
printf 'Go Alpine builder = %s\n' "$go_alpine" | tee "$out/results.txt"

for variant in "${variants[@]}"; do
    case $variant in
        v1|v2|v3|v4|v5) ;;
        *) printf 'Неизвестный вариант %s\n' "$variant" >&2; exit 2 ;;
    esac
    file=Dockerfile
    args=()
    if [[ $variant != v1 ]]; then
        file=Dockerfile.alpine
        args+=(--build-arg "GO_ALPINE=$go_alpine")
    fi
    image="go-service:$variant"
    start=$SECONDS
    docker build --progress plain --target "$variant" -f "go-demo/$file" -t "$image" \
        "${args[@]}" go-demo >"$out/build-$variant.log" 2>&1 || { tail -40 "$out/build-$variant.log"; exit 1; }
    printf '%s build %d s\n' "$variant" "$(( SECONDS - start ))" | tee -a "$out/results.txt"
    docker image ls --format '{{.Repository}}:{{.Tag}} {{.Size}}' --filter "reference=$image" | tee -a "$out/results.txt"
    docker image inspect "$image" --format 'size_bytes={{.Size}} layers={{len .RootFS.Layers}} user={{.Config.User}}' | tee -a "$out/results.txt"
done

for variant in "${variants[@]}"; do
    if [[ $variant == v1 || $variant == v2 ]]; then continue; fi
    (
        id=$(docker run -d -p 127.0.0.1::8080 "go-service:$variant")
        trap 'docker container rm -f "$id" >/dev/null' EXIT
        addr=$(docker port "$id" 8080/tcp)
        for attempt in {1..30}; do
            if curl -fsS --noproxy '*' "http://$addr/ready" >/dev/null 2>&1; then break; fi
            sleep 0.3
        done
        for endpoint in health ready metrics; do
            printf 'curl /%s → ' "$endpoint"
            curl --fail-with-body --silent --show-error --noproxy '*' -w ' HTTP %{http_code}\n' "http://$addr/$endpoint"
        done
        if [[ $variant == v3 ]]; then
            docker exec "$id" id
        elif docker exec "$id" sh -c 'printf "shell present\n"'; then
            printf 'Неожиданно найден shell в %s\n' "$variant" >&2
            exit 1
        fi
        docker stop "$id" >/dev/null
        docker logs "$id"
    ) 2>&1 | tee "$out/run-$variant.txt"
done
