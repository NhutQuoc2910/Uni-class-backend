#!/usr/bin/env bash
set -euo pipefail

SCRIPT_DIR=$(CDPATH='' cd -- "$(dirname "$0")" && pwd -P)
REPO_ROOT=$(CDPATH='' cd -- "$SCRIPT_DIR/../.." && pwd -P)
CHECK_SCRIPT="$SCRIPT_DIR/check-backend.sh"

PASS_COUNT=0
fail() {
  echo "FAIL: $*" >&2
  exit 1
}

pass() {
  PASS_COUNT=$((PASS_COUNT + 1))
  echo "PASS [$PASS_COUNT]: $*"
}

expect_exit() {
  local expected=$1
  shift
  local rc=0
  "$@" >/dev/null 2>&1 || rc=$?
  if [ "$rc" -ne "$expected" ]; then
    fail "expected exit $expected, got $rc for: $*"
  fi
}

expect_nonzero() {
  local rc=0
  "$@" >/dev/null 2>&1 || rc=$?
  if [ "$rc" -eq 0 ]; then
    fail "expected non-zero exit, got 0 for: $*"
  fi
}

expect_fail_containing() {
  local needle=$1
  shift
  local rc=0
  local out=""
  out=$("$@" 2>&1) || rc=$?
  if [ "$rc" -eq 0 ]; then
    fail "expected failure containing '$needle', got exit 0 for: $*"
  fi
  if ! printf '%s' "$out" | grep -Fq "$needle"; then
    echo "$out" >&2
    fail "expected failure output to contain '$needle' (rc=$rc)"
  fi
}

[ -x "$CHECK_SCRIPT" ] || fail "missing executable $CHECK_SCRIPT"

TMP_ROOT=$(mktemp -d)
TEST_ID="tdd$$"
PG_PROJ="uniclass-be-${TEST_ID}"
EDGE_NET="uniclass-edge-${TEST_ID}"
PG_VOL="${PG_PROJ}_uniclass-postgres"
UP_VOL="${PG_PROJ}_uniclass-uploads"
DEMO_VOL="${PG_PROJ}_uniclass-demo-uploads"
DB_PORT=$((16000 + ($$ % 2000)))
HTTP_PID=""

cleanup() {
  if [ -n "$HTTP_PID" ]; then
    kill "$HTTP_PID" >/dev/null 2>&1 || true
    wait "$HTTP_PID" 2>/dev/null || true
  fi
  if [ -f "$TMP_ROOT/valid.env" ]; then
      docker compose --env-file "$TMP_ROOT/valid.env" -p "$PG_PROJ" \
      -f "$REPO_ROOT/docker-compose.yml" \
      down -v --remove-orphans >/dev/null 2>&1 || true
  fi
  docker rm -fv "retry-1-$TEST_ID" "retry-2-$TEST_ID" >/dev/null 2>&1 || true
  docker volume rm -f "$PG_VOL" "$UP_VOL" "$DEMO_VOL" >/dev/null 2>&1 || true
  docker rm -f "edulens-tdd-${TEST_ID}" "foreign-be-port-${TEST_ID}" >/dev/null 2>&1 || true
  docker network rm "$EDGE_NET" >/dev/null 2>&1 || true
  if [ -n "${TEST_ROLLBACK_TAG:-}" ]; then
    docker rmi "$TEST_ROLLBACK_TAG" >/dev/null 2>&1 || true
  fi
  rm -rf "$TMP_ROOT"
}
trap cleanup EXIT

# ==============================================================================
# 1. verify-surefire-it tests (Section 2)
# ==============================================================================
SUREFIRE_FIX="$TMP_ROOT/surefire"
mkdir -p "$SUREFIRE_FIX/src/vn/example" "$SUREFIRE_FIX/reports"
touch "$SUREFIRE_FIX/src/vn/example/AlphaPostgresIT.java"
touch "$SUREFIRE_FIX/src/vn/example/BetaPostgresIT.java"

cat > "$SUREFIRE_FIX/reports/TEST-vn.example.AlphaPostgresIT.xml" <<'XML'
<?xml version="1.0" encoding="UTF-8"?>
<testsuite name="vn.example.AlphaPostgresIT" tests="3" errors="0" skipped="0" failures="0"/>
XML

# Missing BetaPostgresIT XML must fail
expect_nonzero "$CHECK_SCRIPT" verify-surefire-it \
  --test-src-dir "$SUREFIRE_FIX/src" --reports-dir "$SUREFIRE_FIX/reports"
pass "verify-surefire-it rejects missing *PostgresIT Surefire report"

# Skipped > 0 must fail
cat > "$SUREFIRE_FIX/reports/TEST-vn.example.BetaPostgresIT.xml" <<'XML'
<?xml version="1.0" encoding="UTF-8"?>
<testsuite name="vn.example.BetaPostgresIT" tests="2" errors="0" skipped="1" failures="0"/>
XML
expect_nonzero "$CHECK_SCRIPT" verify-surefire-it \
  --test-src-dir "$SUREFIRE_FIX/src" --reports-dir "$SUREFIRE_FIX/reports"
pass "verify-surefire-it rejects skipped *PostgresIT tests"

# Tests == 0 must fail
cat > "$SUREFIRE_FIX/reports/TEST-vn.example.BetaPostgresIT.xml" <<'XML'
<?xml version="1.0" encoding="UTF-8"?>
<testsuite name="vn.example.BetaPostgresIT" tests="0" errors="0" skipped="0" failures="0"/>
XML
expect_nonzero "$CHECK_SCRIPT" verify-surefire-it \
  --test-src-dir "$SUREFIRE_FIX/src" --reports-dir "$SUREFIRE_FIX/reports"
pass "verify-surefire-it rejects zero-test *PostgresIT report"

# All executed with 0 errors/failures/skipped must pass
cat > "$SUREFIRE_FIX/reports/TEST-vn.example.BetaPostgresIT.xml" <<'XML'
<?xml version="1.0" encoding="UTF-8"?>
<testsuite name="vn.example.BetaPostgresIT" tests="2" errors="0" skipped="0" failures="0"/>
XML
"$CHECK_SCRIPT" verify-surefire-it \
  --test-src-dir "$SUREFIRE_FIX/src" --reports-dir "$SUREFIRE_FIX/reports" >/dev/null
pass "verify-surefire-it passes when every *PostgresIT ran with 0 errors/failures/skipped"

# ==============================================================================
# 2. checkout-sha tests (Section 3)
# ==============================================================================
GIT_FIX="$TMP_ROOT/git"
mkdir -p "$GIT_FIX"
git init --bare -b main "$GIT_FIX/origin.git" >/dev/null
git clone "$GIT_FIX/origin.git" "$GIT_FIX/work" >/dev/null 2>&1
git -C "$GIT_FIX/work" config user.email "ci@example.test"
git -C "$GIT_FIX/work" config user.name "CI Test"
printf '.env\n' > "$GIT_FIX/work/.gitignore"
printf 'v1\n' > "$GIT_FIX/work/app.txt"
git -C "$GIT_FIX/work" add .gitignore app.txt
git -C "$GIT_FIX/work" commit -m "c1" >/dev/null
SHA_C1=$(git -C "$GIT_FIX/work" rev-parse HEAD)
git -C "$GIT_FIX/work" push -u origin main >/dev/null 2>&1

