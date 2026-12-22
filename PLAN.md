# Scrubcast: AI Launch Scrub Predictor

Working name: **Scrubcast**. Predicts whether rocket launches from Cape Canaveral / Kennedy will scrub, explains why with an AI agent, and alerts users when the odds change.

## How to use this plan (for Claude Code)

- Work one phase at a time. At the end of each phase, stop, run all tests, summarize what was built, and wait for review before starting the next phase.
- Before writing integration code for any external source, check its current docs or fetch a live sample. Do not trust the URLs, field names or versions in this file blindly; they are starting points. Record what you verify in `docs/SOURCES.md`.
- Keep it simple. Do not add frameworks, services or abstractions this plan doesn't ask for.
- Commit after each completed task with a clear message.
- Never invent or estimate results. Every number in `docs/RESULTS.md`, the README or a resume bullet comes from a real run and says how it was measured. If the model loses to the official forecast, report that.
- Before creating any paid AWS resource, list the resources with an estimated monthly cost and wait for approval.

## Conventions

- Code: clean, readable, small classes. Comments are short, human-sounding, and have no trailing periods
- No em dashes anywhere (code, comments, README, docs, commit messages). Use commas, colons or separate sentences
- Java: Java 21, Spring Boot 3.x, Gradle (Kotlin DSL), records for DTOs, constructor injection
- Python: 3.12, FastAPI, uv or pip + `requirements.txt`, type hints
- Tests: JUnit 5 + Testcontainers (Postgres, Redis, LocalStack) for Java, pytest for Python
- Config through environment variables, never commit secrets. Provide `.env.example`
- All times stored in UTC

## Timeline

| Milestone | Target |
|---|---|
| Phase 1 deployed and archiving 24/7 | Dec 12 |
| Phase 2 dataset | Dec 19 |
| Phase 3 model | Dec 26 |
| Phase 4 agent | Jan 2 |
| Phases 5 to 7 | January |

## Goals and non-goals

**Goals**
1. Archive every Florida launch's schedule changes and every official weather forecast, starting as early as possible (data is lost if not collected)
2. Build a scrub dataset from scratch and train a simple, calibrated weather-scrub model
3. Beat or match the 45th Weather Squadron's Probability of Violation (PoV) on Brier score
4. Ship an AI agent (Spring AI) with tools, RAG, an MCP server, evals and tracing
5. Push alerts when a launch's scrub odds change meaningfully
6. Run it like a real service: retries, circuit breakers, single-run schedulers, metrics and dashboards

**Non-goals**
- No Monte Carlo simulation (too similar to my Apex project)
- No fancy dashboard. A minimal page plus Discord alerts is enough
- No predicting technical scrubs beyond a per-vehicle base rate
- No ocean buoy data, viewing spot rankings or live countdowns

## Architecture

```
                  ┌──────────────────────── ingestion-service (Spring Boot) ────────────────────────┐
 Launch Library 2 ─┤ LaunchPoller (adaptive) ──┐                                                     │
 45th WS PDFs ─────┤ ForecastPdfFetcher ───────┼──► SQS queues ──► consumers ──► PostgreSQL (+ pgvector)
 Open-Meteo ───────┤ WeatherPoller ────────────┘                                     ▲               │
                  │ Resilience4j on every external call, ShedLock on every scheduler │               │
                  └───────────────────────────────────────────────────────────────────┼───────────────┘
                                                                                      │
                  model-service (FastAPI) ◄── reads features ─────────────────────────┤
                       │ /predict                                                     │
                       ▼                                                              │
                  agent-service (Spring Boot + Spring AI) ── tools ──► Postgres, model-service
                       ├── REST chat API  ──► web (minimal React page)
                       ├── MCP server     ──► Claude Desktop / any MCP client
                       └── AlertService   ──► Discord webhook

 Observability: Micrometer ──► Prometheus ──► Grafana   |   OpenTelemetry + LLM traces ──► Langfuse
```

Redis: response cache for Launch Library 2 (rate limited).

## Reliability and observability

These apply to every service as it is built, starting in Phase 1.

- **Resilience4j** on every poller and external call (LL2, 45th WS site, Open-Meteo, LLM APIs, Discord): retry with backoff, circuit breaker, and a rate limiter sized to the source's verified limit. Back off on 429
- **ShedLock** (JDBC provider, Postgres `shedlock` table) on every `@Scheduled` job so a poller never runs twice, even with more than one instance up
- **Micrometer + Prometheus + Grafana** in docker-compose, with a provisioned Grafana dashboard. Track at least:
  - ingestion uptime (per poller: successful poll within its expected interval)
  - poll latency per source
  - SQS queue depth per queue
  - DLQ message count
  - PDF parse success rate (OK / PARTIAL / FAILED)
