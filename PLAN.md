# Scrubcast: AI Launch Scrub Predictor

Working name: **Scrubcast**. Predicts whether rocket launches from Cape Canaveral / Kennedy will scrub, explains why with an AI agent, and alerts users when the odds change.

## How to use this plan (for Claude Code)

- Work one phase at a time. At the end of each phase, stop, summarize what was built, run the tests, and wait for review before starting the next phase.
- Before writing integration code for any external source, check its current docs or fetch a live sample. Do not trust the URLs, field names or versions in this file blindly; they are starting points. Record what you verify in `docs/SOURCES.md`.
- Keep it simple. Do not add frameworks, services or abstractions this plan doesn't ask for.
- Commit after each completed task with a clear message.

## Conventions

- Code: clean, readable, small classes. Comments are short, human-sounding, and have no trailing periods
- No em dashes anywhere (code comments, README, docs). Use commas, colons or separate sentences
- Java: Java 21, Spring Boot 3.x, Gradle (Kotlin DSL), records for DTOs, constructor injection
- Python: 3.12, FastAPI, uv or pip + `requirements.txt`, type hints
- Tests: JUnit 5 + Testcontainers (Postgres, Redis, LocalStack) for Java, pytest for Python
- Config through environment variables, never commit secrets. Provide `.env.example`
- All times stored in UTC

## Goals and non-goals

**Goals**
1. Archive every Florida launch's schedule changes and every official weather forecast, starting as early as possible (data is lost if not collected)
2. Build a scrub dataset from scratch and train a simple, calibrated weather-scrub model
3. Beat or match the 45th Weather Squadron's Probability of Violation (PoV) on Brier score
4. Ship an AI agent (Spring AI) with tools, RAG, an MCP server, evals and tracing
5. Push alerts when a launch's scrub odds change meaningfully

**Non-goals**
- No Monte Carlo simulation (too similar to my Apex project)
- No fancy dashboard. A simple page plus Discord alerts is enough
- No predicting technical scrubs beyond a per-vehicle base rate

## Architecture

```
                  ┌──────────────────────────── ingestion-service (Spring Boot) ───────────────────────────┐
 Launch Library 2 ─┤ LaunchPoller (adaptive) ──┐                                                            │
 45th WS PDFs ─────┤ ForecastPdfFetcher ───────┼──► SQS queues ──► consumers ──► PostgreSQL (+ pgvector)    │
 Open-Meteo ───────┤ WeatherPoller ────────────┤                                     ▲                      │
 NOAA NDBC buoys ──┤ BuoyPoller ───────────────┘                                     │                      │
                  └───────────────────────────────────────────────────────────────────┼──────────────────────┘
                                                                                      │
                  model-service (FastAPI) ◄── reads features ─────────────────────────┤
                       │ /predict                                                     │
                       ▼                                                              │
                  agent-service (Spring Boot + Spring AI) ── tools ──► Postgres, model-service
                       ├── REST chat API  ──► web (small React page)
                       ├── MCP server     ──► Claude Desktop / any MCP client
                       └── AlertService   ──► Discord webhook
```

Redis: response cache for Launch Library 2 (rate limited) and pub/sub for live countdown updates.

## Repo layout

```
scrubcast/
  ingestion-service/      # Spring Boot: pollers, PDF parsing, queue consumers
  agent-service/          # Spring Boot: Spring AI agent, RAG, MCP server, alerts
  model-service/          # FastAPI: features, training, /predict
  web/                    # Vite + React single page
  evals/                  # eval question set + runner
  infra/                  # docker-compose, LocalStack init, DB migrations if shared
  docs/                   # SOURCES.md, DATA_MODEL.md, RESULTS.md
  PLAN.md
  README.md
```

## Data sources (verify each one first)

| Source | Use | Notes to verify |
|---|---|---|
| Launch Library 2 (The Space Devs) | Schedule, status, NET, pad, rocket, history | Free tier is about 15 req/hour. Check current API version and whether a dev endpoint (lldev) exists for testing. Filter to Florida pads (CCSFS, KSC) |
| 45th Weather Squadron launch forecasts | Official PoV, primary concerns, liftoff winds, clouds, booster recovery weather | PDFs under `45thweathersquadron.nebula.spaceforce.mil`. Find the index page that links current forecasts. Store raw PDFs forever |
| Open-Meteo | Hourly forecast and historical weather at the Cape | Free, no key. Check the historical forecast API for backtesting |
| NOAA NDBC buoys | Wave height and wind offshore | Pick buoys near drone ship landing zones. Plain text feeds |

## Data model (PostgreSQL)

Use Flyway migrations. Starting tables:

- `launch` (id from LL2, name, provider, rocket, pad, mission_type, orbit, created_at)
- `launch_snapshot` (id, launch_id, polled_at, status, net, window_start, window_end, net_precision, hold_reason, fail_reason, probability, raw_json jsonb)
- `scrub_event` (id, launch_id, detected_at, old_net, new_net, hours_before_old_net, cause enum: WEATHER, TECHNICAL, RANGE, RECOVERY, UNKNOWN, cause_source)
- `weather_forecast` (id, launch_id, issued_at, valid_start, valid_end, pov_primary, pov_24h, pov_48h, primary_concerns text[], liftoff_wind_dir, liftoff_wind_min_mph, liftoff_wind_max_mph, cloud_layers jsonb, upper_wind_shear, booster_recovery_risk, solar_activity, discussion text, pdf_s3_key, parse_status)
- `weather_obs` (id, source, location, observed_at, forecast_for, temp_f, cloud_cover_pct, precip_prob, cape, wind_mph, gust_mph, raw jsonb)
- `buoy_obs` (id, station, observed_at, wave_height_m, wind_mph, raw jsonb)
- `prediction` (id, launch_id, created_at, model_version, p_weather_scrub, p_launch_today, p_launch_by_backup, features jsonb)
- `doc_chunk` (id, source_type, source_id, content, embedding vector, metadata jsonb) for RAG
- `alert` (id, launch_id, sent_at, channel, reason, payload)

Document the final schema in `docs/DATA_MODEL.md`.

---

## Phase 0: Scaffolding (half a day)

- [ ] Monorepo layout above, root README with one-paragraph pitch and run instructions
- [ ] `infra/docker-compose.yml`: Postgres 16 with pgvector, Redis 7, LocalStack (SQS + S3)
- [ ] LocalStack init script creates queues (`launch-updates`, `forecast-pdfs`, `weather-obs`) with DLQs, and an S3 bucket `scrubcast-raw`
- [ ] Spring Boot skeletons for both services with Actuator health checks
- [ ] FastAPI skeleton with `/health`
- [ ] GitHub Actions CI: build + test all three services on push

**Done when:** `docker compose up` plus each service starts cleanly and CI is green.

## Phase 1: Ingestion and archiving (start ASAP, this is time-critical)

- [ ] `docs/SOURCES.md`: verified endpoints, sample payloads, rate limits, field meanings
- [ ] **LaunchPoller**: fetches upcoming Florida launches. Adaptive schedule: every 60 min normally, every 10 min inside T-24h, every 1 min inside T-2h. Respect the rate limit with a token budget in Redis, cache responses, use conditional requests if supported. Back off on 429
- [ ] Every poll writes a `launch_snapshot` only if something changed (hash the relevant fields)
- [ ] **ScrubDetector**: when a snapshot's NET moves later and the old NET was within 24h, create a `scrub_event`. Fill `cause` from hold reason text when present, otherwise UNKNOWN
- [ ] **ForecastPdfFetcher**: finds new 45th WS forecast PDFs, stores raw PDF in S3, enqueues for parsing. Never re-download a PDF already archived
- [ ] **ForecastPdfParser** (Apache PDFBox): extracts PoV for each day, primary concerns, liftoff winds, cloud layers, risk criteria, discussion text. Sets `parse_status` to OK / PARTIAL / FAILED. Failed parses keep the raw PDF for reprocessing
- [ ] Parser tests against at least 5 saved real PDFs in `src/test/resources`
- [ ] **WeatherPoller** (Open-Meteo, hourly for the Cape) and **BuoyPoller** (NDBC)
- [ ] Queue consumers are idempotent (dedupe keys) and failed messages go to the DLQ
- [ ] Structured logs plus a Discord alert when a parser fails or a source returns unexpected data
- [ ] Deploy ingestion only to AWS (ECS Fargate or a small EC2 / Lightsail box) with RDS or a managed Postgres, so data collection starts running 24/7 now

**Done when:** it runs unattended for 48 hours, captures every Florida launch, and archives every forecast PDF.

## Phase 2: Historical backfill and dataset

- [ ] Backfill past Florida launches from Launch Library 2 (paginate slowly under the rate limit, resumable job)
- [ ] Investigate how to detect past scrubs: LL2 fields (status history, updates, NET changes), plus a manually curated CSV for recent seasons if needed. Write findings in `docs/SOURCES.md` before building
- [ ] Try to backfill older 45th WS PDFs if their URLs follow a predictable pattern. Record coverage (how many launches have a forecast)
- [ ] Backfill historical weather for each launch window from Open-Meteo
- [ ] Export script: one row per launch attempt with features + label (`weather_scrub` 0/1), saved as Parquet for the model service
- [ ] `docs/DATA_MODEL.md` updated with dataset definition and known gaps

**Done when:** there's a clean dataset with a row count, scrub rate and forecast coverage printed in a short data report.

## Phase 3: Model service

