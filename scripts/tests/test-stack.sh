#!/usr/bin/env bash
# Builds the server images and runs them behind Nginx with a self-signed certificate and a throwaway
# database, then checks what a browser would get. Needs Docker, openssl and curl.
# Run: bash scripts/tests/test-stack.sh
set -euo pipefail

REPO="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
WORK="$(mktemp -d)"
COMPLETED=0
compose() {
  docker compose -p ahms-stacktest --env-file "$WORK/env" \
    -f "$REPO/infra/docker-compose.server.yml" -f "$REPO/scripts/tests/stack-test.compose.yml" "$@"
}
cleanup() {
  docker rm -f ahms-stacktest-filler >/dev/null 2>&1 || true
  compose down -v --remove-orphans >/dev/null 2>&1 || true
  rm -rf "$WORK"
  [ "$COMPLETED" -eq 1 ] || exit 1
}
trap cleanup EXIT
FAILS=0
pass() { echo "PASS: $1"; }
fail() { echo "FAIL: $1"; FAILS=$((FAILS + 1)); }
# A check's pipelines take grep's answer only: with pipefail, grep -q leaving early can fail the command that
# feeds it, which fails a good check or passes a negated one.
check() { if (set +o pipefail; eval "$2"); then pass "$1"; else fail "$1"; fi; }

mkdir "$WORK/certs"
openssl req -x509 -newkey rsa:2048 -nodes -days 1 -subj /CN=localhost \
  -keyout "$WORK/certs/privkey.pem" -out "$WORK/certs/fullchain.pem" 2>/dev/null
chmod 755 "$WORK" "$WORK/certs"; chmod 644 "$WORK"/certs/*   # the web container is not root
ADMIN_PASSWORD="$(openssl rand -hex 16)Aa1!"
cat > "$WORK/env" <<ENV
SPRING_PROFILES_ACTIVE=staging
DB_HOST=db
DB_PORT=5432
DB_NAME=ahms
DB_USER=ahms
DB_PASSWORD=$(openssl rand -hex 16)
JWT_SECRET=$(openssl rand -hex 32)
FIRST_ADMIN_USERNAME=stack.admin
FIRST_ADMIN_PASSWORD=$ADMIN_PASSWORD
TLS_CERT_DIR=$WORK/certs
HTTP_PORT=127.0.0.1:18080
HTTPS_PORT=127.0.0.1:18443
HTTPS_PUBLIC_PORT=18443
LOGIN_RATE=6r/m
LOGIN_BURST=3
# above the backend's thread count, so the stall check below reaches past it
API_CONNECTIONS=250
ENV

compose up -d --build --wait --wait-timeout 300 >"$WORK/up.log" 2>&1 || { tail -30 "$WORK/up.log"; compose logs --tail 60; exit 1; }

URL=https://localhost:18443
c() { curl -sk --max-time 30 "$@"; }
headers() { c -D - -o /dev/null "$@" | tr -d '\r'; }

check "the app page is served over HTTPS" "c $URL/ | grep -q '<div id=\"app\"'"
check "plain HTTP redirects to HTTPS" "[ \"\$(curl -s -o /dev/null -w '%{http_code} %{redirect_url}' http://127.0.0.1:18080/patients)\" = '301 https://127.0.0.1:18443/patients' ]"
check "security headers are set" "headers $URL/ | grep -qi '^strict-transport-security:' && headers $URL/ | grep -qi '^x-content-type-options: nosniff' && headers $URL/ | grep -qi '^referrer-policy: no-referrer' && headers $URL/ | grep -qi '^x-frame-options: DENY'"
check "a deep link opens the app" "c $URL/reset-password | grep -q '<div id=\"app\"'"
check "the service worker is not cached" "headers $URL/sw.js | grep -qi '^cache-control: no-cache'"
ASSET="$(c $URL/ | grep -o '/assets/[^\"]*\.js' | head -1)"
check "hashed assets are cached" "headers '$URL$ASSET' | grep -qi '^cache-control: public, max-age=31536000'"
check "the health endpoint is not published" "! c $URL/actuator/health | grep -q '\"status\"'"
check "the backend has no port on the host" "[ -z \"\$(docker port \$(compose ps -q app))\" ]"

login() { c -o "$WORK/login.json" -w '%{http_code}' -H 'Content-Type: application/json' -H 'X-Forwarded-For: 203.0.113.9' \
  -d "{\"username\":\"stack.admin\",\"password\":\"$1\"}" $URL/api/v1/auth/login; }
check "the first administrator can sign in" "[ \"\$(login '$ADMIN_PASSWORD')\" = 200 ]"
TOKEN="$(sed -nE 's/.*"accessToken":"([^"]+)".*/\1/p' "$WORK/login.json")"
auth() { c -H "Authorization: Bearer $TOKEN" "$@"; }

