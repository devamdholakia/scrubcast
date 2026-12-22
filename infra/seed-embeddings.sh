#!/bin/bash
# Puts the embedding model into the agent's Docker volume, once. The agent then reads it from there and never
# downloads it, which matters on PCs where containers can't reach GitHub's file servers
# Run from the repo root after building the images:
#   docker compose --env-file .env -f infra/docker-compose.yml --profile app build
#   bash infra/seed-embeddings.sh
set -euo pipefail

# The same files Spring AI downloads by default
tokenizer=https://raw.githubusercontent.com/spring-projects/spring-ai/main/models/spring-ai-transformers/src/main/resources/onnx/all-MiniLM-L6-v2/tokenizer.json
model=https://media.githubusercontent.com/media/spring-projects/spring-ai/refs/heads/main/models/spring-ai-transformers/src/main/resources/onnx/all-MiniLM-L6-v2/model.onnx

dir=$(mktemp -d)
trap 'rm -rf "$dir"' EXIT
# A local run of agent-service already cached both files here, so use those when they exist
cache="$HOME/.cache/scrubcast-embeddings"
found_model=$(find "$cache" -name model.onnx 2>/dev/null | head -1)
found_tokenizer=$(find "$cache" -name tokenizer.json 2>/dev/null | head -1)
if [ -n "$found_model" ] && [ -n "$found_tokenizer" ]; then
  cp "$found_model" "$found_tokenizer" "$dir/"
else
  curl -fsSL -o "$dir/tokenizer.json" "$tokenizer"
  curl -fsSL -o "$dir/model.onnx" "$model"
fi

# Git Bash on Windows needs the Windows form of the folder for docker -v
src=$(cd "$dir" && (pwd -W 2>/dev/null || pwd))
MSYS_NO_PATHCONV=1 docker run --rm --entrypoint sh -v scrubcast_agent-cache:/cache -v "$src:/src:ro" \
  scrubcast/agent-service -c 'mkdir -p /cache/model && cp /src/model.onnx /src/tokenizer.json /cache/model/ && ls -l /cache/model'
