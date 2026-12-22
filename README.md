# Scrubcast

Will weather scrub the next rocket launch from Cape Canaveral or Kennedy Space Center?

Scrubcast archives every Florida launch schedule change and every official 45th Weather Squadron launch forecast, turns the official forecast into a calibrated chance of a weather scrub, and explains it through an AI agent that is only allowed to use numbers its tools returned. It sends a Discord alert when a forecast changes or a launch scrubs.

<!-- Demo GIF: recorded during the first real Florida launch that runs through the full flow -->

## Results

Every number comes from a real run. How each was measured, and its limits, are in [docs/RESULTS.md](docs/RESULTS.md).

| What | Result | Measured on |
|---|---|---|
| Weather scrub forecast, Brier score (lower is better) | **0.042** recalibrated vs **0.082** for the official forecast read as a scrub chance | 212 Florida launch attempts, 2024 to 2026, 11 weather scrubs, each quarter predicted only from earlier launches |
| Agent tool selection | **100%** (53 of 53) | 55 eval questions on frozen data, Claude Haiku 5.5, 2026-12-22 |
| Agent factual accuracy | **100%** (43 of 43) | Same run |
| Trick questions answered honestly | **91.7%** (11 of 12) | Same run. The one miss was a grading pattern, see RESULTS |
| Answers with a number no tool returned | **3.6%** of first drafts, **0%** after the grounding check | Same run |
| Cost and speed per answer | **$0.001**, p95 **8.6 s** | Same run |
| Ingestion uptime on AWS | **99.9%** | 43.7 h, Dec 17 to 19 2026. Remeasured at the end of the AWS window |
| Alert latency | Not measured yet | Needs a real Florida launch |

What the first result means: the official forecast gives the chance of breaking a launch weather rule, not the chance of a scrub, because a launch can often wait inside its window for the weather to clear. Read as a scrub chance it runs far too high. Recalibrating it on past launches fixes that. This is not a better weather forecast: the model's only input is the official one, and adding our own weather data did not help once it was as old as the official forecast.

The numbers are small: 11 weather scrubs in the test and one run per eval version. Limits are listed in [docs/RESULTS.md](docs/RESULTS.md) next to each result.

## How it works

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

