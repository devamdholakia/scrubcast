#!/bin/bash
# Pulls the latest code and rebuilds the stack. Run on the box with sudo
set -euo pipefail

cd /opt/scrubcast
git pull --ff-only
docker compose --env-file .env -f infra/docker-compose.prod.yml up -d --build
docker image prune -f > /dev/null
docker compose --env-file .env -f infra/docker-compose.prod.yml ps