- **OpenTelemetry** for service tracing, exported to Langfuse's OTLP endpoint (verify support first)
- **Langfuse** (self-hosted in docker-compose) for LLM traces: prompts, responses, tokens, latency, cost

## Repo layout

```
scrubcast/
  ingestion-service/      # Spring Boot: pollers, PDF parsing, queue consumers
  agent-service/          # Spring Boot: Spring AI agent, RAG, MCP server, alerts
  model-service/          # FastAPI: features, training, /predict
  web/                    # Vite + React single page
  evals/                  # eval question set + runner
  infra/                  # docker-compose, LocalStack init, Prometheus/Grafana config
  infra/terraform/        # all AWS infrastructure
  docs/                   # SOURCES.md, DATA_MODEL.md, RESULTS.md
  PLAN.md
  README.md
```

## Deployment

- One small EC2 or Lightsail instance running docker-compose (Postgres, Redis, services, Prometheus, Grafana). No ECS Fargate, no RDS
- Real S3 for the raw PDF archive and real SQS for queues (both near free at this volume). LocalStack stays for local dev and tests
- All AWS resources defined in Terraform under `infra/terraform`. Nothing created by hand in the console
- Before `terraform apply` on anything that costs money, show the resource list and estimated monthly cost and wait for approval
- Nightly `pg_dump` to S3 so a lost instance doesn't lose the archive

## Data sources (verify each one first)

| Source | Use | Notes to verify |
|---|---|---|
| Launch Library 2 (The Space Devs) | Schedule, status, NET, pad, rocket, history | Free tier is about 15 req/hour. Check current API version and whether a dev endpoint (lldev) exists for testing. Filter to Florida pads (CCSFS, KSC). The adaptive cadence below must fit the verified limit |
| 45th Weather Squadron launch forecasts | Official PoV, primary concerns, liftoff winds, clouds, booster recovery weather | PDFs under `45thweathersquadron.nebula.spaceforce.mil`. Find the index page that links current forecasts. Store raw PDFs forever |
| Open-Meteo | Hourly forecast and historical weather at the Cape | Free, no key. Check the historical forecast API for backtesting |

## Data model (PostgreSQL)

Use Flyway migrations. Starting tables:

- `launch` (id from LL2, name, provider, rocket, pad, mission_type, orbit, created_at)
- `launch_snapshot` (id, launch_id, polled_at, status, net, window_start, window_end, net_precision, hold_reason, fail_reason, probability, content_hash, raw_json jsonb)
- `scrub_event` (id, launch_id, detected_at, old_net, new_net, hours_before_old_net, cause enum: WEATHER, TECHNICAL, RANGE, RECOVERY, UNKNOWN, cause_source)
- `weather_forecast` (id, launch_id, issued_at, valid_start, valid_end, pov_primary, pov_24h, pov_48h, primary_concerns text[], liftoff_wind_dir, liftoff_wind_min_mph, liftoff_wind_max_mph, cloud_layers jsonb, upper_wind_shear, booster_recovery_risk, solar_activity, discussion text, source_url, pdf_sha256, pdf_s3_key, parse_status)
- `weather_obs` (id, source, location, observed_at, forecast_for, temp_f, cloud_cover_pct, precip_prob, cape, wind_mph, gust_mph, raw jsonb)
- `prediction` (id, launch_id, created_at, model_version, p_weather_scrub, p_launch_today, p_launch_by_backup, features jsonb)
- `doc_chunk` (id, source_type, source_id, content, embedding vector, metadata jsonb) for RAG
- `alert` (id, launch_id, sent_at, channel, reason, payload)
- `llm_call` (id, purpose, provider, model, input_hash, created_at, latency_ms, input_tokens, output_tokens, cost_usd, status, response jsonb): cache and cost log for LLM calls
- `shedlock` (standard ShedLock schema)

Document the final schema in `docs/DATA_MODEL.md`.

---

## Phase 0: Scaffolding (done)

