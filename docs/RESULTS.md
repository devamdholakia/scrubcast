# Results

Every number here comes from a real run and says when and how it was measured. Nothing is estimated. A number that has not been measured yet says so.

## Resume metrics

Last measured 2026-12-18 00:22 UTC on the AWS box (i-0084a16a2575e9e28), about 3.3 hours after the first AWS poll. These are early numbers from a short window. They get remeasured at the end of the AWS window (2026-12-31).

| Metric | Value | How it was measured |
|---|---|---|
| Launches tracked | 14 (3 at Florida pads, 11 at other US sites) | `SELECT count(*) FROM launch` on the box. Every US launch with a NET within 30 days, polled from LL2 since 2026-12-17 21:02 UTC |
| Launch snapshots | 14 | `SELECT count(*) FROM launch_snapshot`. A snapshot is only written when something about a launch changes |
| Forecast PDFs archived | 1 | `SELECT count(*) FROM weather_forecast` on the box, plus the object under `raw/forecasts/` in S3. Falcon 9 KF-4 L-2, downloaded by hand and imported with `scripts/import_forecasts.py` |
| Ingestion uptime | 98.98% (321 of 324 checks) | Prometheus recording rule `scrubcast:ll2_fresh`, one check every 30 s from 2026-12-17 21:40:19 to 2026-12-18 00:22:28 UTC (2.7 h). A check passes when the last LL2 success is within the expected poll interval plus 5 min. Missing checks count as down. The 3 failed checks line up with service restarts during deploys that evening. The first 38 minutes on AWS (21:02 to 21:40) were before Prometheus ran and are not counted |
| Parse success rate | 1 of 1 OK (measured 2026-12-18 00:55 UTC) | `SELECT parse_status, count(*) FROM weather_forecast GROUP BY parse_status` on the box after the parser was deployed. One PDF is far too few to call this a rate, it only shows the production path works end to end. Remeasure when more forecasts are in |
| Scrubs detected | 0 | `SELECT count(*) FROM scrub_event`. No launch had moved yet |
| Weather rows stored | 48 (measured 2026-12-18 00:55 UTC) | `SELECT count(*) FROM weather_obs` after the first Open-Meteo poll on the box: 48 forecast hours for the Cape |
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
