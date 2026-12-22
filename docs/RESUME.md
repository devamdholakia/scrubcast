# Resume bullets

Drafts for a resume or LinkedIn. Every number is measured, and the source of each is listed under it. Numbers marked PENDING get filled in after the AWS window ends on Dec 31 2026 or after the first real launch through the full flow.

## Project line

**Scrubcast**: weather scrub forecasts and an AI agent for Florida rocket launches. Java, Spring Boot, Spring AI, Python, FastAPI, Postgres with pgvector, AWS, Terraform, React

## Bullets

- Recalibrated the 45th Weather Squadron's official launch weather forecast into a weather scrub probability with logistic regression, cutting the Brier score from 0.082 to 0.042 on 212 held-out Florida launch attempts (quarterly walk-forward, 2024 to 2026)
  - Source: docs/RESULTS.md, Weather scrub model. 11 weather scrubs in the test
- Built an LLM agent with six tools, retrieval over NASA launch weather rules and an MCP server, plus a grounding check that verifies every number against tool output: 100% tool selection and 0% answers with unsupported numbers (3.6% before the check) on a 55-question eval suite, at $0.001 per answer
  - Source: docs/RESULTS.md, Agent evals, run 2 of 2026-12-22, Claude Haiku 5.5. One run, the questions and grading were written by me
- Ran an event-driven ingestion service on AWS (SQS with dead letter queues, S3, Terraform, SSM-only access) with adaptive polling inside a 15 requests/hour API limit, retries, circuit breakers and a distributed lock, at PENDING uptime over PENDING days
  - Source: docs/RESULTS.md, Resume metrics, Ingestion uptime. 99.9% over the first 43.7 h, remeasured on Dec 31
- Sent Discord alerts PENDING seconds after a new official forecast was parsed, with LLM explanations that are dropped if they add a number not in the data
  - Source: launch_alert table, sent_at minus event_at, after the first real Florida launch
- Built a 2022 to 2026 Florida dataset of 459 launch attempts with reviewed scrub reasons from the Launch Library 2 history, and covered the code with 196 automated tests (Testcontainers, pytest) in GitHub Actions
  - Source: docs/DATA_REPORT.md, test counts on 2026-12-22

## Saying it right

- "Recalibrates the official forecast", never "beats the forecasters". The model's only input is their forecast, and the official number is the chance of breaking a weather rule, not of a scrub
- The test has 11 weather scrubs. If asked, say the gain is clear (95% interval 0.017 to 0.063) but the sample is small
- Adding weather data did not help once it was as old as the official forecast, so the served model leaves it out. This is a good interview story: the rule for keeping weather was fixed before scoring
- The 45th Weather Squadron's site blocks bots, and the project does not get around that. PDFs are downloaded by hand