git clone "$GIT_FIX/origin.git" "$GIT_FIX/vps" >/dev/null 2>&1
git -C "$GIT_FIX/vps" config user.email "vps@example.test"
git -C "$GIT_FIX/vps" config user.name "VPS"

# Push c2 and c3 from developer workdir
printf 'v2\n' > "$GIT_FIX/work/app.txt"
git -C "$GIT_FIX/work" commit -am "c2" >/dev/null
SHA_C2=$(git -C "$GIT_FIX/work" rev-parse HEAD)
printf 'v3\n' > "$GIT_FIX/work/app.txt"
git -C "$GIT_FIX/work" commit -am "c3" >/dev/null
SHA_C3=$(git -C "$GIT_FIX/work" rev-parse HEAD)
git -C "$GIT_FIX/work" push origin main >/dev/null 2>&1

# 2a. Superseded SHA (SHA_C2 while origin/main is at SHA_C3) -> exit 10 (skip) & leave HEAD at SHA_C1
expect_exit 10 env BACKEND_REPO_DIR="$GIT_FIX/vps" "$CHECK_SCRIPT" checkout-sha "$SHA_C2"
[ "$(git -C "$GIT_FIX/vps" rev-parse HEAD)" = "$SHA_C1" ] || fail "superseded SHA changed HEAD"
pass "checkout-sha skips superseded SHA with exit 10 without changing HEAD"

# 2b. Dirty untracked non-ignored file -> exit 1 & preserve file
printf 'keep-me\n' > "$GIT_FIX/vps/untracked.txt"
expect_exit 1 env BACKEND_REPO_DIR="$GIT_FIX/vps" "$CHECK_SCRIPT" checkout-sha "$SHA_C3"
[ -f "$GIT_FIX/vps/untracked.txt" ] || fail "untracked file was deleted"
rm -f "$GIT_FIX/vps/untracked.txt"
pass "checkout-sha stops on untracked file and preserves working tree"

# 2c. Dirty tracked modification -> exit 1 & preserve edit
printf 'dirty-edit\n' > "$GIT_FIX/vps/app.txt"
expect_exit 1 env BACKEND_REPO_DIR="$GIT_FIX/vps" "$CHECK_SCRIPT" checkout-sha "$SHA_C3"
[ "$(cat "$GIT_FIX/vps/app.txt")" = "dirty-edit" ] || fail "dirty tracked edit was lost"
git -C "$GIT_FIX/vps" checkout -- app.txt
pass "checkout-sha stops on dirty tracked file and preserves edits"

# 2d. Wrong branch -> exit 1
git -C "$GIT_FIX/vps" checkout -b side-branch >/dev/null 2>&1
expect_exit 1 env BACKEND_REPO_DIR="$GIT_FIX/vps" "$CHECK_SCRIPT" checkout-sha "$SHA_C3"
git -C "$GIT_FIX/vps" checkout main >/dev/null 2>&1
pass "checkout-sha stops when VPS checkout is not on main"

# 2e. Diverged local commit on main -> exit 1 & preserve local commit
printf 'diverged\n' > "$GIT_FIX/vps/local.txt"
git -C "$GIT_FIX/vps" add local.txt
git -C "$GIT_FIX/vps" commit -m "local-diverged" >/dev/null
LOCAL_DIV=$(git -C "$GIT_FIX/vps" rev-parse HEAD)
expect_exit 1 env BACKEND_REPO_DIR="$GIT_FIX/vps" "$CHECK_SCRIPT" checkout-sha "$SHA_C3"
[ "$(git -C "$GIT_FIX/vps" rev-parse HEAD)" = "$LOCAL_DIV" ] || fail "diverged commit was clobbered"
git -C "$GIT_FIX/vps" reset --hard "$SHA_C1" >/dev/null
pass "checkout-sha stops on diverged local main commit and preserves it"

# 2f. Gitignored .env is allowed, fast-forward to SHA_C3 succeeds, and dispatch re-run at SHA_C3 succeeds
printf 'IGNORED_LOCAL=1\n' > "$GIT_FIX/vps/.env"
env BACKEND_REPO_DIR="$GIT_FIX/vps" "$CHECK_SCRIPT" checkout-sha "$SHA_C3" >/dev/null
[ "$(git -C "$GIT_FIX/vps" rev-parse HEAD)" = "$SHA_C3" ] || fail "did not fast-forward to SHA_C3"
env BACKEND_REPO_DIR="$GIT_FIX/vps" "$CHECK_SCRIPT" checkout-sha "$SHA_C3" >/dev/null
[ "$(git -C "$GIT_FIX/vps" rev-parse HEAD)" = "$SHA_C3" ] || fail "idempotent dispatch at SHA_C3 failed"
pass "checkout-sha fast-forwards to exact SHA and supports idempotent workflow_dispatch"

# ==============================================================================
# 3. preflight + Flyway Wave 1/Wave 2 tests (Section 3)
# ==============================================================================
# Create a clean repo copy WITHOUT any .env file so we also prove Compose works without .env
CLEAN_REPO="$TMP_ROOT/clean-backend"
mkdir -p "$CLEAN_REPO/docker/postgres" "$CLEAN_REPO/src/main/resources/db"
cp "$REPO_ROOT/docker-compose.yml" "$REPO_ROOT/compose.postgres-test.yml" "$CLEAN_REPO/"
cp "$REPO_ROOT/docker/postgres/10-roles.sh" "$CLEAN_REPO/docker/postgres/10-roles.sh"
chmod +x "$CLEAN_REPO/docker/postgres/10-roles.sh"
# Rehearse upgrading the deployed V1–V6 baseline before running synthetic migration probes.
mkdir -p "$CLEAN_REPO/src/main/resources/db/migration"
cp "$REPO_ROOT/src/main/resources/db/migration/"V[1-6]__*.sql "$CLEAN_REPO/src/main/resources/db/migration/"

SENTINEL_SECRET="SENTINEL_JWT_DO_NOT_PRINT_88421"
umask 077
cat > "$TMP_ROOT/valid.env" <<EOF
POSTGRES_DB=uniclass
POSTGRES_ADMIN_PASSWORD=pg_admin_pw_${TEST_ID}
DB_PASSWORD=pg_app_pw_${TEST_ID}
DB_MIGRATION_PASSWORD=pg_mig_pw_${TEST_ID}
JWT_SECRET=${SENTINEL_SECRET}
OTP_HMAC_SECRET=otp_secret_${TEST_ID}
SEED_DEMO_DATA=false
UNICLASS_EDGE_NETWORK=${EDGE_NET}
EOF
chmod 0600 "$TMP_ROOT/valid.env"