- [x] Monorepo layout above, root README with one-paragraph pitch and run instructions
- [x] `infra/docker-compose.yml`: Postgres 16 with pgvector, Redis 7, LocalStack (SQS + S3)
- [x] LocalStack init script creates queues (`launch-updates`, `forecast-pdfs`, `weather-obs`) with DLQs, and an S3 bucket `scrubcast-raw`
- [x] Spring Boot skeletons for both services with Actuator health checks
- [x] FastAPI skeleton with `/health`
- [x] GitHub Actions CI: build + test all three services on push

## Phase 1: Ingestion and archiving (time-critical, deployed by Dec 12)

Every launch we don't archive is data we can never get back. Snapshots and raw PDFs are the irreplaceable parts, so they ship first. Scrub detection and PDF parsing can run over the archive afterwards.

**1a. Archive and deploy (first, before polishing anything)**

- [x] `docs/SOURCES.md`: verified endpoints, sample payloads, rate limits and field meanings for LL2 and the 45th WS site
- [x] Flyway migrations for `launch`, `launch_snapshot`, `weather_forecast` and `shedlock` (weather_forecast holds the archive fields for now, the parser adds the forecast columns)
- [x] **LaunchPoller**: fetches upcoming launches at all 11 US sites (Florida only until 2026-12-16). Adaptive schedule: 60 / 10 / 5 min (5 min is the fastest the free tier allows). Redis response cache (LL2 has no ETag, so no conditional requests). Resilience4j retry, circuit breaker and rate limiter. ShedLock on the schedule
- [x] Every poll writes a `launch_snapshot` only if something changed (hash the relevant fields)
- [x] **Forecast PDF import** (`scripts/import_forecasts.py` plus ForecastPdfConsumer; replaces the automatic ForecastPdfFetcher: the 45th WS site blocks bots with a WAF challenge, see docs/SOURCES.md): reads forecast PDFs the owner downloads by hand, stores each raw PDF in S3 by sha256, records it with source = manual, enqueues on forecast-pdfs. Never re-archives a PDF already stored
- [x] Micrometer metrics on the poller, Prometheus + Grafana in the prod docker-compose with a provisioned dashboard and an uptime recording rule (the forecast import gets its metrics when it is built)
- [x] `infra/terraform`: instance, S3 bucket, SQS queues + DLQs, IAM role, security group, nightly backup. Cost estimate shown and approved before apply
- [x] Deploy with docker-compose on the instance. Confirm snapshots and PDFs are landing (2026-12-17)

**1b. Process and harden**

- [x] **ScrubDetector** (rule in docs/SOURCES.md, cause from LL2 editor comments and failreason since there is no hold reason): when a snapshot's NET moves later and the old NET was within 24h, create a `scrub_event`. Fill `cause` from hold reason text when present, otherwise UNKNOWN. Can be re-run over all stored snapshots
- [x] **ForecastPdfParser** (Apache PDFBox, ForecastParseJob reads PENDING rows from S3 every minute and links each forecast to its Florida launch by time): extracts PoV for each day, primary concerns, liftoff winds, cloud layers, risk criteria, discussion text. Sets `parse_status` to OK / PARTIAL / FAILED. Failed parses keep the raw PDF for reprocessing
- [ ] Parser tests against at least 5 saved real PDFs in `src/test/resources` (2 of 5 so far: KF-4 L-2 and L-1. Add each new download to `src/test/resources/forecasts` and ForecastPdfParserTest)
- [x] **WeatherPoller** (Open-Meteo, hourly for the Cape, 48 forecast hours per poll into `weather_obs`)
- [x] Queue consumers are idempotent (dedupe keys) and failed messages go to the DLQ
- [x] Structured logs plus a Discord alert when a parser fails or a source returns unexpected data (also DLQ messages and S3 fetch failures, once per key per hour. Logs only until `DISCORD_WEBHOOK_URL` is set)
- [x] Grafana dashboard covers ingestion uptime, poll latency, queue depth, DLQ count and parse success rate
- [x] Start the "Resume metrics" section in `docs/RESULTS.md` (launches tracked, PDFs archived, ingestion uptime, parse success rate)

**Done when:** it is deployed and archiving 24/7 by Dec 12, runs unattended for 48 hours, captures every Florida launch, and archives every forecast PDF.

## Phase 2: Historical backfill and dataset (by Dec 19)

