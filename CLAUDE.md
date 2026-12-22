# Scrubcast: working notes for Claude Code

Read this first, then PLAN.md (the full plan) and docs/SOURCES.md (verified source facts).
Last updated 2026-12-06.

## Rules (from the owner, apply to every phase)

- One phase at a time. At the end of each phase: run all tests, summarize what was built, wait for review
- Verify every external source against live docs or a real sample before writing integration code. Record findings in docs/SOURCES.md
- Commit after each completed task with a clear message
- Testcontainers for Java integration tests, pytest for Python
- Never invent or estimate results. Every number in docs/RESULTS.md, the README or anything resume-facing comes from a real run and says how it was measured. If the model loses to the official forecast, say so
- Keep a running "Resume metrics" section in docs/RESULTS.md: launches tracked, forecast PDFs archived, ingestion uptime, parse success rate, Brier score vs official PoV, ungrounded number rate before/after the grounding check, eval tool-selection accuracy, alert latency
- Code style: clean, small classes, short human-sounding comments with no trailing periods
- No em dashes anywhere: code, comments, docs, README, commits
- Keep it simple. No frameworks or services beyond PLAN.md
- Before creating any paid AWS resource: show the resources and estimated monthly cost, wait for OK

## Timeline

- Phase 1 deployed and archiving 24/7 by Dec 12
- Phase 2 by Dec 19, Phase 3 by Dec 26, Phase 4 by Jan 2
- Phases 5 to 7 during January

## Where things stand

**Done**
- Phase 0 scaffolding
- PLAN.md updated with the owner's cuts and additions (commit 0b1925b)
- docs/SOURCES.md: LL2, 45th WS and Open-Meteo checked against live sources (e935671)
- LaunchPoller end to end (d857051): LL2 -> SQS launch-updates -> consumer -> Postgres
  - adaptive cadence 60 / 10 / 5 min (PollCadence), poll times in Redis (Ll2PollState)
  - Resilience4j retry, circuit breaker, rate limiter (3 per 15 min) on Ll2Client
  - ShedLock (JDBC, `shedlock` table) on the poller
  - snapshot written only when the content hash changes (LaunchParser, LaunchIngester)
  - bad messages go to launch-updates-dlq via the redrive policy
  - Micrometer metrics at /actuator/prometheus: poll duration, last success, expected interval, queue depth (all queues and DLQs), snapshots created, consumer failures
  - 21 tests pass (unit + Testcontainers with Postgres, Redis, LocalStack)
  - Live smoke test 2026-12-06: one real LL2 request stored 3 Florida launches, ShedLock row written, all metrics exposed

**Phase 1, built 2026-12-17 (all deployed on AWS once the owner pushes the last commit)**
- AWS via Terraform: 17 resources, instance i-0084a16a2575e9e28 (t4g.small, us-east-1d), bucket scrubcast-raw-<account id>, reached only with SSM. State copy in C:\Users\devd4\Documents\scrubcast-tfstate-backup, refresh it after every apply. Nightly pg_dump to S3 at 08:00 UTC
- Prometheus + Grafana (infra/prometheus, infra/grafana). Uptime = recording rules scrubcast:ll2_fresh and scrubcast:weather_fresh (1 when the last success is within the max expected interval of the last hour plus 5 min), uptime % = sum_over_time / samples the range should have, so gaps count as down
- Forecast PDF import: scripts/import_forecasts.py on the owner's PC -> S3 raw/forecasts/<sha256>.pdf -> forecast-pdfs -> ForecastPdfConsumer -> weather_forecast (PENDING)
- ForecastParseJob + ForecastPdfParser (PDFBox, sorted by position): every minute parses PENDING rows from S3, sets OK / PARTIAL / FAILED, links the launch by valid window at Florida pads (names differ across sources). Set a row back to PENDING to reparse
- ScrubDetector (scrub package): rule and cause keywords in docs/SOURCES.md, runs after each new snapshot and over everything on startup
- WeatherPoller: Open-Meteo hourly for the Cape, 48 forecast hours per poll -> weather-obs -> weather_obs
- Alerter: Discord webhook (DISCORD_WEBHOOK_URL, logs only when unset), once per key per hour via Redis, on LL2 and Open-Meteo poll failures, parse PARTIAL/FAILED, S3 fetch failures and DLQ messages
- docs/RESULTS.md has the Resume metrics section with measured numbers
- Tests: 69 Java in ingestion-service, 36 Java in agent-service, 8 pytest for scripts, 59 pytest for model-service