DB_URL=jdbc:postgresql://legacy.example.test/unused \
  docker compose --env-file "$TMP_ROOT/valid.env" -p "$PG_PROJ" \
  -f "$CLEAN_REPO/docker-compose.yml" --profile migration config --format json | \
  python3 -c '
import json, sys
config = json.load(sys.stdin)
services = config["services"]
backend = services["edulens-backend"]
assert {"postgres", "migrate", "edulens-backend"} == set(services)
assert backend["environment"]["SPRING_DATASOURCE_URL"] == "jdbc:postgresql://postgres:5432/uniclass"
assert "DB_URL" not in backend["environment"]
assert not services["postgres"].get("ports")
assert {v["name"] for v in config["volumes"].values()} == {sys.argv[1], sys.argv[2]}
' "$PG_VOL" "$UP_VOL"
pass "default Compose connects only to project PostgreSQL and keeps both official volume names"

# Exercise Compose interpolation with test-only placeholders, without logging its environment.
for smtp_case in app legacy explicit; do
  case "$smtp_case" in
    app) legacy=; explicit=; expected=app ;;
    legacy) legacy=legacy; explicit=; expected=legacy ;;
    explicit) legacy=legacy; explicit=explicit; expected=explicit ;;
  esac
  MAIL_PASSWORD="$explicit" GMAIL_PASSWORD="$legacy" GMAIL_APP_PASSWORD=app \
    docker compose --env-file "$TMP_ROOT/valid.env" \
    -f "$CLEAN_REPO/docker-compose.yml" config --format json | \
    python3 -c 'import json,sys; sys.exit(json.load(sys.stdin)["services"]["edulens-backend"]["environment"]["MAIL_PASSWORD"] != sys.argv[1])' "$expected" \
    || fail "SMTP password interpolation failed for $smtp_case"
done
pass "SMTP password supports Gmail app passwords and preserves explicit and legacy precedence"

cat > "$TMP_ROOT/seed-on.env" <<EOF
POSTGRES_DB=uniclass
POSTGRES_ADMIN_PASSWORD=pg_admin_pw_${TEST_ID}
DB_PASSWORD=pg_app_pw_${TEST_ID}
DB_MIGRATION_PASSWORD=pg_mig_pw_${TEST_ID}
JWT_SECRET=${SENTINEL_SECRET}
OTP_HMAC_SECRET=otp_secret_${TEST_ID}
SEED_DEMO_DATA=true
UNICLASS_EDGE_NETWORK=${EDGE_NET}
EOF
chmod 0600 "$TMP_ROOT/seed-on.env"

cat > "$TMP_ROOT/bad-mount.yml" <<'YAML'
services:
  edulens-backend:
    volumes: !override
      - uniclass-demo-uploads:/app/uploads
volumes:
  uniclass-demo-uploads:
YAML

# 3a. Missing env file fails without creating volumes
expect_fail_containing "required env file missing" env \
  BACKEND_REPO_DIR="$CLEAN_REPO" \
  BACKEND_PROJECT_NAME="$PG_PROJ" \
  BACKEND_ENV_FILE="$TMP_ROOT/does-not-exist.env" \
  EXPECTED_EDGE_NETWORK="$EDGE_NET" \
  REQUIRE_RUNNING_POSTGRES=false \
  "$CHECK_SCRIPT" preflight
! docker volume inspect "$UP_VOL" >/dev/null 2>&1 || fail "missing env created uploads volume"
pass "preflight stops on missing env file without creating volumes"

# 3b. Insecure permissions (0644) on env file fails
cp "$TMP_ROOT/valid.env" "$TMP_ROOT/insecure.env"
chmod 0644 "$TMP_ROOT/insecure.env"
expect_fail_containing "insecure mode" env \
  BACKEND_REPO_DIR="$CLEAN_REPO" \
  BACKEND_PROJECT_NAME="$PG_PROJ" \
  BACKEND_ENV_FILE="$TMP_ROOT/insecure.env" \
  EXPECTED_EDGE_NETWORK="$EDGE_NET" \
  REQUIRE_RUNNING_POSTGRES=false \
  "$CHECK_SCRIPT" preflight
pass "preflight stops when env file permissions are wider than 0600"

# Create unlabeled network first + both volumes to verify preflight rejects non-Compose network label mismatch
docker network create "$EDGE_NET" >/dev/null
docker volume create "$PG_VOL" >/dev/null
docker volume create "$UP_VOL" >/dev/null

cat > "$TMP_ROOT/test-ports.yml" <<YAML
services:
  edulens-backend:
    container_name: edulens-tdd-${TEST_ID}
    ports: !override
      - "127.0.0.1:28089:8080"
YAML

# 3b2. Unlabeled (or wrong-project) admin-edge network fails preflight before container swap
expect_fail_containing "network $EDGE_NET" env \
  BACKEND_REPO_DIR="$CLEAN_REPO" \
  BACKEND_PROJECT_NAME="$PG_PROJ" \
  BACKEND_ENV_FILE="$TMP_ROOT/valid.env" \
  BACKEND_COMPOSE_FILES="docker-compose.yml:$TMP_ROOT/test-ports.yml" \
  EXPECTED_EDGE_NETWORK="$EDGE_NET" \
  REQUIRE_RUNNING_POSTGRES=false \
  "$CHECK_SCRIPT" preflight
pass "preflight stops when shared network lacks matching Compose project/network labels"

# Recreate network with matching Compose project/network labels and remove uploads volume for 3c
docker network rm "$EDGE_NET" >/dev/null
docker network create \
  --label "com.docker.compose.project=${PG_PROJ}" \
  --label "com.docker.compose.network=admin-edge" \
  "$EDGE_NET" >/dev/null
docker volume rm "$UP_VOL" >/dev/null

# 3c. Missing physical uploads volume fails without auto-creating it
expect_fail_containing "required Docker volume does not exist: $UP_VOL" env \
  BACKEND_REPO_DIR="$CLEAN_REPO" \
  BACKEND_PROJECT_NAME="$PG_PROJ" \
  BACKEND_ENV_FILE="$TMP_ROOT/valid.env" \
  BACKEND_COMPOSE_FILES="docker-compose.yml:$TMP_ROOT/test-ports.yml" \
  EXPECTED_EDGE_NETWORK="$EDGE_NET" \
  REQUIRE_RUNNING_POSTGRES=false \
  "$CHECK_SCRIPT" preflight
! docker volume inspect "$UP_VOL" >/dev/null 2>&1 || fail "preflight auto-created missing uploads volume"
pass "preflight stops on missing physical uploads volume without auto-creating it"

# Create uploads volume now
docker volume create "$UP_VOL" >/dev/null