- [x] Backfill past launches from Launch Library 2 for all US sites, since 2022 (`python -m dataset.backfill` in model-service; paginate slowly under the rate limit, resumable job)
- [x] Investigate how to detect past scrubs (LL2 editor comments from 2022 on, plus `model-service/dataset/scrub_reasons.csv` with a source link per reason): LL2 fields (status history, updates, NET changes), plus a manually curated CSV for recent seasons if needed. Write findings in `docs/SOURCES.md` before building
- [ ] Older 45th WS PDFs: waiting on a reply from the squadron, the site blocks automated downloads and we don't work around that. LL2 forecast comments stand in, coverage is in `docs/DATA_REPORT.md`
- [x] Backfill historical weather for each attempt from Open-Meteo (`python -m dataset.weather`, same day forecasts from 2022, day ahead ones from 2024-01-19)
- [x] Export script (`model-service/dataset/export.py`, slips and unknown reasons keep an empty label): one row per launch attempt with features + label (`weather_scrub` 0/1), saved as Parquet for the model service
- [x] `docs/DATA_MODEL.md` updated with dataset definition and known gaps
- [x] **Fallback check** (2026-12-19: owner approved keeping the weather scrub target, launch site weather only): if the data report shows too few labeled weather scrubs for a meaningful model, stop and propose an alternate target (any delay, or whether the official PoV rises before launch). Do not change the target without approval

- [x] US-wide launch report (`docs/DATA_REPORT.md`): launches, scrubs and delays per site and per rocket, from the archive and backfill (all sites, not only Florida)

**Done when:** there's a clean Florida dataset with a row count, scrub rate and forecast coverage printed in a short data report, plus the US-wide report.

## Phase 3: Model service (by Dec 26)

- [x] Features: official PoV, primary concern flags (cumulus, anvil, lightning, winds, thick cloud), cloud tops, liftoff wind max, booster recovery risk, precip probability, CAPE, hour of day (local), month, rocket family, pad, provider's recent scrub rate. Built 2026-12-19 with PoV, gusts, CAPE and cloud cover only: 20 weather scrubs can't support more, and the PDF fields exist for two forecasts. The served model uses PoV alone, see docs/RESULTS.md
- [x] Baseline 1: official PoV used directly as the scrub probability
- [x] Model: logistic regression first, then XGBoost only if it clearly helps (not tried, too few scrubs). Calibrate with scikit-learn `CalibratedClassifierCV` (sigmoid or isotonic, picked on validation data, with time-ordered folds)
- [x] Time-based split (train on older launches, test on newer). No random split
- [x] Metrics: Brier score, log loss, calibration curve, compared against Baseline 1. Write results to `docs/RESULTS.md` with plots
- [x] Simple backup-day rule: p_launch_by_backup = 1 - p_scrub_today * p_scrub_backup (using the 24h PoV features). No simulation
- [x] Technical scrub base rate per rocket family, reported separately
- [x] `POST /predict` (launch features in, probabilities + top contributing factors out) and `GET /model/info`
- [x] Version models, save artifacts, log which version made each prediction

**Done when:** `docs/RESULTS.md` shows Brier score vs the official forecast, honestly, even if the model doesn't win.

## Phase 4: AI agent (Spring AI, by Jan 2)

- [x] Check the current Spring AI version, its tool-calling API and MCP server starter before writing code
- [x] LLM provider configurable (Anthropic or OpenAI) through env vars
- [x] Tools (each one a small, tested Java method):
  - `getUpcomingLaunches(days)`
  - `getLaunch(launchId)`
  - `getScrubPrediction(launchId)` calls model-service
  - `getOfficialForecast(launchId)` latest parsed 45th WS forecast
  - `getLaunchHistory(rocket, pad, limit)` with scrub counts
- [x] **Structured outputs**: LLM reads each forecast's discussion text and extracts JSON (risk factors, timing in window, trend vs previous forecast). Uses a cheap model, set through env vars. Stored in `forecast_insight` and shown to the agent. Not a model feature yet, only two forecasts exist
- [x] **LLM reliability**, for every LLM call:
  - validate structured output against a JSON schema, retry once on invalid output, then mark it failed
  - cache responses by a hash of model + prompt + input in `llm_call`
  - log latency, tokens and cost per call (Micrometer + Langfuse)
  - Resilience4j retry and circuit breaker; when the LLM API fails, fall back to a plain template answer built from tool results
