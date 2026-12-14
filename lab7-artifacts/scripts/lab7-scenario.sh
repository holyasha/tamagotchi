#!/usr/bin/env bash
set -euo pipefail
cd -- "$(dirname -- "$0")/.."

variant=${1:-optimized}
if [[ $variant != baseline && $variant != optimized ]]; then
    printf 'Использование: bash scripts/lab7-scenario.sh [baseline|optimized] [--fault]\n' >&2
    exit 2
fi
env_file=${LAB_ENV_FILE:-.env.lab}
compose=(docker compose --env-file "$env_file" -f "compose.lab.$variant.yaml")
python=python3
if ! command -v "$python" >/dev/null; then python=python; fi
origin=http://tamagotchi.localhost:18088
tmp=$(mktemp -d)
umask 077
restore=0
cleanup() {
    if (( restore )); then "${compose[@]}" start recommendation-service >/dev/null || true; fi
    rm -f -- "$tmp/cookies" "$tmp/page" "$tmp/body" "$tmp/password" "$tmp/headers"
    rmdir -- "$tmp"
}
trap cleanup EXIT
touch "$tmp/cookies"
curl_http=(curl --silent --show-error --noproxy '*' --max-time 15
    --resolve tamagotchi.localhost:18088:127.0.0.1
    --cookie "$tmp/cookies" --cookie-jar "$tmp/cookies")

"${curl_http[@]}" --fail --location --dump-header "$tmp/headers" "$origin/oauth2/authorization/keycloak" -o "$tmp/page"
login_action=$("$python" - "$tmp/page" "$origin" "$tmp/headers" "$tmp/cookies" <<'PY'
from html.parser import HTMLParser
from http.cookies import SimpleCookie
from pathlib import Path
from urllib.parse import urljoin, urlsplit
import sys

class LoginForm(HTMLParser):
    def handle_starttag(self, tag, attrs):
        fields = dict(attrs)
        if tag == 'form' and fields.get('id') == 'kc-form-login':
            self.action = fields['action']

form = LoginForm()
form.feed(Path(sys.argv[1]).read_text())
origin = sys.argv[2]
action = urljoin(origin, form.action)
if not action.startswith(origin + '/realms/tamagotchi/login-actions/'):
    raise SystemExit('Неожиданный адрес формы входа Keycloak')

# Curl ignores Secure cookies on http://tamagotchi.localhost in some versions.
# Its only connection here is pinned to 127.0.0.1; preserve the login cookies there.
host = urlsplit(origin).hostname
with Path(sys.argv[4]).open('a') as jar:
    for line in Path(sys.argv[3]).read_text().splitlines():
        header, _, value = line.partition(':')
        if header.lower() != 'set-cookie':
            continue
        cookies = SimpleCookie(value.strip())
        for key in ('AUTH_SESSION_ID', 'KC_AUTH_SESSION_HASH', 'KC_RESTART'):
            item = cookies.get(key)
            if item and item['secure'] and item['path'] == '/realms/tamagotchi/':
                print(host, 'FALSE', item['path'], 'FALSE', '0', key, item.value, sep='\t', file=jar)
print(action)
PY
)
sed -n 's/^LAB_EDITOR_PASSWORD=//p' "$env_file" | tr -d '\r\n' > "$tmp/password"
test -s "$tmp/password"
"${curl_http[@]}" --fail --location --max-redirs 8 -H "Origin: $origin" \
    --data-urlencode 'username=editor' --data-urlencode "password@$tmp/password" \
    "$login_action" -o "$tmp/page"

request() {
    local method=$1 path=$2 expected=$3
    shift 3
    local status elapsed
    read -r status elapsed <<< "$("${curl_http[@]}" --request "$method" -o "$tmp/body" \
        -w '%{http_code} %{time_total}' "$@" "$origin$path")"
    printf 'curl %s %s → HTTP %s, %s с\n' "$method" "$path" "$status" "$elapsed"
    case "$status:$expected" in
        "$expected:$expected"|5[0-9][0-9]:5xx) ;;
        *) printf 'Ожидался HTTP %s\n' "$expected" >&2; return 1 ;;
    esac
}

request GET /bff/me 200
"$python" -c 'import json,sys; print(json.load(open(sys.argv[1]))["name"])' "$tmp/body"
request GET /bff/csrf 200
csrf_header=$("$python" -c 'import json,sys; x=json.load(open(sys.argv[1])); print(x["headerName"]+": "+x["token"])' "$tmp/body")
pet_request=$("$python" -c 'import json,uuid; print(json.dumps({"name":"Demo-lab7-"+uuid.uuid4().hex[:8],"species":"cat"}))')
request POST /api/pets 201 -H "$csrf_header" -H 'Content-Type: application/json' \
    --data "$pet_request"
pet_id=$("$python" -c 'import json,sys,uuid; print(uuid.UUID(json.load(open(sys.argv[1]))["id"]))' "$tmp/body")
unset csrf_header
recommendation="/api/pets/$pet_id/recommendation"
request GET "$recommendation" 200
cat "$tmp/body"
printf '\n'

if [[ ${2:-} == --fault ]]; then
    restore=1
    "${compose[@]}" stop recommendation-service
    request GET "/api/pets/$pet_id" 200
    request GET "$recommendation" 5xx
    "${compose[@]}" up -d --no-build --wait --wait-timeout 120 recommendation-service
    restore=0
    request GET "$recommendation" 200
fi

"${compose[@]}" logs --no-color --tail=250 pet-service recommendation-service | grep -F "$pet_id" || true
