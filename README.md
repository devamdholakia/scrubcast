# Scrubcast

Scrubcast predicts whether a rocket launch from Cape Canaveral or Kennedy Space Center will scrub. It archives every Florida launch schedule change and every official 45th Weather Squadron forecast, trains a calibrated weather-scrub model on that data, and compares it honestly against the official Probability of Violation. On 212 past attempts (11 weather scrubs), recalibrating the official number cut its Brier score from 0.082 to 0.042. Method and limits are in [docs/RESULTS.md](docs/RESULTS.md). An AI agent explains the odds in plain language (with sources), answers questions through a chat API and an MCP server, and sends Discord alerts when a launch's odds change. On 55 eval questions with Claude Haiku 5.5 it picked the right tools every time, and a check that every number came from a tool cut answers with unsupported numbers from 3.6% of first drafts to 0% (one run, 2026-12-22, see [docs/RESULTS.md](docs/RESULTS.md#agent-evals)).

See [PLAN.md](PLAN.md) for the full plan and phases.

## How it fits together

```mermaid
flowchart LR
    LL2[Launch Library 2] -->|poll, 5 to 60 min| ING
    OM[Open-Meteo] -->|hourly| ING
    PDF[45th WS forecast PDFs, downloaded by hand] -->|scripts/import_forecasts.py| S3[(S3 raw archive)]
    S3 --> SQS[[SQS queues]]
    ING[ingestion-service<br>Spring Boot] --> SQS
    SQS --> ING
    ING -->|snapshots, forecasts, scrubs| PG[(Postgres + pgvector)]
    PG --> AGENT[agent-service<br>Spring AI]
    MODEL[model-service<br>FastAPI, scrub model] --> AGENT
    LLM[Claude Haiku 5.5] <--> AGENT
    AGENT -->|alerts| DISCORD[Discord]
    AGENT -->|/api, /chat| WEB[web page]
    AGENT -->|/mcp| MCP[Claude Desktop or Claude Code]
```

The ingestion service owns the archive and every database migration. The agent reads the same database, asks the model service for scrub chances, and only lets the LLM write words around numbers that came from its tools.

## Layout

| Folder | What it is |
|---|---|
| `ingestion-service/` | Spring Boot: pollers, PDF parsing, queue consumers |
| `agent-service/` | Spring Boot: Spring AI agent, RAG, MCP server, alerts |
| `model-service/` | FastAPI: features, training, `/predict` |
| `web/` | Vite + React page: launches, both chances, alerts, chat |
| `evals/` | 55 eval questions on frozen data and the runner, see [evals/README.md](evals/README.md) |
| `infra/` | docker-compose and LocalStack init |
| `docs/` | Sources, data model, results |

## Running locally

Requirements: Docker, Java 21, Python 3.12.

1. Copy the env file (defaults work as is):

   ```sh
   cp .env.example .env
   ```

2. Start Postgres (with pgvector), Redis and LocalStack (SQS + S3):

   ```sh
   docker compose --env-file .env -f infra/docker-compose.yml up -d
   ```

   LocalStack creates the queues `launch-updates`, `forecast-pdfs` and `weather-obs` (each with a `-dlq`) and the bucket `scrubcast-raw` on startup.

3. Start the services, each in its own terminal:

   ```sh
   cd ingestion-service && ./gradlew bootRun   # http://localhost:8081/actuator/health
   cd agent-service && ./gradlew bootRun       # http://localhost:8082/actuator/health
   ```

   ```sh
   cd model-service
   python -m venv .venv && source .venv/bin/activate   # Windows: .venv\Scripts\activate
   pip install -r requirements-dev.txt
   uvicorn app.main:app --port 8000                    # http://localhost:8000/health
   ```

### Everything in Docker

The services and the web page also run as containers next to the databases, on this PC only:

```sh
docker compose --env-file .env -f infra/docker-compose.yml --profile app build
bash infra/seed-embeddings.sh   # once, puts the search model into the agent's volume
docker compose --env-file .env -f infra/docker-compose.yml --profile app up -d
```

The page is at http://localhost:8080. It lists the Florida launches of the next 14 days with the official chance next to ours, recent alerts and a chat box. Without `LLM_ENABLED=true` and a key in `.env`, chat answers with a plain summary and alerts go out without an explanation. Stop the services with `docker compose --env-file .env -f infra/docker-compose.yml --profile app stop`.

## Alerts

Once a minute the agent looks for three things on upcoming launches: a new official forecast whose violation chance differs from the last one, a scrub, and our weather scrub chance moving 15 points or more. Each becomes one Discord message, never repeated, with the numbers taken straight from the data and one or two sentences from the LLM under them. An explanation with a number that isn't in the data is dropped. Set `DISCORD_WEBHOOK_URL` in `.env` to send them, without it they only go to the log. Every alert is kept in `launch_alert` with when the event became known and when it was sent.

## Asking the agent

The agent reads the same database as the ingestion service, so start that first. Its past launch data comes from the Phase 2 dataset:

```sh
cd model-service && python -m dataset.load   # after the steps in docs/DATA_MODEL.md
```

Put an API key in `.env` as `LLM_API_KEY`, set `LLM_ENABLED=true`, load `.env` into the shell and start agent-service. Without a key it still runs and answers with a plain summary of the next Florida launch.

```sh
curl -N -X POST localhost:8082/chat -H 'Content-Type: application/json' \
  -d '{"question": "Will the next Florida launch go, and why?"}'
```

The stream has one `tool` event per lookup, then one `answer` event. The answer comes in one piece because every number in it is checked against the tool results first. If a number is not there, the agent rewrites the answer once, and flags it if that doesn't help.

| Setting | Default | What it does |
|---|---|---|
| `LLM_PROVIDER` | `anthropic` | Or `openai`, then set `LLM_MODEL` to an OpenAI model such as `gpt-6-luna` |
| `LLM_MODEL` | `claude-haiku-5-5` | Also update `LLM_INPUT_PRICE` and `LLM_OUTPUT_PRICE` if the new model costs something else |
| `LLM_DAILY_BUDGET_USD` | `0.25` | Paid calls stop for the day once this is spent |

### Claude Desktop (MCP)

The same six tools are served over MCP at `http://localhost:8082/mcp`, and they work without an API key. With agent-service running, add this to `claude_desktop_config.json` and restart Claude Desktop (needs Node.js):

```json
{
  "mcpServers": {
    "scrubcast": {
      "command": "npx",
      "args": ["-y", "mcp-remote", "http://localhost:8082/mcp"]
    }
  }
}
```

There is no login on `/chat` or `/mcp`, so the service only listens on this machine.

### Traces

Set `TRACING_ENABLED=true` with a Langfuse secret key and project id to send one trace per question, with a span for each LLM and tool call. [Langfuse](https://langfuse.com/self-hosting/deployment/docker-compose) recommends 4 cores and 16 GB of memory for its own stack, so it is not part of ours. Its web page uses port 3000, change `OTLP_TRACES_ENDPOINT` if yours is elsewhere.

## Tests

```sh
cd ingestion-service && ./gradlew test
cd agent-service && ./gradlew test
cd model-service && pytest
```

CI runs all three on every push.