# 3c2. PORT != 8080 in backend env fails preflight
cp "$TMP_ROOT/valid.env" "$TMP_ROOT/bad-port.env"
printf 'PORT=8081\n' >> "$TMP_ROOT/bad-port.env"
chmod 0600 "$TMP_ROOT/bad-port.env"
expect_fail_containing "PORT must be '8080'" env \
  BACKEND_REPO_DIR="$CLEAN_REPO" \
  BACKEND_PROJECT_NAME="$PG_PROJ" \
  BACKEND_ENV_FILE="$TMP_ROOT/bad-port.env" \
  BACKEND_COMPOSE_FILES="docker-compose.yml:$TMP_ROOT/test-ports.yml" \
  EXPECTED_EDGE_NETWORK="$EDGE_NET" \
  REQUIRE_RUNNING_POSTGRES=false \
  "$CHECK_SCRIPT" preflight
pass "preflight stops when backend PORT is not 8080"

# 3c3. Foreign container owning fixed container_name fails preflight with CHECK_FIXED_CONTAINER_NAME=true
docker run -d --name "edulens-tdd-${TEST_ID}" nginx:1.28-alpine >/dev/null
expect_fail_containing "belongs to" env \
  BACKEND_REPO_DIR="$CLEAN_REPO" \
  BACKEND_PROJECT_NAME="$PG_PROJ" \
  BACKEND_ENV_FILE="$TMP_ROOT/valid.env" \
  BACKEND_COMPOSE_FILES="docker-compose.yml:$TMP_ROOT/test-ports.yml" \
  EXPECTED_EDGE_NETWORK="$EDGE_NET" \
  CHECK_FIXED_CONTAINER_NAME=true \
  REQUIRE_RUNNING_POSTGRES=false \
  "$CHECK_SCRIPT" preflight
docker rm -f "edulens-tdd-${TEST_ID}" >/dev/null
pass "preflight stops when fixed backend container_name belongs to another project"

# 3c4. Foreign container occupying backend published port fails preflight
docker run -d --name "foreign-be-port-${TEST_ID}" -p 127.0.0.1:28089:80 nginx:1.28-alpine >/dev/null
expect_fail_containing "port 127.0.0.1:28089" env \
  BACKEND_REPO_DIR="$CLEAN_REPO" \
  BACKEND_PROJECT_NAME="$PG_PROJ" \
  BACKEND_ENV_FILE="$TMP_ROOT/valid.env" \
  BACKEND_COMPOSE_FILES="docker-compose.yml:$TMP_ROOT/test-ports.yml" \
  EXPECTED_EDGE_NETWORK="$EDGE_NET" \
  CHECK_FIXED_CONTAINER_NAME=true \
  REQUIRE_RUNNING_POSTGRES=false \
  "$CHECK_SCRIPT" preflight
docker rm -f "foreign-be-port-${TEST_ID}" >/dev/null
pass "preflight stops when a foreign container occupies backend published port"

# 3d. Wrong volume mount overlay (uniclass-demo-uploads) fails without creating demo volume
expect_fail_containing "mount at /app/uploads resolves to" env \
  BACKEND_REPO_DIR="$CLEAN_REPO" \
  BACKEND_PROJECT_NAME="$PG_PROJ" \
  BACKEND_ENV_FILE="$TMP_ROOT/valid.env" \
  BACKEND_COMPOSE_FILES="docker-compose.yml:$TMP_ROOT/test-ports.yml:$TMP_ROOT/bad-mount.yml" \
  EXPECTED_EDGE_NETWORK="$EDGE_NET" \
  REQUIRE_RUNNING_POSTGRES=false \
  "$CHECK_SCRIPT" preflight
! docker volume inspect "$DEMO_VOL" >/dev/null 2>&1 || fail "bad mount overlay created demo volume"
pass "preflight stops on wrong uploads volume mount (uniclass-demo-uploads)"

# 3e. SEED_DEMO_DATA=true fails
expect_fail_containing "SEED_DEMO_DATA must be 'false'" env \
  BACKEND_REPO_DIR="$CLEAN_REPO" \
  BACKEND_PROJECT_NAME="$PG_PROJ" \
  BACKEND_ENV_FILE="$TMP_ROOT/seed-on.env" \
  BACKEND_COMPOSE_FILES="docker-compose.yml:$TMP_ROOT/test-ports.yml" \
  EXPECTED_EDGE_NETWORK="$EDGE_NET" \
  REQUIRE_RUNNING_POSTGRES=false \
  "$CHECK_SCRIPT" preflight
pass "preflight stops when SEED_DEMO_DATA is enabled"

# 3f. REQUIRE_RUNNING_POSTGRES=true fails before postgres is running
expect_fail_containing "expected exactly 1 container for ${PG_PROJ}/postgres" env \
  BACKEND_REPO_DIR="$CLEAN_REPO" \
  BACKEND_PROJECT_NAME="$PG_PROJ" \
  BACKEND_ENV_FILE="$TMP_ROOT/valid.env" \
  BACKEND_COMPOSE_FILES="docker-compose.yml:$TMP_ROOT/test-ports.yml" \
  EXPECTED_EDGE_NETWORK="$EDGE_NET" \
  CHECK_FIXED_CONTAINER_NAME=true \
  REQUIRE_RUNNING_POSTGRES=true \
  "$CHECK_SCRIPT" preflight
pass "preflight stops when REQUIRE_RUNNING_POSTGRES=true and postgres is not running"

# Start disposable Postgres 16 + apply baseline V1–V6 using exact self-hosted compose stack
  docker compose --env-file "$TMP_ROOT/valid.env" -p "$PG_PROJ" \
  -f "$CLEAN_REPO/docker-compose.yml" \
  up -d --wait postgres >/dev/null

  docker compose --env-file "$TMP_ROOT/valid.env" -p "$PG_PROJ" \
  -f "$CLEAN_REPO/docker-compose.yml" \
  run --rm -T --no-deps migrate migrate </dev/null >/dev/null

PG_CID_BEFORE=$(docker ps -q --filter "label=com.docker.compose.project=${PG_PROJ}" --filter "label=com.docker.compose.service=postgres")
PG_STARTED_BEFORE=$(docker inspect --format '{{.State.StartedAt}}' "$PG_CID_BEFORE")

# 3g. Valid configuration passes preflight with running Postgres (and CHECK_FIXED_CONTAINER_NAME=true) and does NOT leak secrets
PREFLIGHT_RC=0
PREFLIGHT_OUT=$(env \
  BACKEND_REPO_DIR="$CLEAN_REPO" \
  BACKEND_PROJECT_NAME="$PG_PROJ" \
  BACKEND_ENV_FILE="$TMP_ROOT/valid.env" \
  BACKEND_COMPOSE_FILES="docker-compose.yml:$TMP_ROOT/test-ports.yml" \
  EXPECTED_EDGE_NETWORK="$EDGE_NET" \
  CHECK_FIXED_CONTAINER_NAME=true \
  REQUIRE_RUNNING_POSTGRES=true \
  "$CHECK_SCRIPT" preflight 2>&1) || PREFLIGHT_RC=$?
