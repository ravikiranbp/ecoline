#!/usr/bin/env bash
# Starts EuroLine locally: PostgreSQL (if not already running), the Spring Boot backend and the Angular frontend.
# Works in Git Bash (Windows), Linux and macOS. Press Ctrl+C to stop everything this script started.
#
# Configuration (environment variables, or a git-ignored .env.local file next to this script):
#   DB_HOST=localhost DB_PORT=5432 DB_NAME=euroline_db DB_USER=euroline_admin DB_PASSWORD=<prompted if unset>
#   PGDATA=<data directory>   start PostgreSQL with pg_ctl when it is not running (portable/ZIP installs)
#   PG_BIN=<folder>           folder containing psql/pg_isready/pg_ctl when they are not on PATH
#   SAMPLE_DATA=true          seed the 60 demo products (default true)
#   IMAGE_DIR=<folder>        local image storage (default: ~/euroline-images)
#   OPEN_BROWSER=true         open the store when ready (default true)
#   ALLOWED_HOSTS=<hosts>     extra hostnames the frontend answers, e.g. .trycloudflare.com for a demo tunnel
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
RUN_DIR="$ROOT/.run"
mkdir -p "$RUN_DIR"

if [[ "${1:-}" == "-h" || "${1:-}" == "--help" ]]; then
  sed -n '2,13p' "$0" | sed 's/^# \{0,1\}//'
  exit 0
fi

# Optional local settings (never committed: .env.* is git-ignored).
if [[ -f "$ROOT/.env.local" ]]; then
  set -a
  # shellcheck disable=SC1091
  source "$ROOT/.env.local"
  set +a
fi

DB_HOST="${DB_HOST:-localhost}"
DB_PORT="${DB_PORT:-5432}"
DB_NAME="${DB_NAME:-euroline_db}"
DB_USER="${DB_USER:-euroline_admin}"
SAMPLE_DATA="${SAMPLE_DATA:-true}"
IMAGE_DIR="${IMAGE_DIR:-$HOME/euroline-images}"
OPEN_BROWSER="${OPEN_BROWSER:-true}"
BACKEND_URL="http://localhost:8080"
FRONTEND_URL="http://localhost:4200"

case "$(uname -s)" in
  MINGW*|MSYS*|CYGWIN*) OS=windows ;;
  Darwin*) OS=mac ;;
  *) OS=linux ;;
esac

info() { printf '\033[1;36m▸\033[0m %s\n' "$*"; }
ok() { printf '\033[1;32m✔\033[0m %s\n' "$*"; }
fail() { printf '\033[1;31m✖ %s\033[0m\n' "$*" >&2; exit 1; }

pg() { # run a PostgreSQL client tool from PG_BIN or PATH
  local tool="$1"; shift
  if [[ -n "${PG_BIN:-}" ]]; then "$PG_BIN/$tool" "$@"; else "$tool" "$@"; fi
}
have() { command -v "$1" >/dev/null 2>&1; }
pg_have() { # is a PostgreSQL client tool available?
  if [[ -n "${PG_BIN:-}" ]]; then [[ -x "$PG_BIN/$1" || -x "$PG_BIN/$1.exe" ]]; else have "$1"; fi
}

port_open() { # host port -> 0 when something is listening
  (exec 3<>"/dev/tcp/$1/$2") >/dev/null 2>&1
}

wait_for_url() { # url name seconds logfile pid
  local url="$1" name="$2" seconds="$3" log="$4" pid="${5:-}"
  for ((i = 0; i < seconds; i++)); do
    if curl -s -o /dev/null --max-time 2 "$url"; then return 0; fi
    if [[ -n "$pid" ]] && ! kill -0 "$pid" 2>/dev/null; then
      echo "--- last lines of $log ---" >&2
      tail -n 40 "$log" >&2 || true
      fail "$name stopped while starting (see $log)"
    fi
    if (( i > 0 && i % 20 == 0 )); then info "Still waiting for $name (${i}s; first start is slow)..."; fi
    sleep 1
  done
  echo "--- last lines of $log ---" >&2
  tail -n 40 "$log" >&2 || true
  fail "$name did not start within ${seconds}s (see $log)"
}

