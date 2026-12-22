#!/usr/bin/env bash
# Builds and starts the app with Docker Compose (eval hook on), waits for health, then runs the simulator.
# Usage: simulator/run.sh [simulate.py flags...]   e.g. simulator/run.sh --orders 300 --riders 100
# Needs Docker and Python 3.12 (PYTHON=... to pick the interpreter). Every env var below can be overridden.
set -euo pipefail

here="$(cd "$(dirname "$0")" && pwd)"
cd "$here/.."

export TOMATO_EVAL_ENABLED="${TOMATO_EVAL_ENABLED:-true}"
export TOMATO_WEBHOOK_SECRET="${TOMATO_WEBHOOK_SECRET:-whsec_aiopen_r2_test}"
port="${APP_HOST_PORT:-8080}"
base_url="${TOMATO_BASE_URL:-http://localhost:$port}"
python="${PYTHON:-python3}"

docker compose up -d --build app

echo "waiting for $base_url/actuator/health ..."
for _ in $(seq 1 90); do
  if curl -fsS "$base_url/actuator/health" >/dev/null 2>&1; then break; fi
  sleep 2
done
curl -fsS "$base_url/actuator/health" >/dev/null || { echo "app did not become healthy" >&2; exit 1; }

if [ ! -d "$here/.venv" ]; then
  "$python" -m venv "$here/.venv"
  "$here/.venv/bin/pip" install -q -r "$here/requirements.txt"
fi

cd "$here"
exec "$here/.venv/bin/python" simulate.py --base-url "$base_url" "$@"
