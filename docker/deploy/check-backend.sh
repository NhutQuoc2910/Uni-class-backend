#!/usr/bin/env bash
set -euo pipefail

usage() {
  cat >&2 <<'EOF'
Usage:
  check-backend.sh verify-surefire-it [--test-src-dir DIR] [--reports-dir DIR]
  check-backend.sh checkout-sha <deploy_sha>
  check-backend.sh preflight
  check-backend.sh preserve-rollback
  check-backend.sh flyway --mode <validate-only|migrate>
  check-backend.sh verify-postgres-unchanged <expected_container_id> <expected_started_at>
  check-backend.sh verify-https-api [url]
EOF
  exit 2
}

BACKEND_REPO_DIR="${BACKEND_REPO_DIR:-$PWD}"
BACKEND_PROJECT_NAME="${BACKEND_PROJECT_NAME:-uni-class-backend}"
BACKEND_ENV_FILE="${BACKEND_ENV_FILE:-$HOME/.config/uniclass/backend-self-hosted.env}"
BACKEND_COMPOSE_FILES="${BACKEND_COMPOSE_FILES:-docker-compose.yml:compose.self-hosted.yml}"
EXPECTED_DB_NAME="${EXPECTED_DB_NAME:-uniclass}"
EXPECTED_EDGE_NETWORK="${EXPECTED_EDGE_NETWORK:-uniclass-edge}"
EXPECTED_POSTGRES_VOLUME="${EXPECTED_POSTGRES_VOLUME:-${BACKEND_PROJECT_NAME}_uniclass-postgres}"
EXPECTED_UPLOADS_VOLUME="${EXPECTED_UPLOADS_VOLUME:-${BACKEND_PROJECT_NAME}_uniclass-uploads}"
REQUIRE_RUNNING_POSTGRES="${REQUIRE_RUNNING_POSTGRES:-true}"
CHECK_FIXED_CONTAINER_NAME="${CHECK_FIXED_CONTAINER_NAME:-true}"
MIN_FREE_DISK_KB="${MIN_FREE_DISK_KB:-2097152}"

SCRIPT_TMP_DIR=$(mktemp -d)
chmod 0700 "$SCRIPT_TMP_DIR"
TMP_SEQ=0
cleanup_tmp_dirs() {
  [ -n "${SCRIPT_TMP_DIR:-}" ] && rm -rf "$SCRIPT_TMP_DIR" || true
}
trap cleanup_tmp_dirs EXIT

make_private_tmp_dir() {
  TMP_SEQ=$((TMP_SEQ + 1))
  local d="$SCRIPT_TMP_DIR/sub-$TMP_SEQ"
  mkdir -p "$d"
  chmod 0700 "$d"
  printf '%s\n' "$d"
}