- **ingestion-service** (Java 21, Spring Boot) polls Launch Library 2 every 60, 10 or 5 minutes depending on how close a launch is, inside the free tier's 15 requests an hour. It goes through SQS with a dead letter queue, retries, a circuit breaker, a rate limiter and a scheduler lock, and stores a snapshot only when something changed. It parses the official forecast PDFs, detects scrubs and owns every database migration
- **model-service** (Python, FastAPI) serves the weather scrub model: a logistic recalibration of the official forecast, trained on a 2022 to 2026 Florida dataset built from the Launch Library 2 history with reviewed scrub reasons
- **agent-service** (Spring AI) answers questions with six tools: launches, one launch, the official forecast, our prediction, launch history and a search over NASA's launch weather rules and forecast discussions. Every number in an answer is checked against the tool results. If one isn't there, the answer is rewritten once and flagged if that fails. LLM calls go through a cache, a daily spending cap, retries and a circuit breaker, and each one is logged with its cost
- **Alerts:** once a minute the agent looks for a changed official forecast, a scrub, or our chance moving 15 points. Numbers come from the data, the LLM only adds a sentence, and each event alerts once
- **web/** (React) shows the Florida launches with the official chance next to ours, recent alerts and a chat box
- **Evals:** 55 questions with expected tools and facts, asked against a frozen copy of the archive, scored in one command
- **AWS:** one t4g.small with Terraform, reached only through SSM, Prometheus and Grafana for uptime, nightly database backups to S3. It runs Dec 17 to 31 2026 only, to keep the cost low

The 45th Weather Squadron's site blocks automated downloads, and Scrubcast does not get around that: forecast PDFs are downloaded by hand in a browser and imported with a script.

## Run it

Requirements: Docker, Java 21, Python 3.12, Node.js 24.

```sh
cp .env.example .env
docker compose --env-file .env -f infra/docker-compose.yml --profile app build
bash infra/seed-embeddings.sh   # once, puts the search model into the agent's volume
docker compose --env-file .env -f infra/docker-compose.yml --profile app up -d
```

The page is at http://localhost:8080. The ingestion service starts polling Launch Library 2 and Open-Meteo right away. Without `LLM_ENABLED=true` and `LLM_API_KEY` in `.env`, chat answers with a plain summary and alerts go out without an explanation. Without `DISCORD_WEBHOOK_URL`, alerts only go to the log and the page. Stop the services with the same command and `stop` instead of `up -d`.

Past launches for the agent's history tool come from the Phase 2 dataset, see [docs/DATA_MODEL.md](docs/DATA_MODEL.md):

```sh
cd model-service && python -m dataset.load
```

Forecast PDFs, after downloading them to `~/Downloads`:

```sh
python scripts/import_forecasts.py           # into the AWS archive, after aws login
python scripts/import_forecasts.py --local   # into LocalStack on this PC
```

### Without Docker

```sh
docker compose --env-file .env -f infra/docker-compose.yml up -d   # Postgres with pgvector, Redis, LocalStack
cd ingestion-service && ./gradlew bootRun                           # http://localhost:8081/actuator/health
cd agent-service && ./gradlew bootRun                               # http://localhost:8082/actuator/health
cd model-service && pip install -r requirements-dev.txt && uvicorn app.main:app --port 8000
cd web && npm install && npm run dev                                # http://localhost:5173
```

LocalStack creates the queues `launch-updates`, `forecast-pdfs` and `weather-obs` (each with a `-dlq`) and the bucket `scrubcast-raw` on startup.

## Ask the agent

```sh
curl -N -X POST localhost:8082/chat -H 'Content-Type: application/json' \
  -d '{"question": "Will the next Florida launch go, and why?"}'
```

The stream has one `tool` event per lookup, then one `answer` event with the text, the tools used and the result of the number check. The answer is not streamed word by word because its numbers are checked first.

| Setting | Default | What it does |
|---|---|---|
| `LLM_PROVIDER` | `anthropic` | Or `openai`, then set `LLM_MODEL` to an OpenAI model such as `gpt-6-luna` |
| `LLM_MODEL` | `claude-haiku-5-5` | Also update `LLM_INPUT_PRICE` and `LLM_OUTPUT_PRICE` if the new model costs something else |
| `LLM_DAILY_BUDGET_USD` | `0.25` | Paid calls stop for the day once this is spent |

### MCP

The same six tools are served over MCP at `http://localhost:8082/mcp`, with no API key needed. Claude Code picks them up from [.mcp.json](.mcp.json) in this folder. For Claude Desktop, add this to `claude_desktop_config.json` and restart it (needs Node.js):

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

There is no login on `/chat` or `/mcp`, so the agent only listens on this machine.

### Traces

Set `TRACING_ENABLED=true` with a Langfuse secret key and project id to send one trace per question, with a span for each LLM and tool call. [Langfuse](https://langfuse.com/self-hosting/deployment/docker-compose) recommends 4 cores and 16 GB of memory for its own stack, so it is not part of this one. Its web page uses port 3000, change `OTLP_TRACES_ENDPOINT` if yours is elsewhere.

## Evals

```sh
pip install -r evals/requirements.txt
python evals/run.py
```

Loads the frozen snapshot, starts the services with a fixed clock and the answer cache off, asks all 55 questions and writes a report to `evals/results/`. It needs `LLM_API_KEY` and stops spending at $1. See [evals/README.md](evals/README.md).

## Tests

```sh
cd ingestion-service && ./gradlew test   # Testcontainers: Postgres, Redis, LocalStack
cd agent-service && ./gradlew test       # Testcontainers Postgres, fake LLM and model service
cd model-service && pytest
cd scripts && pytest
cd evals && pytest
```

CI runs all of them and builds the web page on every push. The paid eval run is a separate GitHub workflow, Evals, started by hand. It needs the repository secret `LLM_API_KEY` and uploads the report as an artifact.

## Layout

| Folder | What it is |
|---|---|
| `ingestion-service/` | Pollers, queue consumers, PDF parsing, scrub detection, database migrations |
| `agent-service/` | Agent, tools, grounding check, search, MCP server, alerts, web API |
| `model-service/` | Dataset building, training, evaluation, `/predict` |
| `web/` | The page |
| `evals/` | Questions, frozen snapshot, runner |
| `scripts/` | Forecast PDF import |
| `infra/` | docker-compose, Terraform, Prometheus, Grafana, server scripts |
| `docs/` | [Sources](docs/SOURCES.md), [data model](docs/DATA_MODEL.md), [data report](docs/DATA_REPORT.md), [results](docs/RESULTS.md) |

The full plan and its phases are in [PLAN.md](PLAN.md).
