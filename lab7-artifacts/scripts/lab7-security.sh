#!/usr/bin/env bash
set -euo pipefail
cd -- "$(dirname -- "$0")/.."

python3 - "${LAB_ENV_FILE:-.env.lab}" <<'PY'
from io import BytesIO
from pathlib import Path
from subprocess import check_output
from tarfile import open as tar_open
from zipfile import ZipFile
import sys

values = {}
for line in Path(sys.argv[1]).read_text().splitlines():
    key, separator, value = line.partition('=')
    if separator and value and (key.endswith('PASSWORD') or key.endswith('SECRET')):
        values[key] = value.encode()
if not values:
    raise SystemExit('Отсутствуют локальные секреты для проверки')

for service in ('pet', 'gateway', 'recommendation'):
    image = f'tamagotchi/{service}:optimized'
    history = check_output(['docker', 'image', 'history', '--no-trunc', image])
    metadata = check_output(['docker', 'image', 'inspect', image])
    container = check_output(['docker', 'create', image], text=True).strip()
    try:
        jar_tar = check_output(['docker', 'cp', f'{container}:/app/app.jar', '-'])
    finally:
        check_output(['docker', 'rm', container])
    with tar_open(fileobj=BytesIO(jar_tar)) as package:
        jar = package.extractfile(package.getmembers()[0]).read()
    with ZipFile(BytesIO(jar)) as application:
        configs = [application.read(name) for name in application.namelist()
                   if name.startswith('BOOT-INF/classes/') and name.endswith(('.yml', '.yaml', '.properties'))]
    matches = [key for key, value in values.items() if any(value in data for data in [history, metadata, *configs])]
    print(f'{image}: checked={len(values)} matched={len(matches)}')
    if matches:
        raise SystemExit('Совпали имена переменных ' + ', '.join(matches))
PY