- [ ] Features: official PoV, primary concern flags (cumulus, anvil, lightning, winds, thick cloud), cloud tops, liftoff wind max, precip probability, CAPE, wave height, hour of day (local), month, rocket family, pad, provider's recent scrub rate
- [ ] Baseline 1: official PoV used directly as the scrub probability
- [ ] Model: logistic regression first, then XGBoost only if it clearly helps. Calibrate (isotonic or Platt)
- [ ] Time-based split (train on older launches, test on newer). No random split
- [ ] Metrics: Brier score, log loss, calibration curve, compared against Baseline 1. Write results to `docs/RESULTS.md` with plots
- [ ] Simple backup-day rule: p_launch_by_backup = 1 - p_scrub_today * p_scrub_backup (using the 24h PoV features). No simulation
- [ ] Technical scrub base rate per rocket family, reported separately
- [ ] `POST /predict` (launch features in, probabilities + top contributing factors out) and `GET /model/info`
- [ ] Version models, save artifacts, log which version made each prediction

**Done when:** `docs/RESULTS.md` shows Brier score vs the official forecast, honestly, even if the model doesn't win.

## Phase 4: AI agent (Spring AI)

- [ ] Check the current Spring AI version, its tool-calling API and MCP server starter before writing code
- [ ] LLM provider configurable (Anthropic or OpenAI) through env vars
- [ ] Tools (each one a small, tested Java method):
  - `getUpcomingLaunches(days)`
  - `getLaunch(launchId)`
  - `getScrubPrediction(launchId)` calls model-service
  - `getOfficialForecast(launchId)` latest parsed 45th WS forecast
  - `getLaunchHistory(rocket, pad, limit)` with scrub counts
  - `rankViewingSpots(launchId)` using a small hand-made table of public viewing spots (coords, drive time from Orlando) plus cloud cover
- [ ] **Structured outputs**: LLM reads each forecast's discussion text and extracts JSON (risk factors, timing in window, trend vs previous forecast). Validate against a schema, store, and feed as model features
- [ ] **RAG**: chunk and embed forecast discussions, launch summaries and the public launch weather rules into `doc_chunk` (pgvector). Retrieval tool `searchLaunchKnowledge(query)`. Answers cite sources
- [ ] **Grounding check**: after each answer, verify every number in the response appears in a tool result from that turn. If not, regenerate once, then flag it
- [ ] `POST /chat` streaming endpoint (SSE)
- [ ] **MCP server**: expose the same tools through Spring AI's MCP server so Claude Desktop can use them. Document setup in README
- [ ] **Tracing**: OpenTelemetry spans for each agent turn and tool call (latency, tokens, cost). Export to a local Jaeger or Langfuse in docker-compose

**Done when:** I can ask "Will tonight's launch go and where should I watch from?" and get a grounded, cited answer, both through the API and Claude Desktop.

## Phase 5: Evals

- [ ] `evals/questions.yaml`: 50+ questions with expected tool calls and checkable facts (frozen against a DB snapshot so answers are stable)
  - factual ("What was the PoV for launch X?")
  - comparison ("Which pad scrubs more for weather?")
  - reasoning ("Why is tonight riskier than tomorrow?")
  - trick questions (launch doesn't exist, question needs data we don't have)
- [ ] Runner reports: correct tool selection rate, factual accuracy, ungrounded number rate, refusal correctness, p95 latency, cost per answer
- [ ] Run in CI on demand (manual workflow), save results history in `evals/results/`
- [ ] Record before/after numbers for the grounding check in `docs/RESULTS.md`

**Done when:** one command produces an eval report and the grounding check's impact is measured.

## Phase 6: Alerts and web page

- [ ] AlertService: when a launch's p_launch_today changes by 15+ points, the official PoV changes, or a scrub is detected, send a Discord webhook message with a short agent-written explanation. Dedupe so the same alert isn't sent twice
- [ ] Live countdown: Redis pub/sub to an SSE endpoint
- [ ] `web/`: one page with upcoming launches, odds, official PoV next to my model's prediction, live updates, and a chat box. Keep styling minimal
- [ ] Deploy all services (Docker images, AWS). README has a demo GIF and architecture diagram

**Done when:** a real launch goes through the full flow: forecast published, prediction updated, alert sent, chat answers correctly.

## Phase 7: Results and write-up

- [ ] `docs/RESULTS.md`: dataset size, Brier score vs official forecast, calibration plot, eval numbers, ingestion uptime, alert latency
- [ ] README: pitch, architecture, results table, how to run, MCP setup
- [ ] Fill in resume bullet numbers from real results only

## Metrics to collect for the resume

- Number of launches tracked and forecasts archived
- Brier score vs 45th WS PoV (and % difference)
- Ungrounded number rate before and after the grounding check
- Eval tool-selection accuracy
- Alert latency from forecast published to Discord message
- Ingestion uptime

## Risks

- **Small dataset**: keep the model simple, use time-based splits, report uncertainty
- **Scrub labels are hard to get historically**: start live archiving in Phase 1 immediately, curate a CSV if needed
- **Sources change format**: parser status tracking, raw archives, alerts on failure
- **Rate limits**: Redis token budget, caching, slow resumable backfills
