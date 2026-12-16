#!/bin/bash
# Nightly pg_dump of the archive, streamed straight to S3 (the lifecycle rule keeps 14 days)
set -euo pipefail

cd /opt/scrubcast
set -a
. ./.env
set +a

key="backups/scrubcast-$(date -u +%Y-%m-%dT%H%M%SZ).sql.gz"
docker compose --env-file .env -f infra/docker-compose.prod.yml exec -T postgres \
  pg_dump -U "$POSTGRES_USER" "$POSTGRES_DB" \
  | gzip \
  | aws s3 cp - "s3://${S3_RAW_BUCKET}/${key}" --region "$AWS_REGION"

echo "backup uploaded: $key"