# --- Prerequisites ---------------------------------------------------------------------------------------
have java || fail "Java is not installed. Install JDK 25."
have mvn || fail "Maven is not installed (mvn not on PATH)."
have npm || fail "Node.js/npm is not installed. Install Node.js 22 or newer."
have curl || fail "curl is required."
pg_have psql || fail "psql not found. Add PostgreSQL's bin folder to PATH or set PG_BIN."
JAVA_MAJOR="$(java -version 2>&1 | sed -n 's/.*version "\([0-9]*\).*/\1/p' | head -n1)"
[[ -n "$JAVA_MAJOR" && "$JAVA_MAJOR" -ge 25 ]] || fail "Java 25 or newer is required (found: ${JAVA_MAJOR:-unknown})."
for port in 8080 4200; do
  port_open 127.0.0.1 "$port" && fail "Port $port is already in use. Stop the program using it and try again."
done

# --- Cleanup on exit ----------------------------------------------------------------------------------------
PIDS=()
STARTED_DB=false
kill_tree() {
  local pid="$1"
  if [[ "$OS" == windows ]]; then
    local winpid
    winpid="$(cat "/proc/$pid/winpid" 2>/dev/null || echo "$pid")"
    taskkill //PID "$winpid" //T //F >/dev/null 2>&1 || kill "$pid" 2>/dev/null || true
  else
    local child
    for child in $(pgrep -P "$pid" 2>/dev/null); do kill_tree "$child"; done
    kill -TERM "$pid" 2>/dev/null || true
  fi
}
cleanup() {
  trap - INT TERM EXIT
  echo
  info "Stopping EuroLine..."
  for pid in "${PIDS[@]:-}"; do [[ -n "$pid" ]] && kill_tree "$pid"; done
  if [[ "$STARTED_DB" == true ]]; then
    info "Stopping PostgreSQL (started by this script)..."
    pg pg_ctl -D "$PGDATA" -m fast stop >/dev/null 2>&1 || true
  fi
  ok "Stopped."
}
trap cleanup INT TERM EXIT

# --- 1. Database ---------------------------------------------------------------------------------------------
db_ready() {
  if pg_have pg_isready; then pg pg_isready -h "$DB_HOST" -p "$DB_PORT" -q; else port_open "$DB_HOST" "$DB_PORT"; fi
}

info "Checking PostgreSQL on $DB_HOST:$DB_PORT..."
if ! db_ready; then
  if [[ -n "${PGDATA:-}" ]]; then
    info "Starting PostgreSQL from $PGDATA..."
    pg pg_ctl -D "$PGDATA" -l "$RUN_DIR/postgres.log" -o "-p $DB_PORT" -w start >/dev/null
    STARTED_DB=true
  elif [[ "$OS" == linux ]] && have systemctl; then
    info "Starting the postgresql service (may ask for your sudo password)..."
    sudo systemctl start postgresql
  elif [[ "$OS" == mac ]] && have brew; then
    info "Starting PostgreSQL with Homebrew services..."
    brew services start "$(brew list --formula | grep -m1 '^postgresql')" >/dev/null
  elif [[ "$OS" == windows ]]; then
    SERVICE="$(sc query state= all 2>/dev/null | sed -n 's/^SERVICE_NAME: \(postgresql[^ ]*\).*/\1/p' | head -n1)"
    [[ -n "$SERVICE" ]] || fail "PostgreSQL is not running and no Windows service was found. Start it, or set PGDATA."
    info "Starting Windows service $SERVICE (needs an administrator Git Bash if it fails)..."
    net start "$SERVICE" >/dev/null 2>&1 || fail "Could not start $SERVICE. Start it from Services, or run Git Bash as administrator."
  else
    fail "PostgreSQL is not running on $DB_HOST:$DB_PORT. Start it, or set PGDATA to its data directory."
  fi
  for ((i = 0; i < 30; i++)); do db_ready && break; sleep 1; done
  db_ready || fail "PostgreSQL did not become ready on $DB_HOST:$DB_PORT."
