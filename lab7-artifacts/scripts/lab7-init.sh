#!/usr/bin/env bash
set -euo pipefail
cd -- "$(dirname -- "$0")/.."

python3 - <<'PY'
from pathlib import Path
from secrets import token_urlsafe
import os

env_file = Path('.env.lab')
try:
    descriptor = os.open(env_file, os.O_CREAT | os.O_EXCL | os.O_WRONLY, 0o600)
except FileExistsError:
    print('.env.lab уже существует')
else:
    with os.fdopen(descriptor, 'w') as stream:
        for key in ('DB_PASSWORD', 'KC_ADMIN_PASSWORD', 'LAB_SERVICE_CLIENT_SECRET',
                    'LAB_BFF_CLIENT_SECRET', 'LAB_EDITOR_PASSWORD'):
            print(f'{key}={token_urlsafe(27)}', file=stream)
    print('Создан .env.lab')
PY