IPS="$(compose exec -T db psql -U ahms -d ahms -t -A -c 'SELECT DISTINCT ip_address FROM audit.audit_event WHERE ip_address IS NOT NULL')"
check "the audit log records the caller, not the proxy or a forged header" "[ -n \"$IPS\" ] && ! echo '$IPS' | grep -q 203.0.113.9 && ! echo '$IPS' | grep -qx \"\$(docker inspect -f '{{range .NetworkSettings.Networks}}{{.IPAddress}}{{end}}' \$(compose ps -q web))\""

REPORT="$(auth "$URL/api/v1/reports?lang=en" | sed -nE 's/^\[\{"code":"([^"]+)".*/\1/p')"
check "a PDF report can be made in the image" "[ -n '$REPORT' ] && [ \"\$(auth -H 'Content-Type: application/json' -d '{\"output\":\"PDF\",\"lang\":\"en\",\"range\":\"LAST_7_DAYS\"}' $URL/api/v1/reports/$REPORT/exports | head -c 5)\" = %PDF- ]"

HSTS="$(headers $URL/api/v1/auth/probe | grep -i '^strict-transport-security:')"
check "an API response carries one transport security header" "[ \"$(echo "$HSTS" | wc -l)\" -eq 1 ] && ! echo '$HSTS' | grep -qi includeSubDomains"

# patient files may be buffered by the proxy, so its temporary folder must be memory, not disk
check "the proxy keeps temporary files in memory only" "compose exec -T web sh -c 'grep -q \" /tmp tmpfs \" /proc/mounts && [ \$(nginx -T 2>/dev/null | grep -E \"_temp_path\" | grep -vc \" /tmp/\") = 0 ]'"

# more unfinished requests than the backend has threads (200): they must wait in the proxy
PIDS=""
for _ in $(seq 1 230); do
  (printf x; sleep 25) | c -o /dev/null -X POST -H 'Content-Type: application/json' -T - $URL/api/v1/auth/refresh &
  PIDS="$PIDS $!"
done
sleep 8
ANSWER="$(curl -sk --max-time 8 -o /dev/null -w '%{http_code}' $URL/api/v1/auth/probe || true)"
check "unfinished requests do not stall the backend" "[ '$ANSWER' = 401 ]"

# past API_CONNECTIONS; the pauses let the rate limit recover, so only the cap can answer 429
for _ in $(seq 1 30); do
  (printf x; sleep 15) | c -o /dev/null -X POST -H 'Content-Type: application/json' -T - $URL/api/v1/auth/refresh &
  PIDS="$PIDS $!"
done
sleep 5
ANSWER="$(curl -sk --max-time 8 -o /dev/null -w '%{http_code}' $URL/api/v1/auth/probe || true)"
kill $PIDS 2>/dev/null || true; wait $PIDS 2>/dev/null || true
check "one address can hold only so many requests open" "[ '$ANSWER' = 429 ]"
sleep 5

head -c 23000000 /dev/zero > "$WORK/big"
check "a body over the upload limit is refused" "[ \"\$(auth -o /dev/null -w '%{http_code}' -H 'Content-Type: application/json' --data-binary @$WORK/big $URL/api/v1/patients/1/documents)\" = 413 ]"

head -c 300000 /dev/zero > "$WORK/medium"
head -c 100000 /dev/zero > "$WORK/small"
status() { auth -o /dev/null -w '%{http_code}' -H 'Content-Type: application/json' --data-binary @"$1" "$URL$2"; }
check "ordinary API paths refuse a large body" "[ \"\$(status $WORK/medium /api/v1/patients)\" = 413 ]"
check "upload paths accept a large body" "[ \"\$(status $WORK/medium /api/v1/sync/upload)\" != 413 ]"
check "sign-in refuses a large body" "[ \"\$(status $WORK/small /api/v1/auth/login)\" = 413 ]"
for path in /api/v1/stores/store1/items/import /api/v1/stores/store1/items/import/check; do
  check "$path accepts a large file" "[ \"\$(status $WORK/medium $path)\" != 413 ]"
done
for store in stores/store1 stores/store2 pharmacy; do
  CODE="$(auth -o /dev/null -w '%{http_code}' -X PUT -H 'Content-Type: application/json' --data-binary @"$WORK/medium" $URL/api/v1/$store/counts/1/lines)"
  check "$store count lines accept a large body" "[ '$CODE' != 413 ]"
done

check "a prescription photo is accepted" "[ \"\$(status $WORK/medium /api/v1/prescriptions/1/photo)\" != 413 ]"

# reading an upload path is outside the upload cap, so it may not carry an upload-sized body
DOCS=/api/v1/patients/1/documents
check "a read of an upload path reaches the backend" "[ \"\$(c -o /dev/null -w '%{http_code}' $URL$DOCS)\" = 401 ]"
for method in GET HEAD; do
  CODE="$(c -o /dev/null -w '%{http_code}' -X $method -H 'Content-Type: application/json' --data-binary @"$WORK/medium" $URL$DOCS || true)"
  check "$method on an upload path refuses a large body" "[ '$CODE' = 413 ]"
done
CODE="$(c -o /dev/null -w '%{http_code}' -X GET -T - $URL$DOCS < "$WORK/medium" || true)"
check "a read with a body of unstated length is refused too" "[ '$CODE' = 413 ]"
check "the internal read location cannot be called" "[ \"\$(c -o /dev/null -w '%{http_code}' $URL/_read$DOCS)\" = 404 ]"

# one address holding many unfinished uploads is cut off before it can fill the temporary folder
PIDS=""
for _ in $(seq 1 14); do
  (head -c 2000000 /dev/zero; sleep 25) | c -o /dev/null -X POST -T - $URL/api/v1/patients/1/documents &
  PIDS="$PIDS $!"
done
sleep 8
EXTRA="$( (printf x; sleep 3) | c -o /dev/null -w '%{http_code}' -X POST -T - $URL/api/v1/patients/1/documents || true)"
LIST="$(auth -o /dev/null -w '%{http_code}' $URL/api/v1/patients/1/documents || true)"
check "reading is not counted as an upload" "[ '$LIST' != 429 ] && [ '$LIST' != 000 ]"
kill $PIDS 2>/dev/null || true; wait $PIDS 2>/dev/null || true
check "one address can hold only a few uploads open" "[ '$EXTRA' = 429 ]"
sleep 3

auth -o /dev/null "$URL/api/v1/patients?q=SECRETNAME"
check "container logs are rotated, whatever the host default is" "[ \"\$(compose config | grep -c '^      driver: local')\" = 2 ]"
# the backend trusts these from the proxy, so a caller's own values must never pass through
check "the proxy sets the forwarded host and drops the forwarded port" "compose exec -T web sh -c 'nginx -T 2>/dev/null' | grep -qx 'proxy_set_header X-Forwarded-Host [$]host;' && compose exec -T web sh -c 'nginx -T 2>/dev/null' | grep -qx 'proxy_set_header X-Forwarded-Port \"\";'"
check "query strings are not logged" "! compose logs web 2>&1 | grep -q SECRETNAME"

codes=""; for _ in 1 2 3 4 5 6 7 8; do codes="$codes $(login wrong-password)"; done
check "repeated sign-in attempts are limited" "echo '$codes' | grep -q 429"
check "other requests are not held back by the sign-in limit" "[ \"\$(c -o /dev/null -w '%{http_code}' $URL/)\" = 200 ]"

# an update may give the backend a new address; another container takes the old one to force that
address() { docker inspect -f '{{range .NetworkSettings.Networks}}{{.IPAddress}}{{end}}' "$(compose ps -q app)"; }
NETWORK="$(docker inspect -f '{{range $name, $_ := .NetworkSettings.Networks}}{{$name}}{{end}}' "$(compose ps -q web)")"
OLD="$(address)"
compose rm -sf app >/dev/null 2>&1
docker run -d --name ahms-stacktest-filler --network "$NETWORK" postgres:18.7 sleep 600 >/dev/null
compose up -d --no-deps --wait --wait-timeout 300 app >"$WORK/up.log" 2>&1 || { tail -30 "$WORK/up.log"; exit 1; }
NEW="$(address)"
check "the recreated backend has a new address" "[ -n '$NEW' ] && [ '$NEW' != '$OLD' ]"
for _ in $(seq 1 30); do
  ANSWER="$(c -o /dev/null -w '%{http_code}' $URL/api/v1/auth/probe || true)"
  [ "$ANSWER" = 401 ] && break
  sleep 2
done
check "the proxy follows the backend to its new address" "[ '$ANSWER' = 401 ]"

COMPLETED=1
[ "$FAILS" -eq 0 ] || { echo "$FAILS check(s) failed"; compose logs --tail 40; exit 1; }
echo "All checks passed."
