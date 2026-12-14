#!/usr/bin/env bash
set -euo pipefail
cd -- "$(dirname -- "$0")/.."

out="$PWD/evidence/raw/cache-$(date -u +%Y%m%dT%H%M%SZ)"
mkdir -p "$out"
tmp=$(mktemp -d)
trap 'rm -rf -- "$tmp"' EXIT
mkdir "$tmp/original" "$tmp/context"
cp -a Dockerfile .dockerignore pom.xml src docker "$tmp/original/"
printf '# Исходная версия README\n' > "$tmp/original/README.md"
cp -a "$tmp/original/." "$tmp/context/"
context="$tmp/context"
java_file=$(find "$context/src/main/java" -name '*.java' -print -quit)
original_java="$tmp/original/${java_file#"$context/"}"
change="// Lab 7 cache experiment $(date -u +%s%N)"

build() {
    local name=$1
    shift
    local started=$SECONDS
    docker build --progress plain --load -t "tamagotchi/pet:cache-lab7" "$@" "$context" \
        > "$out/$name.log" 2>&1 || { tail -30 "$out/$name.log"; return 1; }
    printf '%s %s s\n' "$name" "$(( SECONDS - started ))" | tee -a "$out/times.txt"
}

build seed
build unchanged
printf '\n%s\n' "$change" >> "$java_file"
build source-changed
cp "$original_java" "$java_file"
if [[ ${1:-} == --quick ]]; then
    grep -hE '^#[0-9]+ (\[|CACHED|DONE)' "$out"/{unchanged,source-changed}.log > "$out/cache-steps.txt"
    exit 0
fi

python3 - "$context/pom.xml" <<'PY'
from pathlib import Path
import sys

pom = Path(sys.argv[1])
text = pom.read_text()
marker = '<dependencies>'
dependency = '''
        <dependency>
            <groupId>org.apache.commons</groupId>
            <artifactId>commons-csv</artifactId>
            <version>1.14.1</version>
        </dependency>'''
assert marker in text
pom.write_text(text.replace(marker, marker + dependency, 1))
PY
build dependency-changed
cp "$tmp/original/pom.xml" "$context/pom.xml"
build runtime-arg-changed --build-arg RUNTIME_IMAGE=eclipse-temurin:21-jre-jammy
sed 's/FROM maven:3.9.9-eclipse-temurin-21 AS builder/FROM maven:3.9.9-eclipse-temurin-21-alpine AS builder/' \
    "$tmp/original/Dockerfile" > "$context/Dockerfile"
build builder-base-changed

python3 - "$tmp/original/Dockerfile" "$context/Dockerfile" <<'PY'
from pathlib import Path
import sys

text = Path(sys.argv[1]).read_text()
assert text.count('COPY src ./src\n') == 1
text = text.replace('COPY src ./src\n', '').replace('RUN mvn -B -DskipTests dependency:go-offline',
    'COPY src ./src\nRUN mvn -B -DskipTests dependency:go-offline')
Path(sys.argv[2]).write_text(text)
PY
build order-control-seed
printf '\n%s\n' "$change" >> "$java_file"
build order-control-source-changed
cp "$original_java" "$java_file"

# COPY . . позволяет наблюдать влияние dockerignore отдельно от точных COPY.
sed 's/COPY src \.\/src/COPY . ./' "$tmp/original/Dockerfile" > "$context/Dockerfile"
sed '/^README\*$/d' "$tmp/original/.dockerignore" > "$context/.dockerignore"
build readme-included-seed
printf '\nПравка текста отчёта\n' >> "$context/README.md"
build readme-included-changed
cp "$tmp/original/.dockerignore" "$context/.dockerignore"
build readme-excluded-seed
printf '\nПовторная правка текста отчёта\n' >> "$context/README.md"
build readme-excluded-changed

for log in "$out"/*.log; do
    printf '\n%s\n' "$(basename -- "$log")"
    grep -E '^#[0-9]+ (\[|CACHED|DONE)' "$log"
done > "$out/cache-steps.txt"
