#!/bin/bash
# Builds the frozen database the evals run against, from one nightly server backup
# Usage, from the repo root with the local stack up: bash evals/build_snapshot.sh <backup.sql.gz> <freeze time>
# Example: bash evals/build_snapshot.sh scrubcast-2026-12-20T080042Z.sql.gz 2026-12-18T20:00:00Z
set -euo pipefail

backup=$1
freeze=$2
out=evals/snapshot/scrubcast-$(echo "$freeze" | tr -d ':-' | cut -c1-11)Z.dump
compose="docker compose --env-file .env -f infra/docker-compose.yml"
psql() { $compose exec -T postgres psql -U scrubcast -v ON_ERROR_STOP=1 -q "$@"; }

psql -d postgres -c "DROP DATABASE IF EXISTS scrubcast_build" -c "CREATE DATABASE scrubcast_build"
gzip -dc "$backup" | psql -d scrubcast_build > /dev/null

# Migrations newer than the backup
have=$(psql -d scrubcast_build -At -c "SELECT max(version::int) FROM flyway_schema_history")
for file in ingestion-service/src/main/resources/db/migration/V*__*.sql; do
  version=$(basename "$file" | sed -E 's/^V([0-9]+)__.*/\1/')
  if [ "$version" -gt "$have" ]; then
    echo "Applying $(basename "$file")"
    psql -d scrubcast_build < "$file"
    # Recorded like Flyway would, so the eval runner knows which migrations the snapshot has
    psql -d scrubcast_build -c "INSERT INTO flyway_schema_history (installed_rank, version, description, type, script,
      installed_by, execution_time, success) SELECT max(installed_rank) + 1, '$version', 'applied by build_snapshot.sh',
      'SQL', '$(basename "$file")', 'evals', 0, true FROM flyway_schema_history"
  fi
done

# Past attempts come from the Phase 2 dataset, not from the server
python=python
[ -x model-service/.venv/Scripts/python ] && python=.venv/Scripts/python
[ -x model-service/.venv/bin/python ] && python=.venv/bin/python
(cd model-service && POSTGRES_DB=scrubcast_build $python -m dataset.load)

psql -d scrubcast_build -v freeze="$freeze" < evals/snapshot/freeze.sql

# Search passages, built the same way the agent builds them
(cd agent-service && ./gradlew -q bootJar)
POSTGRES_DB=scrubcast_build FIXED_TIME="$freeze" AGENT_PORT=8093 LLM_ENABLED=false \
  java -jar agent-service/build/libs/agent-service-0.0.1-SNAPSHOT.jar > evals/snapshot/index.log 2>&1 &
agent=$!
for _ in $(seq 1 60); do
  grep -q "Indexed" evals/snapshot/index.log && break
  sleep 2
done
kill $agent
grep "Indexed" evals/snapshot/index.log
rm evals/snapshot/index.log

$compose exec -T postgres pg_dump -U scrubcast -d scrubcast_build -Fc --no-owner > "$out"
psql -d postgres -c "DROP DATABASE scrubcast_build"
echo "Wrote $out ($(wc -c < "$out") bytes)"
