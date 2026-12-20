# Data model

Two parts: the live Postgres database that the ingestion service fills, and the training dataset built from past launches. Current dataset counts are in [DATA_REPORT.md](DATA_REPORT.md).

## Live database

Exact columns are in the Flyway migrations under `ingestion-service/src/main/resources/db/migration`.

| Table | One row per |
|---|---|
| `launch` | Launch, as LL2 last described it |
| `launch_snapshot` | Change to a launch, with the raw LL2 JSON. Never updated |
| `weather_forecast` | Archived 45th Weather Squadron PDF, with the parsed fields. The PDF is in S3 under its sha256 |
| `scrub_event` | Scrub found by comparing snapshots. Can be rebuilt any time |
| `weather_obs` | Poll and forecast hour from Open-Meteo |
| `shedlock` | Scheduled job lock |
| `launch_attempt` | Past Florida attempt from the dataset below, loaded with `python -m dataset.load` |
| `forecast_insight` | Forecast discussion the LLM has read, as JSON |
| `llm_call` | LLM call with tokens, cost and latency. Also the response cache |
| `doc_chunk` | Searchable passage with its embedding |

## Rebuilding the dataset

From `model-service`, with the dev requirements installed:

```sh
python -m dataset.backfill   # past US launches from Launch Library 2, rerun until it says complete
python -m dataset.weather    # hourly Cape weather from Open-Meteo
python -m dataset.report     # writes data/florida_attempts.parquet and docs/DATA_REPORT.md
python -m dataset.load       # copies the attempts into Postgres for the agent
```

Downloads go to `data/`, which is not in git.

## Florida dataset

`data/florida_attempts.parquet` has one row per launch attempt or delay at Cape Canaveral and Kennedy Space Center, for launches that flew since 2022-01-01.

| Column | Meaning |
|---|---|
| `launch_id`, `name`, `site`, `pad`, `provider`, `rocket` | From Launch Library 2 (LL2) |
| `at` | Liftoff time in UTC for a flown attempt. For a stopped one, when the LL2 comment about it was posted |
| `kind` | `flown`, `scrub` (attempt called off) or `slip` (a delay of a day or so, often decided ahead of time) |
| `reason` | `flown`, `launch_weather`, `recovery_weather`, `ascent_weather`, `other` or `unknown` |
| `reason_source` | `ll2_status`, `ll2_comment`, or the link in `model-service/dataset/scrub_reasons.csv` |
| `comment` | The LL2 comment text. Not a feature, it gives away the answer |
| `weather_scrub` | The label, see below |
| `pov_pct` | 100 minus the last "Weather is N% GO" comment posted before the attempt and no more than 4 days old |
| `pov_age_hours` | Hours between that comment and `at` |
| `hour_local`, `month` | Of `at`, in Cape local time |
| `same_day_*` | Open-Meteo's newest forecast for each hour, usually a few hours old |
| `day_ahead_*` | What Open-Meteo's model said 24 hours earlier, from 2024-01-19 |

Weather fields are the highest value from the hour before `at` to the hour after. Wind is in mph, precipitation in mm, cloud cover in percent, CAPE in J/kg.

## Label

- **1:** the attempt was scrubbed for weather at the launch site
- **0:** it flew, or was scrubbed for something else, including booster recovery weather and winds along the ascent path
- **Empty, not used for training:** scrubs with an unknown reason, and every slip. A slip has no known attempt hour, so there is no weather to match it with

Recovery weather is left out because the 45th Weather Squadron's Probability of Violation (PoV) leaves it out. Upper level winds count as ascent weather.

## Known gaps

- **Few positives.** There are only a few dozen weather scrubs, so expect wide error bars
- **LL2 misses some scrubs.** Nusantara Lima was also scrubbed on September 9 and 10, 2025, and LL2 has only the first attempt
- **Unknown reasons are not random.** Some are probably weather, so the true weather scrub rate may be higher than the report says
- **Three reviewed reasons are judgment calls,** marked `likely` in `scrub_reasons.csv`
- **Stop times are approximate.** `at` for a scrub is when someone posted about it, not the planned liftoff. This is why weather covers three hours
- **`pov_pct` is the official number as relayed by LL2 editors.** It was checked against the 45th Weather Squadron PDF for one launch only (KF-4)
- **`same_day_*` is fresher than the official forecast.** A model using it has newer information than `pov_pct`, so a comparison has to say so. `day_ahead_*` is closer to fair but covers fewer rows
- **One weather point for every pad.** All pads use 28.5, -80.6, the same as the live poller
- **Launches that never flew are missing,** because the backfill reads past launches only