- [x] **RAG**: chunk and embed forecast discussions, launch summaries and the public launch weather rules into `doc_chunk` (pgvector). Retrieval tool `searchLaunchKnowledge(query)`. Answers cite sources
- [x] **Grounding check**: after each answer, verify every number in the response appears in a tool result from that turn. If not, regenerate once, then flag it
- [x] `POST /chat` streaming endpoint (SSE). Tool progress streams live, the answer arrives in one piece after the grounding check
- [x] **MCP server**: expose the same tools through Spring AI's MCP server so Claude Desktop can use them. Document setup in README
- [ ] (OpenTelemetry export built and checked against a test receiver 2026-12-20. Open: try it with a real Langfuse, which asks for 16 GB of memory) **Tracing**: Langfuse self-hosted in docker-compose for LLM traces (prompts, tokens, latency, cost per agent turn and tool call). OpenTelemetry for service spans

- [x] First real LLM answers: the Phase 5 eval runs on 2026-12-22

**Done when:** I can ask "Will tonight's launch go, and why?" and get a grounded, cited answer, both through the API and Claude Desktop.

## Phase 5: Evals (January)

- [x] `evals/questions.yaml`: 50+ questions with expected tool calls and checkable facts (frozen against a DB snapshot so answers are stable)
  - factual ("What was the PoV for launch X?")
  - comparison ("Which pad scrubs more for weather?")
  - reasoning ("Why is tonight riskier than tomorrow?")
  - trick questions (launch doesn't exist, question needs data we don't have)
- [x] Runner reports: correct tool selection rate, factual accuracy, ungrounded number rate, refusal correctness, p95 latency, cost per answer
- [x] Run in CI on demand (manual workflow), save results history in `evals/results/`
- [x] Record before/after numbers for the grounding check in `docs/RESULTS.md`

**Done when:** one command produces an eval report and the grounding check's impact is measured.

## Phase 6: Alerts and web page (January)

- [x] AlertService: when a launch's p_launch_today changes by 15+ points, the official PoV changes, or a scrub is detected, send a Discord webhook message with a short agent-written explanation. Dedupe so the same alert isn't sent twice
- [x] `web/`: one minimal page with upcoming launches, our odds next to the official PoV, and a chat box
- [x] All services in one docker-compose (`--profile app` in infra/docker-compose.yml). On the owner's PC instead of the instance: AWS stops on Dec 31 and the 2 GB box can't hold the agent (owner decision 2026-12-16)
- [x] README architecture diagram
- [ ] README demo GIF, recorded during the real launch below

**Done when:** a real launch goes through the full flow: forecast published, prediction updated, alert sent, chat answers correctly.

## Phase 7: Results and write-up (January)

- [ ] `docs/RESULTS.md`: dataset size, Brier score vs official forecast, calibration plot, eval numbers, ingestion uptime, alert latency. Draft 2026-12-22: all in except the final uptime (Dec 31) and alert latency (first real launch)
- [x] README: pitch, architecture, results table, how to run, MCP setup (2026-12-22, the demo GIF comes with Phase 6)
- [ ] Fill in resume bullet numbers from real results only. Draft in docs/RESUME.md, two numbers PENDING

## Phase 8 (stretch, after Phase 7): expand the model to all US sites

- [ ] Only once the Florida model is done and written up
- [ ] Per-site weather features (Open-Meteo at each site) and a site feature or one model per site
- [ ] Outside Florida there is no 45th WS PoV, so compare against a per-site historical base rate. Check first whether any other site publishes official launch forecasts
- [ ] Report Florida and non-Florida results separately in `docs/RESULTS.md`

## Resume metrics

Kept as a running section in `docs/RESULTS.md` from Phase 1 on. Each number states how and when it was measured.

- Launches tracked
- Forecast PDFs archived
- Ingestion uptime
- Parse success rate
- Brier score vs 45th WS PoV (and % difference)
- Ungrounded number rate before and after the grounding check
- Eval tool-selection accuracy
- Alert latency from forecast published to Discord message

## Risks

- **Small dataset**: keep the model simple, use time-based splits, report uncertainty. Fallback target in Phase 2
- **Scrub labels are hard to get historically**: start live archiving in Phase 1 immediately, curate a CSV if needed
- **Sources change format**: parser status tracking, raw archives, alerts on failure
- **Rate limits**: Resilience4j rate limiters, Redis caching, slow resumable backfills
- **Single instance**: one box is a single point of failure. Nightly backups to S3, restart policies, and uptime tracked honestly
- **Langfuse footprint**: self-hosted Langfuse v3 needs ClickHouse and more. Check its memory needs against the instance size before Phase 4 deploy; it may only run locally
