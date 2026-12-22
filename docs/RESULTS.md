# Results

Every number here comes from a real run and says when and how it was measured. Nothing is estimated. A number that has not been measured yet says so.

## Resume metrics

Last measured 2026-12-19 17:25 UTC on the AWS box (i-0084a16a2575e9e28), about 44 hours after the first AWS poll. They get remeasured at the end of the AWS window (2026-12-31).

| Metric | Value | How it was measured |
|---|---|---|
| Florida dataset | 459 usable attempts from 2022 to 2026, 27 weather scrubs (5.9%), 349 with an official forecast | `python -m dataset.report`, see [DATA_REPORT.md](DATA_REPORT.md). Built from the Launch Library 2 history with reviewed scrub reasons. The US-wide part covers 688 launches at 7 sites |
| Launches tracked | 16 (3 at Florida pads, 13 at other US sites) | `SELECT count(*) FROM launch` on the box. Every US launch with a NET within 30 days, polled from LL2 since 2026-12-17 21:02 UTC. Tracked means seen by the poller, not flown |
| Launch snapshots | 27 | `SELECT count(*) FROM launch_snapshot`. A snapshot is only written when something about a launch changes |
| Forecast PDFs archived | 2 | `SELECT count(*) FROM weather_forecast` on the box. Falcon 9 KF-4 L-2 and L-1, downloaded by hand and imported with `scripts/import_forecasts.py` |
| Ingestion uptime | 99.9% (5245 of 5250 checks) | Prometheus recording rule `scrubcast:ll2_fresh`, one check every 30 s from 2026-12-17 21:40:19 to 2026-12-19 17:25 UTC (43.7 h). A check passes when the last LL2 success is within the expected poll interval plus 5 min. Missing checks count as down. The first 38 minutes on AWS (21:02 to 21:40) were before Prometheus ran and are not counted |
| Parse success rate | 2 of 2 OK | `SELECT parse_status, count(*) FROM weather_forecast GROUP BY parse_status` on the box. Two PDFs for the same launch are far too few to call this a rate |
| Scrubs detected | 0 real, 1 false | `SELECT * FROM scrub_event`. The one row was a false positive: KF-4 slipped inside its window on 2026-12-19 and launched the same morning. The rule now checks the window end |
| Weather rows stored | 1968 | `SELECT count(*) FROM weather_obs`: 48 forecast hours for the Cape per hourly Open-Meteo poll |
| Brier score vs 45th WS PoV | 0.042 vs 0.082 (lower is better) | Measured 2026-12-19 with `python -m training.evaluate`: 212 Florida attempts from 2024 to 2026, 11 weather scrubs, each quarter predicted from older launches only. The model recalibrates the official PoV, it does not replace it. See Weather scrub model below |
| Ungrounded number rate before/after grounding check | 3.6% of first drafts (2 of 55), 0% of final answers | Eval run 2026-12-22 15:09 UTC, `python evals/run.py`, Claude Haiku 5.5, 55 questions on the frozen Dec 18 snapshot. An answer counts when the grounding check finds a number no tool returned. The check compares digits only, so a wrong number that matches one in a tool result passes. See Agent evals below |
| Eval tool-selection accuracy | 100% (53 of 53), 94.3% (50 of 53) in the first run | Same run. A question passes when every tool it needs was called. 2 of the 55 questions need no tool. See Agent evals below |
| Alert latency | Not measured yet | Phase 6 |

### Queries to remeasure

Uptime over a range of R seconds, run against Prometheus on the box (`curl localhost:9090/api/v1/query`):

```
sum_over_time(scrubcast:ll2_fresh[Rs]) / (R / 30)
```

Parse success rate:

```sql
SELECT parse_status, count(*) FROM weather_forecast GROUP BY parse_status;
```

## Weather scrub model

Measured 2026-12-19 on the dataset in [DATA_REPORT.md](DATA_REPORT.md), from `model-service`:

```sh
python -m training.evaluate
python -m training.train
python -m training.plots
```

**Short version:** the official Probability of Violation (PoV) ranks launches well but runs far too high when read as the chance of a weather scrub. Recalibrating it on past launches cuts the Brier score from 0.082 to 0.042. Adding our own weather inputs did not help once they were as old as the official forecast, so the served model does not use them.

This is not a claim of better weather forecasting. The model's only input is the official forecast, and PoV was not built to be a scrub chance: it is the chance of breaking a launch weather rule, and a launch can wait inside its window for the weather to clear.

### How it was tested

- 212 Florida attempts from 2024-01-30 to 2026-12-04 that have an official forecast and both kinds of model weather. 11 were weather scrubs
- Each quarter is predicted by a model fit only on attempts from before that quarter
- Intervals are 95%, from 10,000 resamples of whole launches
- Inputs, settings and the rule for keeping weather were fixed before any score was seen. The weather inputs were picked after looking at medians over the whole dataset, test years included, which slightly favors the weather models
- The official PoV comes from Launch Library 2 comments, see the gaps in [DATA_MODEL.md](DATA_MODEL.md)