if [ "$PREFLIGHT_RC" -ne 0 ]; then
  echo "$PREFLIGHT_OUT" >&2
  fail "preflight failed on valid config (rc=$PREFLIGHT_RC)"
fi
if printf '%s' "$PREFLIGHT_OUT" | grep -Fq "$SENTINEL_SECRET"; then
  fail "preflight leaked secret value into output!"
fi
pass "preflight passes on valid self-hosted config with running Postgres and leaks zero secrets"

# 3h. Flyway Wave 1 (validate-only) passes on V1–V6
env \
  BACKEND_REPO_DIR="$CLEAN_REPO" \
  BACKEND_PROJECT_NAME="$PG_PROJ" \
  BACKEND_ENV_FILE="$TMP_ROOT/valid.env" \
  EXPECTED_EDGE_NETWORK="$EDGE_NET" \
  "$CHECK_SCRIPT" flyway --mode validate-only >/dev/null
pass "flyway --mode validate-only passes on clean V1–V6 schema"

# 3i. Checksum mismatch on V2 fails in BOTH validate-only and migrate modes
TAMPER_DIR="$TMP_ROOT/migrations-tampered"
cp -R "$CLEAN_REPO/src/main/resources/db/migration" "$TAMPER_DIR"
printf '\n-- tampered comment changing checksum\n' >> "$TAMPER_DIR/V2__stored_files.sql"
expect_nonzero env \
  BACKEND_REPO_DIR="$CLEAN_REPO" \
  BACKEND_PROJECT_NAME="$PG_PROJ" \
  BACKEND_ENV_FILE="$TMP_ROOT/valid.env" \
  EXPECTED_EDGE_NETWORK="$EDGE_NET" \
  MIGRATIONS_DIR="$TAMPER_DIR" \
  "$CHECK_SCRIPT" flyway --mode validate-only
expect_nonzero env \
  BACKEND_REPO_DIR="$CLEAN_REPO" \
  BACKEND_PROJECT_NAME="$PG_PROJ" \
  BACKEND_ENV_FILE="$TMP_ROOT/valid.env" \
  EXPECTED_EDGE_NETWORK="$EDGE_NET" \
  MIGRATIONS_DIR="$TAMPER_DIR" \
  "$CHECK_SCRIPT" flyway --mode migrate
pass "flyway rejects checksum mismatch in both validate-only and migrate modes"

# Upgrade a database with production notification history and preserve legacy classes.
docker exec -i "$PG_CID_BEFORE" psql -U postgres -d uniclass -v ON_ERROR_STOP=1 >/dev/null <<'SQL'
INSERT INTO users (id, lecturer_id, academic_unit_key, academic_issue_year, email, full_name, password_hash, role,
                   status, otp_failed_attempts, created_at, updated_at)
VALUES ('70000000-0000-0000-0000-000000000001', 'GV2603999', 'faculty-information-systems', 2026,
        'semester-legacy-lecturer@example.test', 'Test lecturer', 'unused', 'ROLE_LECTURER', 'ACTIVE', 0, now(), now());

INSERT INTO classes (id, lecturer_id, code, name, semester, invite_code, status, created_at)
SELECT gen_random_uuid(), '70000000-0000-0000-0000-000000000001', code, code, semester, code, status, now()
FROM (VALUES
    ('SEM-LEGACY-1', 'HK1 (2026-2027)', 'ACTIVE'),
    ('SEM-LEGACY-2', E'\thk1 2026-2027\t', 'ARCHIVED'),
    ('SEM-LEGACY-3', 'HK1(2026-2027)', 'ACTIVE'),
    ('SEM-LEGACY-4', '(()())', 'ACTIVE'),
    ('SEM-LEGACY-5', 'HK2 2024-2025', 'ARCHIVED')
) AS fixture(code, semester, status);
SQL
SEMESTER_MIGRATIONS="$TMP_ROOT/semester-migrations"
cp -R "$CLEAN_REPO/src/main/resources/db/migration" "$SEMESTER_MIGRATIONS"
MIGRATION_SOURCE="$REPO_ROOT/src/main/resources/db/migration"
cp "$MIGRATION_SOURCE"/V7__notification_deadline_claims.sql "$MIGRATION_SOURCE"/V8__notification_event.sql "$SEMESTER_MIGRATIONS/"
env BACKEND_REPO_DIR="$CLEAN_REPO" BACKEND_PROJECT_NAME="$PG_PROJ" \
  BACKEND_ENV_FILE="$TMP_ROOT/valid.env" EXPECTED_EDGE_NETWORK="$EDGE_NET" \
  MIGRATIONS_DIR="$SEMESTER_MIGRATIONS" "$CHECK_SCRIPT" flyway --mode migrate >/dev/null
cp "$MIGRATION_SOURCE"/V8_1__notification_intent.sql "$MIGRATION_SOURCE"/V8_2__redact_grade_notification_payloads.sql \
  "$MIGRATION_SOURCE"/V9__semesters_and_public_enrollment.sql \
  "$MIGRATION_SOURCE"/V9_1__admin_class_write_requests.sql "$MIGRATION_SOURCE"/V9_2__share_class_write_requests.sql "$SEMESTER_MIGRATIONS/"

for attempt in 1 2; do
  env BACKEND_REPO_DIR="$CLEAN_REPO" BACKEND_PROJECT_NAME="$PG_PROJ" \
    BACKEND_ENV_FILE="$TMP_ROOT/valid.env" EXPECTED_EDGE_NETWORK="$EDGE_NET" \
    MIGRATIONS_DIR="$SEMESTER_MIGRATIONS" "$CHECK_SCRIPT" flyway --mode migrate >/dev/null
done

docker exec -i "$PG_CID_BEFORE" psql -U postgres -d uniclass -v ON_ERROR_STOP=1 >/dev/null <<'SQL'
DO $$
BEGIN
    IF (SELECT count(DISTINCT semester_id) FROM classes WHERE code IN ('SEM-LEGACY-1', 'SEM-LEGACY-2', 'SEM-LEGACY-3')) <> 1
        OR (SELECT count(*) FROM classes c JOIN semesters s ON s.id = c.semester_id
            WHERE c.code LIKE 'SEM-LEGACY-%' AND c.semester = s.name AND c.invite_code = c.code
            AND c.visibility_override = 'FORCE_PRIVATE'
            AND s.start_date IS NULL AND s.end_date IS NULL AND s.auto_archive_at IS NULL
            AND (CASE c.code
                WHEN 'SEM-LEGACY-2' THEN c.status = 'ARCHIVED' AND s.status = 'ACTIVE'
                WHEN 'SEM-LEGACY-4' THEN c.status = 'ACTIVE' AND s.name = 'Học kỳ cũ chưa có tên'
                WHEN 'SEM-LEGACY-5' THEN c.status = 'ARCHIVED' AND s.status = 'ARCHIVED'
                ELSE c.status = 'ACTIVE' AND s.status = 'ACTIVE'
            END)) <> 5 THEN
        RAISE EXCEPTION 'legacy semester backfill does not preserve class state and invite codes';
    END IF;
