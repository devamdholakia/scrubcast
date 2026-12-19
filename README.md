# Scrubcast

Scrubcast predicts whether a rocket launch from Cape Canaveral or Kennedy Space Center will scrub. It archives every Florida launch schedule change and every official 45th Weather Squadron forecast, trains a calibrated weather-scrub model on that data, and compares it honestly against the official Probability of Violation. On 212 past attempts (11 weather scrubs), recalibrating the official number cut its Brier score from 0.082 to 0.042. Method and limits are in [docs/RESULTS.md](docs/RESULTS.md). An AI agent explains the odds in plain language (with sources), answers questions through a chat API and an MCP server, and sends Discord alerts when a launch's odds change.

See [PLAN.md](PLAN.md) for the full plan and phases.

## Layout

| Folder | What it is |
|---|---|
| `ingestion-service/` | Spring Boot: pollers, PDF parsing, queue consumers |
| `agent-service/` | Spring Boot: Spring AI agent, RAG, MCP server, alerts |
| `model-service/` | FastAPI: features, training, `/predict` |
| `web/` | Vite + React single page |
| `evals/` | Eval question set and runner |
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

## Tests

```sh
cd ingestion-service && ./gradlew test
cd agent-service && ./gradlew test
cd model-service && pytest
```

CI runs all three on every push.