fi
ok "PostgreSQL is running."

if [[ -z "${DB_PASSWORD:-}" ]]; then
  read -r -s -p "PostgreSQL password for $DB_USER: " DB_PASSWORD
  echo
fi
export PGPASSWORD="$DB_PASSWORD"

psql_q() { pg psql -h "$DB_HOST" -p "$DB_PORT" -U "$DB_USER" -v ON_ERROR_STOP=1 -tAq "$@"; }
psql_q -d postgres -c "select 1" >/dev/null 2>"$RUN_DIR/psql.err" \
  || fail "Cannot sign in to PostgreSQL as $DB_USER: $(head -n1 "$RUN_DIR/psql.err")"
if [[ "$(psql_q -d postgres -c "select 1 from pg_database where datname = '$DB_NAME'")" != "1" ]]; then
  info "Creating database $DB_NAME..."
  psql_q -d postgres -c "create database \"$DB_NAME\"" >/dev/null
fi
ok "Database $DB_NAME is ready."

# First run: a fresh database has no staff account, so create the first administrator.
STAFF_COUNT=0
if [[ "$(psql_q -d "$DB_NAME" -c "select to_regclass('public.users') is not null")" == "t" ]]; then
  STAFF_COUNT="$(psql_q -d "$DB_NAME" -c "select count(*) from users")"