| Model | Brier | Log loss | AUC | Brier difference from the official PoV (95%) |
|---|---|---|---|---|
| Official PoV as is | 0.082 | 0.281 | 0.91 | |
| Always the past scrub rate | 0.050 | 0.207 | 0.41 | -0.033 (-0.060 to -0.004) |
| **Official PoV, recalibrated (served)** | **0.042** | **0.148** | **0.90** | **-0.040 (-0.063 to -0.017)** |
| Official PoV + weather, scored on day ahead forecasts | 0.043 | 0.151 | 0.90 | -0.039 (-0.057 to -0.020) |
| Official PoV + same day weather | 0.035 | 0.117 | 0.96 | -0.047 (-0.066 to -0.028) |
| Official PoV + same day weather, sigmoid calibration | 0.039 | 0.130 | 0.95 | -0.043 (-0.065 to -0.022) |
| Same day weather only | 0.039 | 0.133 | 0.94 | -0.043 (-0.065 to -0.022) |

![Brier score per model](images/brier.png)

### What it says

- **Recalibration is the gain.** It also beats always guessing the past scrub rate by 0.008 (0.000 to 0.018), so the official forecast carries real information
- **Weather has not earned a place.** With same day weather the score is 0.007 better than recalibration alone, but the interval runs from 0.018 better to 0.005 worse, and that weather is newer than the official forecast. With day ahead weather it is 0.002 worse. That test is a little hard on it, because the model was trained on same day weather
- **Boosted trees were not tried.** There are 20 weather scrubs with a forecast, too few for XGBoost
- **PDF only inputs were not used.** Concern flags, cloud tops and liftoff winds exist for two PDFs

![Forecast chance against outcome](images/calibration.png)

| Official PoV | Attempts | Weather scrubs | Average official PoV | Average recalibrated chance |
|---|---|---|---|---|
| 0 to 10% | 100 | 0 | 6.7% | 0.7% |
| Over 10 to 30% | 62 | 1 | 20.4% | 2.9% |
| Over 30 to 50% | 26 | 5 | 41.3% | 8.0% |
| Over 50% | 24 | 5 | 66.9% | 23.4% |

The recalibrated chance looks low in the 30 to 50% band (8% against 5 of 26 scrubbed).

### Limits

- 11 scrubs in the test is very few. One more or one fewer would move these numbers
- Scrubs with an unknown reason are left out. Counting every one of them as weather, the worst case, gives 222 attempts and 21 scrubs: 0.106 for the official PoV and 0.078 recalibrated, a difference of -0.027 (-0.049 to -0.006)
- The served model is refit on all 349 attempts with a forecast (20 weather scrubs), so it is not the exact model scored above
- The backup day number covers weather only and treats both days as independent. Bad weather often lasts, so it is likely too hopeful

### Scrubs for other reasons

Share of attempts scrubbed for something other than weather or booster recovery (technical, range and similar), since 2022. Attempts whose reason is unknown are not counted.

| Rocket family | Attempts | Scrubs | Rate |
|---|---|---|---|
| Falcon 9 | 395 | 14 | 3.5% |
| Atlas V | 27 | 6 | 22.2% |
| Falcon Heavy | 13 | 0 | 0% |
| All Florida rockets | 459 | 29 | 6.3% |

## Agent evals

Measured 2026-12-22 with `python evals/run.py`: 55 questions from [evals/questions.yaml](../evals/questions.yaml), asked one at a time over `/chat` with Claude Haiku 5.5, against the AWS archive cut back to 2026-12-18 20:00 UTC (the evening before the Amazon Leo LF-04 launch). The answer cache was off. Full answers are in `evals/results/`.

| Metric | Run 1 (14:59 UTC) | Run 2 (15:09 UTC) |
|---|---|---|
| Tool selection | 94.3% (50 of 53) | 100% (53 of 53) |
| Factual accuracy, 43 factual, comparison and reasoning questions | 97.7% (42 of 43) | 100% (43 of 43) |
| Refusal correctness, 12 trick questions | 75.0% (9 of 12) | 91.7% (11 of 12) |
| Answers with an ungrounded number, first draft | 14.5% (8 of 55) | 3.6% (2 of 55) |
| Answers with an ungrounded number, final answer | 9.1% (5 of 55) | 0% (0 of 55) |
| Latency p50 / p95 | 6.88 s / 11.32 s | 5.72 s / 8.59 s |
| Cost per answer | $0.00109 | $0.00099 |
| Cost of the run | $0.060 | $0.055 |

Changes between the runs, all found by reading the run 1 answers:

- **The grounding check flagged rocket names.** 6 of the 8 flagged first drafts and all 5 flagged final answers were flagged only for the 9 in "Falcon 9". Read by hand, run 1 had 2 real ungrounded drafts (a counted "1" and "1969" from memory) and 0 real ones after the check. The check now skips "Falcon 9" and "Block 5"
- **The history tool could not find a launch by name**, so "What was the official chance for Cygnus NG-25?" failed. It now takes words from the mission name
- **One grading pattern was too strict.** A correct Globalstar answer ("has not yet published an official violation chance") was marked wrong. The pattern was widened

Limits:

- One run per version. LLM answers vary between runs: two questions that failed in run 1 ("Did LF-04 go up?" and the wind in km/h) passed in run 2 without a change aimed at them
- The one run 2 trick failure (Starship Flight 16) is also a grading pattern miss: the answer correctly said no forecast was published. The pattern was widened after the run, so the 91.7% stands as measured
- Facts are checked with regular expressions written by the same person who wrote the agent. Read the failures in the report before trusting a rate
- The questions only cover the frozen snapshot, which has 2 forecast PDFs for one launch