COMPOSE_FILE_ARGS=()
build_compose_file_args() {
  COMPOSE_FILE_ARGS=()
  local IFS=':'
  local f
  for f in $BACKEND_COMPOSE_FILES; do
    [ -n "$f" ] || continue
    case "$f" in
      /*) COMPOSE_FILE_ARGS+=(-f "$f") ;;
      *)  COMPOSE_FILE_ARGS+=(-f "$BACKEND_REPO_DIR/$f") ;;
    esac
  done
  if [ "${#COMPOSE_FILE_ARGS[@]}" -eq 0 ]; then
    echo "ERROR: BACKEND_COMPOSE_FILES produced zero compose files" >&2
    exit 1
  fi
}

run_compose() {
  build_compose_file_args
  (
    cd "$BACKEND_REPO_DIR"
    UNICLASS_ENV_FILE="$BACKEND_ENV_FILE" \
      docker compose --env-file "$BACKEND_ENV_FILE" -p "$BACKEND_PROJECT_NAME" \
      "${COMPOSE_FILE_ARGS[@]}" "$@"
  )
}

get_service_container_id() {
  local project=$1
  local service=$2
  local ids
  ids=$(docker ps -aq \
    --filter "label=com.docker.compose.project=${project}" \
    --filter "label=com.docker.compose.service=${service}")
  local count
  count=$(printf '%s\n' "$ids" | sed '/^$/d' | wc -l | tr -d ' ')
  if [ "$count" -ne 1 ]; then
    echo "ERROR: expected exactly 1 container for ${project}/${service}, found ${count}" >&2
    return 1
  fi
  printf '%s\n' "$ids" | sed '/^$/d'
}

verify_postgres_container() {
  local expected_cid=${1:-}
  local expected_started=${2:-}
  local cid
  cid=$(get_service_container_id "$BACKEND_PROJECT_NAME" "postgres")

  if [ -n "$expected_cid" ] && [ "$cid" != "$expected_cid" ]; then
    echo "ERROR: postgres container ID changed ($expected_cid -> $cid)" >&2
    return 1
  fi

  python3 - "$cid" "$BACKEND_PROJECT_NAME" "$EXPECTED_POSTGRES_VOLUME" "$expected_started" <<'PY'
import json, subprocess, sys

cid, project, expected_vol, expected_started = sys.argv[1:5]
raw = subprocess.check_output(["docker", "inspect", cid], text=True)
info = json.loads(raw)[0]

labels = (info.get("Config") or {}).get("Labels") or {}
if labels.get("com.docker.compose.project") != project or labels.get("com.docker.compose.service") != "postgres":
    raise SystemExit(f"ERROR: postgres container labels mismatch: {labels.get('com.docker.compose.project')}/{labels.get('com.docker.compose.service')}")

state = info.get("State") or {}
if state.get("Status") != "running":
    raise SystemExit(f"ERROR: postgres container is not running (status={state.get('Status')})")

health = (state.get("Health") or {}).get("Status")
if health != "healthy":
    raise SystemExit(f"ERROR: postgres container is not healthy (health={health})")

started_at = state.get("StartedAt") or ""
if expected_started and started_at != expected_started:
    raise SystemExit(f"ERROR: postgres StartedAt changed ({expected_started} -> {started_at})")

mounts = [m for m in (info.get("Mounts") or []) if m.get("Destination") == "/var/lib/postgresql/data"]
if len(mounts) != 1 or mounts[0].get("Type") != "volume" or mounts[0].get("Name") != expected_vol:
    raise SystemExit(f"ERROR: postgres /var/lib/postgresql/data mount mismatch (expected volume {expected_vol})")

db_net = ((info.get("NetworkSettings") or {}).get("Networks") or {}).get(f"{project}_database") or {}
dns_names = set(db_net.get("DNSNames") or []) | set(db_net.get("Aliases") or [])
if "postgres" not in dns_names:
    raise SystemExit(f"ERROR: postgres container is missing DNS alias 'postgres' on {project}_database (got {sorted(dns_names)})")

print(f"POSTGRES_OK: container={cid[:12]} health={health} volume={expected_vol} started_at={started_at}")
PY
}

cmd_verify_surefire_it() {
  local test_src_dir="$BACKEND_REPO_DIR/src/test/java"
  local reports_dir="$BACKEND_REPO_DIR/target/surefire-reports"
  while [ $# -gt 0 ]; do
    case "$1" in
      --test-src-dir) test_src_dir=$2; shift 2 ;;
      --reports-dir)  reports_dir=$2; shift 2 ;;
      *) echo "ERROR: unknown argument to verify-surefire-it: $1" >&2; exit 2 ;;
    esac
  done

  python3 - "$test_src_dir" "$reports_dir" <<'PY'
import pathlib, sys, xml.etree.ElementTree as ET

src_dir = pathlib.Path(sys.argv[1])
rep_dir = pathlib.Path(sys.argv[2])

if not src_dir.is_dir():
    raise SystemExit(f"ERROR: test source directory not found: {src_dir}")
if not rep_dir.is_dir():
    raise SystemExit(f"ERROR: Surefire reports directory not found: {rep_dir}")

it_files = sorted(src_dir.rglob("*PostgresIT.java"))
if not it_files:
    raise SystemExit(f"ERROR: no *PostgresIT.java files found under {src_dir}")

total_tests = 0
errors_list = []

for java_file in it_files:
    rel = java_file.relative_to(src_dir).with_suffix("")
    fqcn = ".".join(rel.parts)
    report = rep_dir / f"TEST-{fqcn}.xml"
    if not report.is_file():
        errors_list.append(f"missing Surefire XML report for {fqcn} ({report})")
        continue
    root = ET.parse(report).getroot()
    suites = [root] if root.tag == "testsuite" else root.findall(".//testsuite")
    if not suites:
        errors_list.append(f"no <testsuite> element in {report}")
        continue
    tests = sum(int(s.attrib.get("tests", "0")) for s in suites)
    failures = sum(int(s.attrib.get("failures", "0")) for s in suites)
    errors = sum(int(s.attrib.get("errors", "0")) for s in suites)
    skipped = sum(int(s.attrib.get("skipped", "0")) for s in suites)
    if tests < 1 or failures != 0 or errors != 0 or skipped != 0:
        errors_list.append(
            f"{fqcn}: tests={tests}, failures={failures}, errors={errors}, skipped={skipped}"
        )
    total_tests += tests

if errors_list:
    for item in errors_list:
        print(f"ERROR: {item}", file=sys.stderr)
    raise SystemExit(1)

print(
    f"SUREFIRE_IT_OK: verified {len(it_files)} *PostgresIT classes ({total_tests} tests, 0 failures, 0 errors, 0 skipped)"
)
PY
}

cmd_checkout_sha() {
  local deploy_sha=${1:-}
  [ -n "$deploy_sha" ] || { echo "ERROR: checkout-sha requires <deploy_sha>" >&2; exit 2; }
  local expected_branch="${EXPECTED_BRANCH:-main}"
  local remote="${GIT_REMOTE:-origin}"

  (
    cd "$BACKEND_REPO_DIR"
    local cur_branch
    cur_branch=$(git branch --show-current)
    if [ "$cur_branch" != "$expected_branch" ]; then
      echo "ERROR: checkout is on branch '${cur_branch:-DETACHED}', expected '${expected_branch}'" >&2
      exit 1
    fi

    local dirty
    dirty=$(git status --porcelain --untracked-files=all)
    if [ -n "$dirty" ]; then
      echo "ERROR: checkout in $BACKEND_REPO_DIR is not clean; refusing deployment" >&2
      exit 1
    fi

    git fetch "$remote" "$expected_branch"
    local remote_sha local_sha
    remote_sha=$(git rev-parse FETCH_HEAD)
    local_sha=$(git rev-parse HEAD)

    if ! git merge-base --is-ancestor "$local_sha" "$remote_sha"; then
      echo "ERROR: local HEAD ($local_sha) has diverged from $remote/$expected_branch ($remote_sha)" >&2
      exit 1
    fi

    if ! git cat-file -e "${deploy_sha}^{commit}" 2>/dev/null; then
      echo "ERROR: deploy SHA $deploy_sha is not a valid commit object" >&2
      exit 1
    fi

    if [ "$remote_sha" != "$deploy_sha" ]; then
      if git merge-base --is-ancestor "$deploy_sha" "$remote_sha"; then
        echo "SKIP_SUPERSEDED_SHA: $deploy_sha is older than $remote/$expected_branch ($remote_sha); skipping deployment"
        exit 10
      fi
      echo "ERROR: deploy SHA $deploy_sha is not an ancestor of $remote/$expected_branch ($remote_sha)" >&2
      exit 1
    fi

    git merge --ff-only "$deploy_sha"
    if [ "$(git rev-parse HEAD)" != "$deploy_sha" ]; then
      echo "ERROR: HEAD after fast-forward does not match $deploy_sha" >&2
      exit 1
    fi
    echo "CHECKOUT_OK: HEAD=$deploy_sha"
  )
}

check_env_file_security() {
  local env_path=$1
  if [ ! -f "$env_path" ] || [ ! -s "$env_path" ]; then
    echo "ERROR: required env file missing or empty: $env_path" >&2
    exit 1
  fi
  local owner mode
  owner=$(stat -c '%u' "$env_path")
  mode=$(stat -c '%a' "$env_path")
  if [ "$owner" != "$(id -u)" ]; then
    echo "ERROR: env file $env_path is owned by UID $owner, expected $(id -u)" >&2
    exit 1
  fi
  if [ $(( 8#$mode & 8#077 )) -ne 0 ]; then
    echo "ERROR: env file $env_path has insecure mode $mode (expected 0600 or stricter)" >&2
    exit 1
  fi
}

check_disk_space() {
  local path=$1
  local min_kb=$2
  local avail_kb
  avail_kb=$(df -Pk "$path" | awk 'NR==2 {print $4}')
  if [ -z "$avail_kb" ] || [ "$avail_kb" -lt "$min_kb" ]; then
    echo "ERROR: insufficient free disk space at $path (${avail_kb:-0} KiB < ${min_kb} KiB)" >&2
    exit 1
  fi
}

cmd_preflight() {
  check_env_file_security "$BACKEND_ENV_FILE"

  local tmp_dir
  tmp_dir=$(make_private_tmp_dir)

  if ! run_compose --profile migration config --format json > "$tmp_dir/config.json" 2> "$tmp_dir/config.err"; then
    echo "ERROR: docker compose config validation failed:" >&2
    cat "$tmp_dir/config.err" >&2
    exit 1
  fi

  local fixed_cname
  fixed_cname=$(python3 - \
    "$tmp_dir/config.json" \
    "$BACKEND_PROJECT_NAME" \
    "$EXPECTED_DB_NAME" \
    "$EXPECTED_EDGE_NETWORK" \
    "$EXPECTED_POSTGRES_VOLUME" \
    "$EXPECTED_UPLOADS_VOLUME" <<'PY'
import json, pathlib, subprocess, sys

cfg_path, proj, db_name, edge_net, pg_vol, up_vol = sys.argv[1:7]
cfg = json.loads(pathlib.Path(cfg_path).read_text(encoding="utf-8"))

if cfg.get("name") != proj:
    raise SystemExit(f"ERROR: compose project name is {cfg.get('name')!r}, expected {proj!r}")

services = cfg.get("services") or {}
volumes = cfg.get("volumes") or {}
networks = cfg.get("networks") or {}

for required_svc in ("postgres", "migrate", "edulens-backend"):
    if required_svc not in services:
        raise SystemExit(f"ERROR: missing service {required_svc!r} in merged compose config")

def assert_volume_mount(svc_name: str, target_path: str, expected_docker_vol: str) -> None:
    svc = services[svc_name]
    matches = [v for v in (svc.get("volumes") or []) if v.get("target") == target_path]
    if len(matches) != 1:
        raise SystemExit(f"ERROR: {svc_name} must have exactly 1 mount at {target_path}, found {len(matches)}")
    m = matches[0]
    if m.get("type") != "volume":
        raise SystemExit(f"ERROR: {svc_name} mount at {target_path} must be type 'volume', got {m.get('type')!r}")
    src_key = m.get("source")
    resolved = (volumes.get(src_key) or {}).get("name")
    if resolved != expected_docker_vol:
        raise SystemExit(
            f"ERROR: {svc_name} mount at {target_path} resolves to {resolved!r}, expected {expected_docker_vol!r}"
        )

pg_env = services["postgres"].get("environment") or {}
if pg_env.get("POSTGRES_DB") != db_name:
    raise SystemExit(f"ERROR: postgres POSTGRES_DB is {pg_env.get('POSTGRES_DB')!r}, expected {db_name!r}")
for key in ("POSTGRES_PASSWORD", "DB_PASSWORD", "DB_MIGRATION_PASSWORD"):
    if not pg_env.get(key):
        raise SystemExit(f"ERROR: postgres required secret {key} is empty")
assert_volume_mount("postgres", "/var/lib/postgresql/data", pg_vol)

mig_env = services["migrate"].get("environment") or {}
expected_jdbc = f"jdbc:postgresql://postgres:5432/{db_name}"
if mig_env.get("FLYWAY_URL") != expected_jdbc:
    raise SystemExit(f"ERROR: migrate FLYWAY_URL is {mig_env.get('FLYWAY_URL')!r}, expected {expected_jdbc!r}")
if mig_env.get("FLYWAY_USER") != "uniclass_migrator":
    raise SystemExit(f"ERROR: migrate FLYWAY_USER is {mig_env.get('FLYWAY_USER')!r}, expected 'uniclass_migrator'")
if not mig_env.get("FLYWAY_PASSWORD"):
    raise SystemExit("ERROR: migrate FLYWAY_PASSWORD is empty")

be = services["edulens-backend"]
be_env = be.get("environment") or {}
if be_env.get("SPRING_PROFILES_ACTIVE") != "self-hosted":
    raise SystemExit(f"ERROR: SPRING_PROFILES_ACTIVE is {be_env.get('SPRING_PROFILES_ACTIVE')!r}, expected 'self-hosted'")
if be_env.get("SPRING_DATASOURCE_URL") != expected_jdbc:
    raise SystemExit(f"ERROR: SPRING_DATASOURCE_URL is {be_env.get('SPRING_DATASOURCE_URL')!r}, expected {expected_jdbc!r}")
if be_env.get("SPRING_DATASOURCE_USERNAME") != "uniclass_app":
    raise SystemExit(f"ERROR: SPRING_DATASOURCE_USERNAME is {be_env.get('SPRING_DATASOURCE_USERNAME')!r}, expected 'uniclass_app'")
if str(be_env.get("SEED_DEMO_DATA", "")).lower() != "false":
    raise SystemExit(f"ERROR: SEED_DEMO_DATA must be 'false', got {be_env.get('SEED_DEMO_DATA')!r}")
if be_env.get("STORAGE_LOCAL_DIR") != "/app/uploads":
    raise SystemExit(f"ERROR: STORAGE_LOCAL_DIR must be '/app/uploads', got {be_env.get('STORAGE_LOCAL_DIR')!r}")
if str(be_env.get("PORT") or "") != "8080":
    raise SystemExit(f"ERROR: edulens-backend PORT must be '8080', got {be_env.get('PORT')!r}")
for key in ("SPRING_DATASOURCE_PASSWORD", "JWT_SECRET", "OTP_HMAC_SECRET"):
    if not be_env.get(key):
        raise SystemExit(f"ERROR: edulens-backend required secret {key} is empty")
assert_volume_mount("edulens-backend", "/app/uploads", up_vol)

be_nets = be.get("networks") or {}
for net_key in ("database", "admin-edge"):
    if net_key not in be_nets:
        raise SystemExit(f"ERROR: edulens-backend must join network {net_key!r}")
edge_cfg = networks.get("admin-edge") or {}
resolved_edge = edge_cfg.get("name")
if resolved_edge != edge_net:
    raise SystemExit(f"ERROR: admin-edge network resolves to {resolved_edge!r}, expected {edge_net!r}")

desired_ports = set()
has_8080_target = False
for p in be.get("ports") or []:
    if str(p.get("target") or "") == "8080":
        has_8080_target = True
    pub = str(p.get("published") or "").strip()
    hip = str(p.get("host_ip") or "0.0.0.0").strip() or "0.0.0.0"
    if pub:
        desired_ports.add((hip, pub))

if not has_8080_target or not desired_ports:
    raise SystemExit("ERROR: edulens-backend must publish container target port 8080")

running_ids = subprocess.check_output(["docker", "ps", "-q"], text=True).split()
if running_ids:
    inspected = json.loads(subprocess.check_output(["docker", "inspect", *running_ids], text=True))
    for c in inspected:
        labels = (c.get("Config") or {}).get("Labels") or {}
        c_proj = labels.get("com.docker.compose.project") or ""
        c_svc = labels.get("com.docker.compose.service") or ""
        if c_proj == proj and c_svc == "edulens-backend":
            continue
        ports_map = ((c.get("NetworkSettings") or {}).get("Ports")) or {}
        for bindings in ports_map.values():
            for b in bindings or []:
                b_ip = b.get("HostIp") or "0.0.0.0"
                b_port = str(b.get("HostPort") or "")
                for d_ip, d_port in desired_ports:
                    if b_port == d_port and (b_ip in ("0.0.0.0", "::", d_ip) or d_ip == "0.0.0.0"):
                        raise SystemExit(
                            f"ERROR: port {d_ip}:{d_port} is currently held by foreign container "
                            f"{c.get('Name')} ({c_proj or 'non-compose'}/{c_svc or 'unknown'})"
                        )

print(f"{be.get('container_name') or ''}|{bool(edge_cfg.get('external'))}")
PY
)

  local edge_is_external="False"
  edge_is_external="${fixed_cname##*|}"
  fixed_cname="${fixed_cname%|*}"

  if ! docker volume inspect "$EXPECTED_POSTGRES_VOLUME" >/dev/null 2>&1; then
    echo "ERROR: required Docker volume does not exist: $EXPECTED_POSTGRES_VOLUME" >&2
    exit 1
  fi
  if ! docker volume inspect "$EXPECTED_UPLOADS_VOLUME" >/dev/null 2>&1; then
    echo "ERROR: required Docker volume does not exist: $EXPECTED_UPLOADS_VOLUME" >&2
    exit 1
  fi
  if ! docker network inspect "$EXPECTED_EDGE_NETWORK" >/dev/null 2>&1; then
    echo "ERROR: required shared Docker network does not exist: $EXPECTED_EDGE_NETWORK" >&2
    exit 1
  fi
  if [ "$edge_is_external" != "True" ]; then
    python3 - "$EXPECTED_EDGE_NETWORK" "$BACKEND_PROJECT_NAME" <<'PY'
import json, subprocess, sys

net_name, proj = sys.argv[1:3]
info = json.loads(subprocess.check_output(["docker", "network", "inspect", net_name], text=True))[0]
labels = info.get("Labels") or {}
n_proj = labels.get("com.docker.compose.project") or ""
n_net = labels.get("com.docker.compose.network") or ""
if n_proj != proj or n_net != "admin-edge":
    raise SystemExit(
        f"ERROR: network {net_name} has Compose labels project={n_proj!r}, network={n_net!r}; "
        f"expected project={proj!r}, network='admin-edge'"
    )
PY
  fi

  check_disk_space "$BACKEND_REPO_DIR" "$MIN_FREE_DISK_KB"
  local docker_root
  docker_root=$(docker info --format '{{.DockerRootDir}}' 2>/dev/null || echo "/var/lib/docker")
  if [ -d "$docker_root" ]; then
    check_disk_space "$docker_root" "$MIN_FREE_DISK_KB"
  fi

  if [ "$CHECK_FIXED_CONTAINER_NAME" = "true" ] && [ -n "$fixed_cname" ]; then
    if docker container inspect "$fixed_cname" >/dev/null 2>&1; then
      python3 - "$fixed_cname" "$BACKEND_PROJECT_NAME" "$EXPECTED_UPLOADS_VOLUME" <<'PY'
import json, subprocess, sys

cname, proj, up_vol = sys.argv[1:4]
info = json.loads(subprocess.check_output(["docker", "container", "inspect", cname], text=True))[0]
labels = (info.get("Config") or {}).get("Labels") or {}
if labels.get("com.docker.compose.project") != proj or labels.get("com.docker.compose.service") != "edulens-backend":
    raise SystemExit(
        f"ERROR: container {cname!r} belongs to {labels.get('com.docker.compose.project')}/{labels.get('com.docker.compose.service')}, expected {proj}/edulens-backend"
    )
mounts = [m for m in (info.get("Mounts") or []) if m.get("Destination") == "/app/uploads"]
if len(mounts) != 1 or mounts[0].get("Type") != "volume" or mounts[0].get("Name") != up_vol:
    raise SystemExit(
        f"ERROR: existing container {cname!r} does not mount volume {up_vol!r} at /app/uploads"
    )
PY
    fi
  fi

  if [ "$REQUIRE_RUNNING_POSTGRES" = "true" ]; then
    verify_postgres_container
  fi

  echo "PREFLIGHT_OK: project=$BACKEND_PROJECT_NAME db=$EXPECTED_DB_NAME volumes=($EXPECTED_POSTGRES_VOLUME,$EXPECTED_UPLOADS_VOLUME) network=$EXPECTED_EDGE_NETWORK"
}

cmd_preserve_rollback() {
  local target_service="${TARGET_SERVICE:-edulens-backend}"
  local tag_prefix="${ROLLBACK_TAG_PREFIX:-uniclass-backend-prev}"
  local allow_missing="${ALLOW_NO_PREVIOUS_CONTAINER:-false}"

  local filters=(--filter "label=com.docker.compose.project=$BACKEND_PROJECT_NAME"
                 --filter "label=com.docker.compose.service=$target_service")
  local ids count
  ids=$(docker ps -q "${filters[@]}")
  if [ -z "$ids" ]; then
    ids=$(docker ps -aq "${filters[@]}")
    if [ -z "$ids" ] && [ "$allow_missing" = "true" ]; then
      echo "PREV_CONTAINER_ID="
      echo "PREV_IMAGE_ID="
    elif [[ -n "$ids" && "$ids" != *$'\n'* ]] && \
        [ "$(docker inspect --format '{{.State.Status}}' "$ids")" = exited ]; then
      # An exited rollout may be the failed candidate. Keep the previous per-image tags.
      echo "Recovery: one exited $target_service; retaining existing rollback tags." >&2
      echo "PREV_CONTAINER_ID=$ids"
      docker inspect --format 'PREV_IMAGE_ID={{.Image}}' "$ids"
    else
      echo "ERROR: cannot recover $BACKEND_PROJECT_NAME/$target_service: expected one exited container or an explicit first install" >&2
      return 1
    fi
    echo "ROLLBACK_TAG="
    return 0
  fi
  count=$(printf '%s\n' "$ids" | wc -l)
  if [ "$count" -ne 1 ]; then
    echo "ERROR: expected 1 running container for ${BACKEND_PROJECT_NAME}/${target_service}, found ${count}" >&2
    exit 1
  fi

  local cid img_id short_id tag
  cid=$(printf '%s\n' "$ids" | sed '/^$/d')
  img_id=$(docker inspect --format '{{.Image}}' "$cid")
  short_id=${img_id#sha256:}
  short_id=${short_id:0:12}
  tag="${tag_prefix}:${short_id}"

  docker tag "$img_id" "$tag"
  if [ "$(docker image inspect --format '{{.Id}}' "$tag")" != "$img_id" ]; then
    echo "ERROR: rollback tag $tag did not resolve to $img_id" >&2
    exit 1
  fi

  echo "PREV_CONTAINER_ID=$cid"
  echo "PREV_IMAGE_ID=$img_id"
  echo "ROLLBACK_TAG=$tag"
}

cmd_flyway() {
  local mode=""
  while [ $# -gt 0 ]; do
    case "$1" in
      --mode) mode=${2:-}; shift 2 ;;
      *) echo "ERROR: unknown argument to flyway: $1" >&2; exit 2 ;;
    esac
  done
  case "$mode" in
    validate-only|migrate) ;;
    *) echo "ERROR: flyway requires --mode <validate-only|migrate>" >&2; exit 2 ;;
  esac

  local pg_cid pg_started
  pg_cid=$(get_service_container_id "$BACKEND_PROJECT_NAME" "postgres")
  pg_started=$(docker inspect --format '{{.State.StartedAt}}' "$pg_cid")
  verify_postgres_container "$pg_cid" "$pg_started" >/dev/null

  local migrations_dir="${MIGRATIONS_DIR:-$BACKEND_REPO_DIR/src/main/resources/db/migration}"
  if [ ! -d "$migrations_dir" ]; then
    echo "ERROR: migrations directory does not exist: $migrations_dir" >&2
    exit 1
  fi

  local run_extra=(-e REDGATE_DISABLE_TELEMETRY=true)
  if [ -n "${MIGRATIONS_DIR:-}" ]; then
    local abs_mig
    abs_mig=$(CDPATH='' cd -- "$migrations_dir" && pwd -P)
    run_extra+=(-v "$abs_mig:/flyway/sql:ro")
  fi

  local tmp_dir
  tmp_dir=$(make_private_tmp_dir)

  if ! run_compose run --rm -T --no-deps "${run_extra[@]}" migrate -outputType=json info </dev/null \
    > "$tmp_dir/info.json" 2> "$tmp_dir/info.err"; then
    echo "ERROR: flyway info failed:" >&2
    cat "$tmp_dir/info.err" >&2
    exit 1
  fi

  python3 - "$tmp_dir/info.json" "$migrations_dir" "$EXPECTED_DB_NAME" "$mode" "pre" <<'PY'
import json, pathlib, re, sys

info_path, mig_dir_str, expected_db, mode, phase = sys.argv[1:6]
mig_dir = pathlib.Path(mig_dir_str)

sql_files = sorted(mig_dir.glob("V*__*.sql"))
if not sql_files:
    raise SystemExit(f"ERROR: no V*__*.sql migrations found in {mig_dir}")

def normalize_ver(raw: str) -> str:
    parts = re.split(r"[._]", raw)
    return ".".join(str(int(p)) if p.isdigit() else p for p in parts)

expected_versions = {}
for f in sql_files:
    m = re.match(r"^V([0-9][0-9._]*)__(.+)\.sql$", f.name)
    if not m:
        raise SystemExit(f"ERROR: invalid Flyway migration filename: {f.name}")
    ver = normalize_ver(m.group(1))
    if ver in expected_versions:
        raise SystemExit(f"ERROR: duplicate migration version {ver} in {mig_dir}")
    expected_versions[ver] = f.name

raw = pathlib.Path(info_path).read_text(encoding="utf-8").strip()
if not raw:
    raise SystemExit("ERROR: flyway info returned empty stdout")
data = json.loads(raw)
if not isinstance(data, dict):
    raise SystemExit("ERROR: flyway info JSON root is not an object")

if data.get("database") != expected_db:
    raise SystemExit(f"ERROR: flyway connected to database {data.get('database')!r}, expected {expected_db!r}")

migrations = data.get("migrations")
if not isinstance(migrations, list) or not migrations:
    raise SystemExit("ERROR: flyway info returned empty or invalid migrations list")

require_all_success = (mode == "validate-only") or (phase == "post")
allowed_states = {"Success"} if require_all_success else {"Success", "Pending"}

seen_versions = set()
bad = []
for entry in migrations:
    ver_raw = str(entry.get("version") or "")
    ver = normalize_ver(ver_raw) if ver_raw else ""
    state = str(entry.get("state") or "")
    if state not in allowed_states:
        bad.append(f"V{ver_raw or '?'}: state={state!r}")
    if ver:
        seen_versions.add(ver)
        if state == "Pending" and ver not in expected_versions:
            bad.append(f"V{ver_raw}: pending migration not in candidate SQL set")

missing_from_info = sorted(set(expected_versions.keys()) - seen_versions)
extra_in_db = sorted(seen_versions - set(expected_versions.keys()))
if missing_from_info:
    bad.append(f"candidate SQL versions missing from Flyway info: {missing_from_info}")
if extra_in_db:
    bad.append(f"unexpected versions in DB history not in candidate SQL: {extra_in_db}")

if bad:
    for item in bad:
        print(f"ERROR: Flyway ({mode}/{phase}): {item}", file=sys.stderr)
    raise SystemExit(1)
PY

  if [ "$mode" = "validate-only" ]; then
    if ! run_compose run --rm -T --no-deps "${run_extra[@]}" migrate validate </dev/null \
      > "$tmp_dir/val.out" 2> "$tmp_dir/val.err"; then
      echo "ERROR: flyway validate failed:" >&2
      cat "$tmp_dir/val.out" "$tmp_dir/val.err" >&2
      exit 1
    fi
  else
    if ! run_compose run --rm -T --no-deps "${run_extra[@]}" migrate migrate </dev/null \
      > "$tmp_dir/mig.out" 2> "$tmp_dir/mig.err"; then
      echo "ERROR: flyway migrate failed; database was NOT switched to new backend container:" >&2
      cat "$tmp_dir/mig.out" "$tmp_dir/mig.err" >&2
      run_compose run --rm -T --no-deps "${run_extra[@]}" migrate info </dev/null >&2 || true
      exit 1
    fi
    if ! run_compose run --rm -T --no-deps "${run_extra[@]}" migrate validate </dev/null \
      > "$tmp_dir/val.out" 2> "$tmp_dir/val.err"; then
      echo "ERROR: post-migrate flyway validate failed:" >&2
      cat "$tmp_dir/val.out" "$tmp_dir/val.err" >&2
      exit 1
    fi
    if ! run_compose run --rm -T --no-deps "${run_extra[@]}" migrate -outputType=json info </dev/null \
      > "$tmp_dir/info-post.json" 2> "$tmp_dir/info-post.err"; then
      echo "ERROR: post-migrate flyway info failed:" >&2
      cat "$tmp_dir/info-post.err" >&2
      exit 1
    fi
    python3 - "$tmp_dir/info-post.json" "$migrations_dir" "$EXPECTED_DB_NAME" "$mode" "post" <<'PY'
import json, pathlib, re, sys

info_path, mig_dir_str, expected_db, mode, phase = sys.argv[1:6]
mig_dir = pathlib.Path(mig_dir_str)
sql_files = sorted(mig_dir.glob("V*__*.sql"))

def normalize_ver(raw: str) -> str:
    parts = re.split(r"[._]", raw)
    return ".".join(str(int(p)) if p.isdigit() else p for p in parts)

expected = {normalize_ver(re.match(r"^V([0-9][0-9._]*)__", f.name).group(1)) for f in sql_files}
data = json.loads(pathlib.Path(info_path).read_text(encoding="utf-8"))
if data.get("database") != expected_db:
    raise SystemExit(f"ERROR: post-migrate database mismatch: {data.get('database')!r}")
migrations = data.get("migrations") or []
seen = set()
for entry in migrations:
    ver = normalize_ver(str(entry.get("version") or ""))
    state = entry.get("state")
    if state != "Success":
        raise SystemExit(f"ERROR: post-migrate V{ver} state is {state!r}, expected 'Success'")
    seen.add(ver)
if seen != expected:
    raise SystemExit(f"ERROR: post-migrate version set {sorted(seen)} != expected {sorted(expected)}")
PY
  fi

  verify_postgres_container "$pg_cid" "$pg_started" >/dev/null
  echo "FLYWAY_OK: mode=$mode db=$EXPECTED_DB_NAME postgres_container=${pg_cid:0:12}"
}

cmd_verify_https_api() {
  local url="${1:-${VERIFY_API_URL:-https://uniclass.indonesiacentral.cloudapp.azure.com/api/v1/home/summary}}"
  local retries="${VERIFY_RETRIES:-15}"
  local delay_sec="${VERIFY_DELAY_SEC:-3}"
  local max_time="${VERIFY_MAX_TIME:-10}"

  local curl_extra=()
  if [ -n "${VERIFY_CACERT:-}" ]; then
    curl_extra+=(--cacert "$VERIFY_CACERT")
  fi
  if [ -n "${VERIFY_RESOLVE:-}" ]; then
    curl_extra+=(--resolve "$VERIFY_RESOLVE")
  fi

  local tmp_dir
  tmp_dir=$(make_private_tmp_dir)

  local attempt=1
  local last_diag="no attempt run"
  while [ "$attempt" -le "$retries" ]; do
    : > "$tmp_dir/body"
    : > "$tmp_dir/meta"
    local curl_rc=0
    curl --silent --show-error --max-time "$max_time" \
      "${curl_extra[@]}" \
      -o "$tmp_dir/body" \
      -w '%{http_code}\n%{content_type}\n' \
      "$url" > "$tmp_dir/meta" 2> "$tmp_dir/curl.err" || curl_rc=$?

    if [ "$curl_rc" -eq 0 ]; then
      if last_diag=$(python3 - "$tmp_dir/meta" "$tmp_dir/body" <<'PY'
import json, pathlib, sys

meta_lines = pathlib.Path(sys.argv[1]).read_text(encoding="utf-8").splitlines()
status = meta_lines[0].strip() if len(meta_lines) > 0 else ""
ctype = meta_lines[1].strip() if len(meta_lines) > 1 else ""
body_raw = pathlib.Path(sys.argv[2]).read_text(encoding="utf-8", errors="replace")

media = ctype.split(";", 1)[0].strip().lower()
if status != "401":
    print(f"unexpected HTTP status {status} (content-type={ctype!r})")
    raise SystemExit(1)
if media != "application/json":
    print(f"HTTP 401 did not return application/json (got {ctype!r})")
    raise SystemExit(1)
try:
    payload = json.loads(body_raw)
except Exception as exc:
    print(f"HTTP 401 body is not valid JSON: {exc}")
    raise SystemExit(1)
if not isinstance(payload, dict):
    print(f"HTTP 401 JSON root is not an object (got {type(payload).__name__})")
    raise SystemExit(1)
if payload.get("success") is not False or payload.get("code") != 40100:
    print(f"HTTP 401 JSON did not match Spring contract (success={payload.get('success')!r}, code={payload.get('code')!r})")
    raise SystemExit(1)
print("HTTPS_API_OK: status=401 content-type=application/json success=false code=40100")
PY
); then
        echo "$last_diag"
        return 0
      fi
    else
      last_diag="curl exit $curl_rc: $(tr '\n' ' ' < "$tmp_dir/curl.err")"
    fi

    if [ "$attempt" -lt "$retries" ] && [ "$delay_sec" -gt 0 ]; then
      sleep "$delay_sec"
    fi
    attempt=$((attempt + 1))
  done

  echo "ERROR: HTTPS API check failed after $retries attempt(s) against $url ($last_diag)" >&2
  exit 1
}

subcmd=${1:-}
[ -n "$subcmd" ] || usage
shift

case "$subcmd" in
  verify-surefire-it)        cmd_verify_surefire_it "$@" ;;
  checkout-sha)              cmd_checkout_sha "$@" ;;
  preflight)                 cmd_preflight "$@" ;;
  preserve-rollback)         cmd_preserve_rollback "$@" ;;
  flyway)                    cmd_flyway "$@" ;;
  verify-postgres-unchanged) verify_postgres_container "${1:-}" "${2:-}" ;;
  verify-https-api)          cmd_verify_https_api "$@" ;;
  *)                         usage ;;
esac