**Phase 1 still open**
- Done 2026-12-20: ran unattended from Dec 17 through KF-4, ingestion container up 2 days before the deploy
- Parser tests on 5+ real PDFs (4 so far: KF-4 L-2 and L-1 from 2026, Crew-5 and Artemis I from 2022, downloaded by hand from patrick.spaceforce.mil, which blocks bots with Akamai 403). The parser reads both layouts, see docs/SOURCES.md. Add each new download to ingestion-service/src/test/resources/forecasts and ForecastPdfParserTest. Keep old PDFs in Downloads/old-forecasts, never Downloads itself, or import_forecasts.py archives them
- Done 2026-12-22: Discord webhook on the box, ops alerts go to the owner's channel
- Remeasure docs/RESULTS.md at the end of the AWS window

**Phase 2, done 2026-12-19**
- model-service/dataset/backfill.py (resumable LL2 download into data/raw/ll2, git ignored), attempts.py (attempts with reasons from editor comments), scrub_reasons.csv (reviewed reasons with source links, owner to review)
- Label decided by the owner: weather scrub = launch site weather only. Recovery and ascent weather are separate, unknown reasons stay out of training
- weather.py (Open-Meteo by year into data/raw/open-meteo), export.py (data/florida_attempts.parquet), report.py (writes docs/DATA_REPORT.md with Florida and US-wide sections). Rebuild steps in docs/DATA_MODEL.md
- Slips have no known attempt hour, so they stay in the table with an empty label
- Phase 3: say which weather a model used. same_day_* is newer than the official forecast, day_ahead_* is fairer but starts 2024-01-19. Never use the comment column as a feature

**Phase 3, done 2026-12-19**
- model-service/training: features.py, evaluate.py (quarterly walk forward from 2024, bootstrap intervals), train.py (writes app/models/pov-<date>.json, commit it), plots.py (docs/images)
- Served model = logistic regression on the PoV log odds only. Brier 0.042 vs 0.082 for the raw PoV on 212 attempts with 11 scrubs. Weather inputs did not help with day ahead forecasts, so they were left out by a rule fixed before scoring
- Say "recalibrates the official forecast", never "beats the forecasters"
- app: POST /predict (rocket, pov_pct, backup_pov_pct), GET /model/info. Each prediction is logged with its model version. No prediction table yet

**Phase 7, drafted 2026-12-22**
- README rewritten for visitors: pitch, results table, diagram, how to run, MCP, evals, tests. docs/RESUME.md has the bullets with a source under each
- Still to fill in: final uptime and launches tracked (remeasure Dec 31), alert latency and the demo GIF (first real Florida launch), the real AWS bill (never quote the $8 estimate)

**Phase 6, built 2026-12-22, waiting for a real Florida launch**
- agent alert package: AlertJob (every minute: new official PoV, scrub, our chance moving 15+ points), AlertWriter (numbers from data, LLM adds 1 or 2 sentences, dropped if it adds a number), DiscordSender. Migration V7 launch_alert holds every alert with event_at and sent_at, so alert latency = sent_at - event_at. First odds value per launch is a BASELINE row, not an alert
- /api/launches and /api/alerts in LaunchController. web/: Vite 8 + React 19, launches with both chances, alerts, chat over SSE. nginx in Docker forwards /api and /chat
- infra/docker-compose.yml --profile app runs ingestion, model, agent and web on the PC. Dockerfiles use the gradle:9.8.2-jdk21 image because GitHub's file servers (wrapper and model downloads) failed from the owner's network on 2026-12-22. infra/seed-embeddings.sh puts the search model into the agent volume once
- scripts/import_forecasts.py --local imports PDFs into LocalStack, for after the AWS shutdown
- Tried 2026-12-22 on frozen Dec 18 data: one alert for the first KF-4 forecast, none for the unchanged L-1. Full Docker stack: page, API and a real chat answer through nginx (8.7 s, grounded)
- Done when: a real Florida launch goes through it with the stack running on the PC: forecast imported, prediction updated, alert sent, chat right. Then measure alert latency and record the demo GIF
- DISCORD_WEBHOOK_URL is in the owner's local .env since 2026-12-22, a test message arrived (HTTP 204). Also on the AWS box since the same day (added to /opt/scrubcast/.env through SSM, ingestion recreated, test HTTP 204). The URL is in the SSM Run Command history for 30 days
- Next Florida launches as of 2026-12-22: Globalstar and USSF-31 (no day set, placeholder Dec 31), Starliner-1 Jan 19