END $$;
SQL
SEMESTER_MIGRATION_ROWS=$(docker exec "$PG_CID_BEFORE" psql -U postgres -d uniclass -tAc \
  "SELECT count(*) FROM flyway_schema_history WHERE version = '9' AND success")
[ "$SEMESTER_MIGRATION_ROWS" = 1 ] || fail "expected exactly one successful V9 row"
pass "V9 backfills legacy semester names while retaining class state and invite codes"

# 3j. Pending V10 blocks Wave 1 (validate-only), applies cleanly in Wave 2 (migrate), and is idempotent on retry
PROBE_MIGRATIONS="$TMP_ROOT/migrations-v10"
cp -R "$SEMESTER_MIGRATIONS" "$PROBE_MIGRATIONS"
cp "$MIGRATION_SOURCE"/V10__grade_drafts_and_original_filenames.sql "$PROBE_MIGRATIONS/"

expect_nonzero env \
  BACKEND_REPO_DIR="$CLEAN_REPO" \
  BACKEND_PROJECT_NAME="$PG_PROJ" \
  BACKEND_ENV_FILE="$TMP_ROOT/valid.env" \
  EXPECTED_EDGE_NETWORK="$EDGE_NET" \
  MIGRATIONS_DIR="$PROBE_MIGRATIONS" \
  "$CHECK_SCRIPT" flyway --mode validate-only

PROBE_EXISTS=$(docker exec "$PG_CID_BEFORE" psql -U postgres -d uniclass -tAc "SELECT to_regclass('public.grade_drafts') IS NOT NULL;")
[ "$PROBE_EXISTS" = "f" ] || fail "validate-only must not apply V10"
pass "flyway --mode validate-only blocks pending V10 without modifying schema"

env \
  BACKEND_REPO_DIR="$CLEAN_REPO" \
  BACKEND_PROJECT_NAME="$PG_PROJ" \
  BACKEND_ENV_FILE="$TMP_ROOT/valid.env" \
  EXPECTED_EDGE_NETWORK="$EDGE_NET" \
  MIGRATIONS_DIR="$PROBE_MIGRATIONS" \
  "$CHECK_SCRIPT" flyway --mode migrate >/dev/null

# Retry same SHA in Wave 2 must succeed idempotently with exactly 1 V10 row
env \
  BACKEND_REPO_DIR="$CLEAN_REPO" \
  BACKEND_PROJECT_NAME="$PG_PROJ" \
  BACKEND_ENV_FILE="$TMP_ROOT/valid.env" \
  EXPECTED_EDGE_NETWORK="$EDGE_NET" \
  MIGRATIONS_DIR="$PROBE_MIGRATIONS" \
  "$CHECK_SCRIPT" flyway --mode migrate >/dev/null

PROBE_ROWS=$(docker exec "$PG_CID_BEFORE" psql -U postgres -d uniclass -tAc \
  "SELECT count(*) FROM flyway_schema_history WHERE version = '10' AND success = true;")
[ "$PROBE_ROWS" = "1" ] || fail "expected exactly 1 successful V10 row, got $PROBE_ROWS"
pass "flyway --mode migrate applies pending V10 and is idempotent on retry"
# Verify the real V10 schema and app-role grants without writing to production.
V10_SCHEMA=$(docker exec "$PG_CID_BEFORE" psql -U postgres -d uniclass -tAc "SELECT to_regclass('public.grade_drafts') IS NOT NULL AND EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema='public' AND table_name='stored_files' AND column_name='original_filename') AND has_table_privilege('uniclass_app','public.grade_drafts','SELECT') AND has_table_privilege('uniclass_app','public.grade_drafts','INSERT') AND has_table_privilege('uniclass_app','public.grade_drafts','UPDATE') AND has_table_privilege('uniclass_app','public.grade_drafts','DELETE');")
[ "$V10_SCHEMA" = "t" ] || fail "V10 schema or app-role grants are missing"
pass "real V10 creates grade_drafts and original_filename with required app-role access"


# Verify additive V11 upgrade and retry against the V10 schema.
cp "$MIGRATION_SOURCE"/V11__grade_draft_snapshot_and_notification_acceptance.sql "$PROBE_MIGRATIONS/"
for attempt in 1 2; do
  env BACKEND_REPO_DIR="$CLEAN_REPO" BACKEND_PROJECT_NAME="$PG_PROJ" \
    BACKEND_ENV_FILE="$TMP_ROOT/valid.env" EXPECTED_EDGE_NETWORK="$EDGE_NET" \
    MIGRATIONS_DIR="$PROBE_MIGRATIONS" "$CHECK_SCRIPT" flyway --mode migrate >/dev/null
done
V11_ROWS=$(docker exec "$PG_CID_BEFORE" psql -U postgres -d uniclass -tAc "SELECT count(*) FROM flyway_schema_history WHERE version = '11' AND success")
[ "$V11_ROWS" = "1" ] || fail "expected exactly one successful V11 row"
V11_SCHEMA=$(docker exec "$PG_CID_BEFORE" psql -U postgres -d uniclass -tAc "SELECT count(*) FROM information_schema.columns WHERE table_schema='public' AND ((table_name='grade_drafts' AND column_name IN ('submission_id','submitted_at','snapshot_captured')) OR (table_name='submissions' AND column_name='grade_notification_pending'))")
[ "$V11_SCHEMA" = "4" ] || fail "V11 schema incomplete"
pass "V11 upgrade preserves V10 and is idempotent on retry"

# Upgrade a V11 draft without treating it as reviewed by the new API.
docker exec -i "$PG_CID_BEFORE" psql -U postgres -d uniclass -v ON_ERROR_STOP=1 >/dev/null <<'SQL'
INSERT INTO users (id, student_id, academic_unit_key, academic_issue_year, email, full_name, password_hash,
                   role, status, otp_failed_attempts, created_at, updated_at, education_program)
SELECT '70000000-0000-0000-0000-000000000002', 'SV26' || lpad(unit_number::text, 2, '0') || '999',
       unit_key, 2026, 'draft-legacy-student@example.test', 'Test student', 'unused',
       role, 'ACTIVE', 0, now(), now(), education_program
FROM academic_units WHERE unit_key = 'major-information-systems';

INSERT INTO assignments (id, class_id, title, created_at, deadline)
SELECT '70000000-0000-0000-0000-000000000003', id, 'Existing assignment', now(), now() + interval '1 day'
FROM classes WHERE code = 'SEM-LEGACY-1';

