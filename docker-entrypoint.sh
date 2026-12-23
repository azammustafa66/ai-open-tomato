#!/bin/sh
# Starts the app. With EMBEDDED_REDIS=true (set by fly.toml) it first starts a private Redis inside the
# container, bound to localhost only, with no persistence: locations, SSE fan-out and rate-limit buckets are
# short-lived, so losing them on a restart is fine. docker-compose leaves the flag unset and uses its own Redis.
set -eu

REDIS_START_ATTEMPTS=50

if [ "${EMBEDDED_REDIS:-false}" = "true" ]; then
  redis-server --bind 127.0.0.1 --port 6379 --protected-mode yes \
    --save "" --appendonly no \
    --maxmemory "${EMBEDDED_REDIS_MAXMEMORY:-96mb}" --maxmemory-policy noeviction &
  attempt=0
  until redis-cli -h 127.0.0.1 ping >/dev/null 2>&1; do
    attempt=$((attempt + 1))
    if [ "$attempt" -ge "$REDIS_START_ATTEMPTS" ]; then
      echo "embedded Redis did not answer PING after ${REDIS_START_ATTEMPTS} tries" >&2
      exit 1
    fi
    sleep 0.1
  done
  export REDIS_URL="redis://127.0.0.1:6379"
  echo "embedded Redis is up on 127.0.0.1:6379"
fi

exec java -XX:MaxRAMPercentage="${JAVA_MAX_RAM_PERCENTAGE:-75}" -jar /app/app.jar