**Phase 5, done 2026-12-22, reviewed**
- evals/: questions.yaml (55: 23 factual, 9 comparison, 11 reasoning, 12 trick), run.py, scoring.py, services.py, build_snapshot.sh. One run gives the grounding rate before (first draft) and after (final answer)
- Snapshot evals/snapshot/scrubcast-20261218T20Z.dump: AWS backup of Dec 20 cut back to 2026-12-18T20:00Z (night before LF-04), plus the 542 attempts before then and search passages. Expected facts belong to it
- Agent: FIXED_TIME freezes the clock, LLM_CACHE=false turns the answer cache off, getLaunchHistory returns attempts and takes a mission name, GroundingCheck skips "Falcon 9" and "Block 5"
- Two paid runs on 2026-12-22 ($0.060 and $0.055), results in evals/results and docs/RESULTS.md. Run 2: tool selection 100%, factual 100%, refusals 91.7%, ungrounded 3.6% before and 0% after. One run per version, answers vary between runs
- Grading patterns were widened twice after reading answers (Globalstar, Starship). Say so whenever the numbers are quoted
- LLM_API_KEY is in the owner's .env and is a repo secret since 2026-12-22. The Evals workflow ran on GitHub that day with 2 questions: both answered and passed, $0.0018, 2 min 10 s. The artifact also holds the committed reports, read the newest file

**Phase 4, built 2026-12-20, first real LLM answers in the Phase 5 eval runs**
- agent-service on Spring Boot 4.2.1 and Spring AI 2.1.1 (ingestion stays on 3.5). Packages: launch (tools, queries, model client), llm (TrackedChatModel: cache, daily budget, retry, breaker, llm_call row), chat (ChatService, GroundingCheck, SSE), knowledge (local embeddings, doc_chunk), forecast (discussion to JSON)
- Migration V6 is in ingestion-service, which owns every migration. Agent tests run those files
- Default LLM claude-haiku-5-5, same price as gpt-6-luna. Off until LLM_ENABLED=true and LLM_API_KEY are set in .env. Spending cap $0.25 a day
- MCP at /mcp with the same six tools, works without a key. Listens on localhost only
- The grounding check reads digits only, and small numbers can match by chance. Measure it in Phase 5
- psycopg is blocked by Windows app control on the owner's PC, so dataset/load.py uses pg8000
- Agent is not in docker-compose.prod.yml, the AWS box has 2 GB and shuts down Dec 31

## Decisions and findings to remember

- **LL2:** v2.3.0, 15 requests/hour free on prod and on lldev. lldev data is stale, schema checks only. Florida = location__ids 12 (CCSFS) and 27 (KSC). No ETag or Last-Modified, so no conditional requests. Detailed mode is about 38 KB per launch, so the poller asks only for launches with NET within 30 days. Every manual curl spends from the same 15/hour budget the poller uses
- **No `holdreason` in LL2 2.3.0.** Scrub causes must come from `updates[].comment` and `failreason`. The plan's hold_reason column was dropped
- **1 min polling inside T-2h is impossible** on the free tier. 5 min is the fastest
- **45th WS site blocks automated clients** with an AWS WAF JavaScript challenge (HTTP 202, `x-amzn-waf-action: challenge`). Decision: do not bypass it (no spoofed user agents, no headless challenge solving, no indirect fetching). Claude Code's permission check also denied probing it and querying the Internet Archive for it
- **How forecasts get in instead:** the owner downloads PDFs in their own browser (prompt below), then the import command archives them. PDF URLs look like `/assets/LaunchForecasts/Falcon%209%20CRS-33%20L-1%20Forecast%20-%2024%20Aug%20Launch.pdf`. Forecasts start about 5 days before a launch
- **Backup forecast signal:** LL2 `probability` is stored in every snapshot, but only gets filled in about a day before launch (KF-4: 55 on Dec 18, 70 after liftoff). Use pre-launch snapshots only
- **KF-4 (LF-04) launched 2026-12-19 11:18 UTC**, 2 h 25 min late but inside its window, no scrub. PoV was 45% at L-2 and L-1. It exposed a false scrub in ScrubRule, fixed the same day by checking the window end. Deployed 2026-12-20 (1500be1): the KF-4 row was removed on startup. Left: Starlink 15-21 (VSFB, Dec 20 to 23, UNKNOWN) and Starship Flight 16 (Dec 20 to 21, TECHNICAL)
- **scripts/fetch_45ws_forecasts.py:** plain-requests fetcher, blocked by the WAF challenge on 2026-12-06. The owner deleted it
- **Next Florida launch** as of 2026-12-14: Falcon 9 Amazon Leo (LF-04), NET 2026-12-19 08:53 UTC, status Go. Forecast PDFs should appear from about Dec 14. Then Globalstar and USSF-31 around Dec 31 (placeholder NETs)
- **Timeline slip:** Phase 1 deploy target was Dec 12 and was missed. As of Dec 14 Terraform, Grafana, the PDF import and deploy are still open
- **AWS runs one window only, Dec 17 to Dec 31 2026 (owner decision 2026-12-16, to save money, about $8):** apply on Dec 17 when the owner says go. Around Dec 29 check the Dec 31 NETs (Globalstar, USSF-31): if they are firm, offer to extend a day or two, otherwise shut down on Dec 31: final pg_dump, download it, restore into local Postgres, empty the bucket, terraform destroy. No January redeploy planned, so the Phase 6 full-flow demo runs locally. Report uptime for the window honestly
- **Scope (owner decision 2026-12-16):** collect every US site (LL2_LOCATION_IDS default is all 11 US locations), write a US-wide launch and scrub report, but train and evaluate the model on Florida only (12 and 27) against the 45th WS PoV. Expanding the model to all US sites is a later stretch phase, only after the Florida model is done
- **Training data comes from the Phase 2 LL2 backfill**, not from the live window. The live window proves the deployed pipeline