INSERT INTO grade_drafts (assignment_id, student_id, score, snapshot_captured)
VALUES ('70000000-0000-0000-0000-000000000003', '70000000-0000-0000-0000-000000000002', 7.5, true);
SQL

cp "$MIGRATION_SOURCE"/V12__grade_draft_revision.sql "$PROBE_MIGRATIONS/"
for attempt in 1 2; do
  env BACKEND_REPO_DIR="$CLEAN_REPO" BACKEND_PROJECT_NAME="$PG_PROJ" \
    BACKEND_ENV_FILE="$TMP_ROOT/valid.env" EXPECTED_EDGE_NETWORK="$EDGE_NET" \
    MIGRATIONS_DIR="$PROBE_MIGRATIONS" "$CHECK_SCRIPT" flyway --mode migrate >/dev/null
done

V12_ROWS=$(docker exec "$PG_CID_BEFORE" psql -U postgres -d uniclass -tAc \
  "SELECT count(*) FROM flyway_schema_history WHERE version = '12' AND success")
[ "$V12_ROWS" = "1" ] || fail "expected exactly one successful V12 row"

docker exec -i "$PG_CID_BEFORE" psql -U postgres -d uniclass -v ON_ERROR_STOP=1 >/dev/null <<'SQL'
SET ROLE uniclass_app;
DO $$
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM grade_drafts
        WHERE assignment_id = '70000000-0000-0000-0000-000000000003'
          AND student_id = '70000000-0000-0000-0000-000000000002'
          AND score = 7.5 AND revision IS NULL
    ) THEN
        RAISE EXCEPTION 'V12 must retain the existing draft and require a new revision';
    END IF;
END $$;
SQL
pass "V12 retains the V11 draft without a revision and is idempotent on retry"

# Rehearse upgrade from the deployed V13 schema with a pending account OTP.
cp "$MIGRATION_SOURCE"/V13__web_admin_business_data.sql "$PROBE_MIGRATIONS/"
env BACKEND_REPO_DIR="$CLEAN_REPO" BACKEND_PROJECT_NAME="$PG_PROJ" \
  BACKEND_ENV_FILE="$TMP_ROOT/valid.env" EXPECTED_EDGE_NETWORK="$EDGE_NET" \
  MIGRATIONS_DIR="$PROBE_MIGRATIONS" "$CHECK_SCRIPT" flyway --mode migrate >/dev/null

docker exec -i "$PG_CID_BEFORE" psql -U postgres -d uniclass -v ON_ERROR_STOP=1 >/dev/null <<'SQL'
SET ROLE uniclass_app;
UPDATE users
SET otp_code = repeat('a', 64), otp_purpose = 'FORGOT_PASSWORD', otp_expires_at = now() + interval '5 minutes'
WHERE id = '70000000-0000-0000-0000-000000000002';
SQL

cp "$MIGRATION_SOURCE"/V14__change_password_otp_purpose.sql "$PROBE_MIGRATIONS/"
expect_nonzero env \
  BACKEND_REPO_DIR="$CLEAN_REPO" BACKEND_PROJECT_NAME="$PG_PROJ" \
  BACKEND_ENV_FILE="$TMP_ROOT/valid.env" EXPECTED_EDGE_NETWORK="$EDGE_NET" \
  MIGRATIONS_DIR="$PROBE_MIGRATIONS" "$CHECK_SCRIPT" flyway --mode validate-only

for attempt in 1 2; do
  env BACKEND_REPO_DIR="$CLEAN_REPO" BACKEND_PROJECT_NAME="$PG_PROJ" \
    BACKEND_ENV_FILE="$TMP_ROOT/valid.env" EXPECTED_EDGE_NETWORK="$EDGE_NET" \
    MIGRATIONS_DIR="$PROBE_MIGRATIONS" "$CHECK_SCRIPT" flyway --mode migrate >/dev/null
done

V14_ROWS=$(docker exec "$PG_CID_BEFORE" psql -U postgres -d uniclass -tAc \
  "SELECT count(*) FROM flyway_schema_history WHERE version = '14' AND success")
[ "$V14_ROWS" = "1" ] || fail "expected exactly one successful V14 row"

docker exec -i "$PG_CID_BEFORE" psql -U postgres -d uniclass -v ON_ERROR_STOP=1 >/dev/null <<'SQL'
SET ROLE uniclass_app;
DO $$
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM users WHERE id = '70000000-0000-0000-0000-000000000002'
          AND otp_purpose = 'FORGOT_PASSWORD' AND otp_code = repeat('a', 64)
    ) THEN
        RAISE EXCEPTION 'V14 must preserve a pending account OTP';
    END IF;
END $$;
UPDATE users SET otp_purpose = 'CHANGE_PASSWORD'
WHERE id = '70000000-0000-0000-0000-000000000002';
SQL
pass "V14 upgrades V13, preserves pending OTP, and is idempotent"

# 3k. Broken V15 migration fails in Wave 2 and leaves Postgres container untouched
BROKEN_MIGRATIONS="$TMP_ROOT/migrations-v15-bad"
cp -R "$PROBE_MIGRATIONS" "$BROKEN_MIGRATIONS"
cat > "$BROKEN_MIGRATIONS/V15__broken_migration.sql" <<'SQL'
CREATE TABLE broken_syntax_here ( id INVALID_TYPE_XYZ );
SQL

expect_nonzero env \
  BACKEND_REPO_DIR="$CLEAN_REPO" \
  BACKEND_PROJECT_NAME="$PG_PROJ" \
  BACKEND_ENV_FILE="$TMP_ROOT/valid.env" \
  EXPECTED_EDGE_NETWORK="$EDGE_NET" \
  MIGRATIONS_DIR="$BROKEN_MIGRATIONS" \
  "$CHECK_SCRIPT" flyway --mode migrate

env \
  BACKEND_PROJECT_NAME="$PG_PROJ" \
  EXPECTED_POSTGRES_VOLUME="$PG_VOL" \
  "$CHECK_SCRIPT" verify-postgres-unchanged "$PG_CID_BEFORE" "$PG_STARTED_BEFORE" >/dev/null
pass "broken V15 migration stops Wave 2 and Postgres keeps exact container ID and StartedAt"

# 3l. preserve-rollback tags the exact running container Image ID and verifies resolution
ROLLBACK_OUT=$(env \
  BACKEND_PROJECT_NAME="$PG_PROJ" \
  TARGET_SERVICE=postgres \
  ROLLBACK_TAG_PREFIX="uniclass-tdd-prev-${TEST_ID}" \
  "$CHECK_SCRIPT" preserve-rollback)
