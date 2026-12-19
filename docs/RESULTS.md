# Results

Every number here comes from a real run and says when and how it was measured. Nothing is estimated. A number that has not been measured yet says so.

## Resume metrics

Last measured 2026-12-19 17:25 UTC on the AWS box (i-0084a16a2575e9e28), about 44 hours after the first AWS poll. They get remeasured at the end of the AWS window (2026-12-31).

| Metric | Value | How it was measured |
|---|---|---|
| Launches tracked | 16 (3 at Florida pads, 13 at other US sites) | `SELECT count(*) FROM launch` on the box. Every US launch with a NET within 30 days, polled from LL2 since 2026-12-17 21:02 UTC. Tracked means seen by the poller, not flown |
| Launch snapshots | 27 | `SELECT count(*) FROM launch_snapshot`. A snapshot is only written when something about a launch changes |
| Forecast PDFs archived | 2 | `SELECT count(*) FROM weather_forecast` on the box. Falcon 9 KF-4 L-2 and L-1, downloaded by hand and imported with `scripts/import_forecasts.py` |
| Ingestion uptime | 99.9% (5245 of 5250 checks) | Prometheus recording rule `scrubcast:ll2_fresh`, one check every 30 s from 2026-12-17 21:40:19 to 2026-12-19 17:25 UTC (43.7 h). A check passes when the last LL2 success is within the expected poll interval plus 5 min. Missing checks count as down. The first 38 minutes on AWS (21:02 to 21:40) were before Prometheus ran and are not counted |
| Parse success rate | 2 of 2 OK | `SELECT parse_status, count(*) FROM weather_forecast GROUP BY parse_status` on the box. Two PDFs for the same launch are far too few to call this a rate |
| Scrubs detected | 0 real, 1 false | `SELECT * FROM scrub_event`. The one row was a false positive: KF-4 slipped inside its window on 2026-12-19 and launched the same morning. The rule now checks the window end |
| Weather rows stored | 1968 | `SELECT count(*) FROM weather_obs`: 48 forecast hours for the Cape per hourly Open-Meteo poll |
| Brier score vs 45th WS PoV | Not measured yet | Phase 3 |
| Ungrounded number rate before/after grounding check | Not measured yet | Phase 5 |
| Eval tool-selection accuracy | Not measured yet | Phase 5 |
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