## Owner to-dos

- Reopen VS Code at C:\Users\devd4\Documents\scrubcast and delete C:\Users\devd4\OneDrive\Documents\scrubcast (OneDrive was locking Gradle build folders), if not done yet
- When a Florida launch is within 5 days, run the browser prompt below (daily, plus launch eve), then `aws login` and `python scripts/import_forecasts.py` from the repo root. Next: L-1 for KF-4 on Dec 18
- Reminders: Dec 29 (check whether the Dec 31 NETs are firm), Dec 31 (AWS shutdown)
- Watch for a reply from 45 WS (email sent 2026-12-16)
- Done: scripts/fetch_45ws_forecasts.py deleted, Terraform cost approved and applied, 45 WS email sent

### Prompt for Claude in the browser (forecast downloads)

```
Go to https://45thweathersquadron.nebula.spaceforce.mil/pages/launchForecastSupport.html

This page lists the current 45th Weather Squadron launch forecasts for Florida launches.
Each one is a PDF with a name like "Falcon 9 CRS-33 L-1 Forecast - 24 Aug Launch.pdf".

Please:
1. Find every launch forecast PDF linked on the page (L-1, L-2, L-3 and so on, plus any
   updated or "weather briefing" versions).
2. Download each one. Keep the original filename, don't rename anything.
3. Skip any file that's already in my Downloads folder with the same name.
4. Open nothing else and don't click links that leave the 45th Weather Squadron site.
5. When you're done, list the PDFs you downloaded and any you skipped, with the launch
   name and forecast type (L-1, L-2...) for each.

If the page layout looks different from what I described, or you can't find any forecast
PDFs, stop and tell me what you see instead of guessing.
```

### Optional email to 45 WS

Address from their Launch Forecast Support page (confirm it on the page first): 45WS.WXR.AirfieldRangeWxOps@us.af.mil

```
Subject: Automated access to public launch forecast PDFs

Hi,

I'm a student building a non-commercial research project that compares launch weather
forecasts with actual scrub outcomes at the Cape. I'd like to archive the public L-1/L-2
launch forecast PDFs from your website as they're posted.

Your site's bot protection blocks automated downloads. Is there a sanctioned way to get
these? For example, an RSS feed, a mailing list, a list of PDF links, or permission for a
low-rate fetcher (a few requests per hour, clearly identified). If not, is there an archive
of past forecasts I could request?

Thanks,
[Your name]
```

## Environment notes

- Repo lives at C:\Users\devd4\Documents\scrubcast. Never put it back under OneDrive: Gradle fails with "Unable to delete directory" there
- Start Docker Desktop before tests or docker compose (Testcontainers needs it)
- Local stack: `docker compose --env-file .env -f infra/docker-compose.yml up -d --wait`
- Run the service locally: in ingestion-service, `set -a && . ../.env && set +a && ./gradlew bootRun` (Git Bash). This makes real LL2 requests
- Tests: `./gradlew test` in each Java service, `.venv/Scripts/python -m pytest` in model-service (venv recreated after the move)
- System Python has no requests or bs4. Use a venv
- Local poller can also run as a container that restarts with Docker Desktop: `scrubcast-local-ingestion` (image scrubcast/ingestion-service:test) on the scrubcast_default network, pointed at LocalStack
- AWS: account owner's IAM user dev-admin, region us-east-1, budget $20/month with alerts. Since 2026-12-20 the CLI uses an access key in profile `scrubcast` (owner decision, `aws login` stopped working): use `AWS_PROFILE=scrubcast`, delete the key at shutdown. Prod box is reached only through SSM Session Manager