TEST_ROLLBACK_TAG=$(printf '%s\n' "$ROLLBACK_OUT" | sed -n 's/^ROLLBACK_TAG=//p')
EXPECTED_IMG_ID=$(docker inspect --format '{{.Image}}' "$PG_CID_BEFORE")
[ -n "$TEST_ROLLBACK_TAG" ] || fail "preserve-rollback did not print ROLLBACK_TAG"
[ "$(docker image inspect --format '{{.Id}}' "$TEST_ROLLBACK_TAG")" = "$EXPECTED_IMG_ID" ] \
  || fail "rollback tag did not resolve to running container image ID"
pass "preserve-rollback tags exact running container image ID and verifies tag resolution"

# Simulate a retry after a different candidate exited. The last serving image tag must survive.
retry_project="retry-$TEST_ID"
retry_service() {
  BACKEND_PROJECT_NAME="$retry_project" ROLLBACK_TAG_PREFIX="uniclass-tdd-prev-$TEST_ID" \
    "$CHECK_SCRIPT" preserve-rollback
}
expect_nonzero retry_service
ALLOW_NO_PREVIOUS_CONTAINER=true retry_service >/dev/null
for n in 1 2; do
  docker run --name "retry-$n-$TEST_ID" --label "com.docker.compose.project=$retry_project" \
    --label com.docker.compose.service=edulens-backend --entrypoint /bin/true nginx:1.28-alpine
  if [ "$n" = 1 ]; then
    retry_output=$(retry_service)
    candidate_image=$(docker inspect --format '{{.Image}}' "retry-$n-$TEST_ID")
    candidate_digest=${candidate_image#sha256:}
    expect_nonzero docker image inspect "uniclass-tdd-prev-$TEST_ID:${candidate_digest:0:12}"
    grep -Fxq "ROLLBACK_TAG=" <<< "$retry_output" || fail "exited candidate advertised as rollback image"
    [ "$(docker image inspect --format '{{.Id}}' "$TEST_ROLLBACK_TAG")" = "$EXPECTED_IMG_ID" ] \
      || fail "retry lost previous rollback image"
  else
    expect_nonzero retry_service
    ALLOW_NO_PREVIOUS_CONTAINER=true expect_nonzero retry_service
  fi
done
pass "retry permits one exited service, preserves rollback and rejects ambiguous stopped services"

# ==============================================================================
# 4. verify-https-api tests (Section 5)
# ==============================================================================
MOCK_PORT=$((18500 + ($$ % 1000)))
STATE_FILE="$TMP_ROOT/http_count"
printf '0' > "$STATE_FILE"

python3 - "$MOCK_PORT" "$STATE_FILE" <<'PY' &
import http.server, json, pathlib, sys

port = int(sys.argv[1])
state_file = pathlib.Path(sys.argv[2])

class Handler(http.server.BaseHTTPRequestHandler):
    def log_message(self, fmt, *args):
        pass
    def do_GET(self):
        if self.path == "/spa-200":
            body = b"<!doctype html><html><body>SPA</body></html>"
            self.send_response(200)
            self.send_header("Content-Type", "text/html; charset=utf-8")
            self.send_header("Content-Length", str(len(body)))
            self.end_headers()
            self.wfile.write(body)
        elif self.path == "/bad-502":
            body = b"Bad Gateway"
            self.send_response(502)
            self.send_header("Content-Type", "text/plain")
            self.send_header("Content-Length", str(len(body)))
            self.end_headers()
            self.wfile.write(body)
        elif self.path == "/wrong-401":
            body = json.dumps({"success": False, "code": 40199}).encode()
            self.send_response(401)
            self.send_header("Content-Type", "application/json")
            self.send_header("Content-Length", str(len(body)))
            self.end_headers()
            self.wfile.write(body)
        elif self.path == "/array-401":
            body = b"[]"
            self.send_response(401)
            self.send_header("Content-Type", "application/json")
            self.send_header("Content-Length", str(len(body)))
            self.end_headers()
            self.wfile.write(body)
        elif self.path == "/flaky-then-40100":
            n = int(state_file.read_text()) + 1
            state_file.write_text(str(n))
            if n < 3:
                body = b"Upstream starting"
                self.send_response(502)
                self.send_header("Content-Type", "text/plain")
                self.send_header("Content-Length", str(len(body)))
                self.end_headers()
                self.wfile.write(body)
            else:
                body = json.dumps({
                    "success": False,
                    "code": 40100,
                    "message": "Unauthorized"
                }).encode()
                self.send_response(401)
                self.send_header("Content-Type", "application/json;charset=UTF-8")
                self.send_header("Content-Length", str(len(body)))
                self.end_headers()
                self.wfile.write(body)

http.server.HTTPServer(("127.0.0.1", port), Handler).serve_forever()
PY
HTTP_PID=$!
sleep 0.4

expect_nonzero env VERIFY_RETRIES=2 VERIFY_DELAY_SEC=0 \
  "$CHECK_SCRIPT" verify-https-api "http://127.0.0.1:${MOCK_PORT}/spa-200"
pass "verify-https-api rejects HTTP 200 HTML SPA fallback"

expect_nonzero env VERIFY_RETRIES=2 VERIFY_DELAY_SEC=0 \
  "$CHECK_SCRIPT" verify-https-api "http://127.0.0.1:${MOCK_PORT}/bad-502"
pass "verify-https-api rejects HTTP 502 upstream failure"

expect_nonzero env VERIFY_RETRIES=2 VERIFY_DELAY_SEC=0 \
  "$CHECK_SCRIPT" verify-https-api "http://127.0.0.1:${MOCK_PORT}/wrong-401"
pass "verify-https-api rejects HTTP 401 with unexpected JSON code"

ARRAY_RC=0
ARRAY_OUT=$(env VERIFY_RETRIES=2 VERIFY_DELAY_SEC=0 \
  "$CHECK_SCRIPT" verify-https-api "http://127.0.0.1:${MOCK_PORT}/array-401" 2>&1) || ARRAY_RC=$?
[ "$ARRAY_RC" -ne 0 ] || fail "verify-https-api accepted non-object JSON []"
if ! printf '%s' "$ARRAY_OUT" | grep -Fq "HTTP 401 JSON root is not an object"; then
  echo "$ARRAY_OUT" >&2
  fail "verify-https-api did not emit clean non-object JSON diagnostic"
fi
if printf '%s' "$ARRAY_OUT" | grep -Eq "Traceback|AttributeError"; then
  echo "$ARRAY_OUT" >&2
  fail "verify-https-api crashed with Python traceback on non-object JSON []"
fi
pass "verify-https-api cleanly rejects non-object HTTP 401 JSON without AttributeError"

env VERIFY_RETRIES=4 VERIFY_DELAY_SEC=0 \
  "$CHECK_SCRIPT" verify-https-api "http://127.0.0.1:${MOCK_PORT}/flaky-then-40100" >/dev/null
pass "verify-https-api retries transient 502 and accepts HTTP 401 JSON code=40100"

echo "ALL $PASS_COUNT BACKEND CHECK REGRESSION TESTS PASSED"