fi
BOOTSTRAP=false
if [[ "$STAFF_COUNT" == "0" ]]; then
  echo
  info "No staff account exists yet. Create the first administrator:"
  read -r -p "  Admin email: " ADMIN_EMAIL
  read -r -p "  Admin display name [Administrator]: " ADMIN_NAME
  ADMIN_NAME="${ADMIN_NAME:-Administrator}"
  while true; do
    read -r -s -p "  Admin password (at least 12 characters): " ADMIN_PASSWORD; echo
    [[ ${#ADMIN_PASSWORD} -ge 12 ]] && break
    echo "  Password is too short."
  done
  BOOTSTRAP=true
fi

# --- 2. Backend ----------------------------------------------------------------------------------------------
for port in 8080 4200; do
  port_open localhost "$port" && fail "Port $port is already in use (EuroLine may already be running). Stop that process and try again."
done
info "Building the backend (first build downloads dependencies and can take a few minutes)..."
(cd "$ROOT/backend" && mvn -q -B -DskipTests package) >"$RUN_DIR/backend-build.log" 2>&1 \
  || { tail -n 40 "$RUN_DIR/backend-build.log" >&2; fail "Backend build failed (see .run/backend-build.log)."; }
JAR="$(ls "$ROOT"/backend/target/*.jar | grep -v -- '-plain' | head -n1)"
mkdir -p "$IMAGE_DIR"

info "Starting the backend..."
(
  export DATABASE_URL="jdbc:postgresql://$DB_HOST:$DB_PORT/$DB_NAME"
  export DATABASE_USER="$DB_USER" DATABASE_PASSWORD="$DB_PASSWORD"
  export SESSION_COOKIE_SECURE=false SAMPLE_DATA_ENABLED="$SAMPLE_DATA" WHATSAPP_PROVIDER=MOCK
  export IMAGE_STORAGE_LOCAL_DIR="$IMAGE_DIR"
  if [[ "$BOOTSTRAP" == true ]]; then
    export STORE_BOOTSTRAP_ENABLED=true BOOTSTRAP_ADMIN_EMAIL="$ADMIN_EMAIL"
    export BOOTSTRAP_ADMIN_DISPLAY_NAME="$ADMIN_NAME" BOOTSTRAP_ADMIN_PASSWORD="$ADMIN_PASSWORD"
  fi
  exec java -Djava.awt.headless=true -jar "$JAR"
) >"$RUN_DIR/backend.log" 2>&1 &
PIDS+=("$!")
unset ADMIN_PASSWORD
wait_for_url "$BACKEND_URL/api/categories" "Backend" 300 "$RUN_DIR/backend.log" "$!"
ok "Backend is running on $BACKEND_URL."

# --- 3. Frontend ---------------------------------------------------------------------------------------------
# Force the public npm registry for every npm call below. Environment variables override user/global .npmrc
# files and any machine-level NPM_CONFIG_REGISTRY (e.g. a company Nexus); Corepack uses its own variable.
export npm_config_registry="https://registry.npmjs.org/"
export COREPACK_NPM_REGISTRY="https://registry.npmjs.org"
info "npm registry: $(cd "$ROOT/frontend" && npm config get registry)"

# Reinstall when node_modules is missing, incomplete (an interrupted npm ci), older than package-lock.json,
# or was installed from a registry other than registry.npmjs.org.
INSTALLED_LOCK="$ROOT/frontend/node_modules/.package-lock.json"
foreign_packages() { # 0 when node_modules has packages downloaded from a registry other than npmjs
  local all public
  all=$(grep -c '"resolved": "http' "$INSTALLED_LOCK" || true)
  public=$(grep -c '"resolved": "https://registry.npmjs.org/' "$INSTALLED_LOCK" || true)
  [[ "$all" != "$public" ]]
}
if [[ ! -f "$ROOT/frontend/node_modules/@angular/cli/package.json" || ! -f "$INSTALLED_LOCK" \
      || "$ROOT/frontend/package-lock.json" -nt "$INSTALLED_LOCK" ]] || foreign_packages; then
  info "Installing frontend packages from registry.npmjs.org (first run can take several minutes)..."
  (cd "$ROOT/frontend" && npm ci --registry="$npm_config_registry") >"$RUN_DIR/frontend-install.log" 2>&1 \
    || { tail -n 40 "$RUN_DIR/frontend-install.log" >&2; fail "npm ci failed (see .run/frontend-install.log)."; }
fi
info "Starting the frontend (first compile can take a few minutes)..."
SERVE_ARGS=(--port 4200)
# Comma-separated list; a leading dot allows all subdomains (see docs/demo-tunnel.md).
if [[ -n "${ALLOWED_HOSTS:-}" ]]; then
  IFS=',' read -r -a hosts <<<"$ALLOWED_HOSTS"
  for host in "${hosts[@]}"; do SERVE_ARGS+=(--allowed-hosts "$host"); done
  info "Frontend also answers: $ALLOWED_HOSTS"
fi
(cd "$ROOT/frontend" && NG_CLI_ANALYTICS=false exec npm start -- "${SERVE_ARGS[@]}") >"$RUN_DIR/frontend.log" 2>&1 &
PIDS+=("$!")
wait_for_url "$FRONTEND_URL" "Frontend" 600 "$RUN_DIR/frontend.log" "$!"
ok "Frontend is running."

echo
ok "EuroLine is live:  $FRONTEND_URL   (staff: $FRONTEND_URL/admin)"
[[ "$BOOTSTRAP" == true ]] && echo "   Sign in as $ADMIN_EMAIL. Demo stock starts at 0: add it on the Inventory page."
echo "   Logs: .run/backend.log, .run/frontend.log   Press Ctrl+C to stop."

if [[ "$OPEN_BROWSER" == true ]]; then
  case "$OS" in
    windows) cmd //c start "" "$FRONTEND_URL" >/dev/null 2>&1 || true ;;
    mac) open "$FRONTEND_URL" ;;
    *) have xdg-open && xdg-open "$FRONTEND_URL" >/dev/null 2>&1 || true ;;
  esac
fi

# Keep running until Ctrl+C, or until the backend or frontend exits.
while true; do
  for pid in "${PIDS[@]}"; do
    kill -0 "$pid" 2>/dev/null || { echo; fail "A process stopped unexpectedly. See .run/backend.log and .run/frontend.log."; }
  done
  sleep 3
done
