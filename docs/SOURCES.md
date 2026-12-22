# Data sources

What was checked against the live source, when, and what it means for the code. Re-verify when a source starts failing.

## Launch Library 2 (The Space Devs)

Verified 2026-12-06 with real requests.

| Item | Finding |
|---|---|
| Base URL | `https://ll.thespacedevs.com/2.3.0/` (current version is 2.3.0) |
| Dev URL | `https://lldev.thespacedevs.com/2.3.0/`. Its data is stale (a launch from Dec 4 still showed "Go" with a Nov 25 `last_updated`), so use it for schema checks only, never for archiving |
| Rate limit | 15 requests per 3600 s per IP on both prod and dev, from `GET /2.3.0/api-throttle/`: `{"your_request_limit":15,"limit_frequency_secs":3600,...}` |
| Auth | None for the free tier. A paid key raises the limit |
| Florida filter | `location__ids=12,27`. Location 12 is "Cape Canaveral SFS, FL, USA", 27 is "Kennedy Space Center, FL, USA" (from `GET /locations/?limit=100`) |
| All US sites | From `GET /locations/?country_code=USA` on 2026-12-16, 11 locations (lifetime launch count): 12 Cape Canaveral (1135), 11 Vandenberg (932), 27 KSC (283), 21 Wallops (87), 29 Corn Ranch TX (38), 143 Starbase (24), 25 Pacific Spaceport Alaska (9), 155 White Sands (5), 31 Spaceport America (4), 1 Barking Sands HI (1), 162 Edwards (0). Set with `LL2_LOCATION_IDS` |
| Time filter | `net__lte=<ISO time>` works (tested on dev) |
| Ordering | `ordering=net` works |
| Caching headers | None. Responses have no `ETag` or `Last-Modified`, so conditional requests are not possible. `HEAD` returns 405 |
| Payload size | `mode=detailed` is about 38 KB per launch (25 launches came to 951 KB). `mode=normal` is much smaller |
| Response shape | `{count, next, previous, results: [...]}` |

### Upcoming endpoint behavior

- `GET /launches/upcoming/` keeps a launch in the list for a while after liftoff. On 2026-12-06 06:38 UTC, NROL-132 (NET 2026-12-05 21:00 UTC) was still listed with status `Success`. So the poller sees final statuses without a second call
- On 2026-12-06 there were 203 upcoming Florida launches, most of them placeholders. The first Florida NET was 2026-12-31 (month precision, status TBD)

### Fields we use (2.3.0)

| Field | Meaning |
|---|---|
| `id` | UUID, stable launch id |
| `name` | `"<rocket> \| <mission>"` |
| `net` | No Earlier Than time, UTC ISO 8601 |
| `net_precision.abbrev` | `MIN`, `HR`, `DAY`, `M` (month), `Q1`..`Q4`, `Y` and others. Only `MIN` and `HR` are useful for scrub detection |
| `window_start`, `window_end` | Launch window, UTC |
| `status.abbrev` | `Go`, `TBD`, `TBC`, `Hold`, `In Flight`, `Success`, `Failure`, `Partial Failure` |
| `failreason` | Free text, usually empty |
| `probability` | Percent chance of good weather, often null. Can be filled from the 45th WS forecast |
| `weather_concerns` | Free text, often null |
| `last_updated` | Last edit time of the record |
| `updates[]` | Detailed mode only. `{id, comment, info_url, created_by, created_on}`. Free-text notes from LL2 editors (sample: "Targeting 4th of December."). The likely best source of scrub causes, to be confirmed once a real scrub is captured |
| `launch_service_provider.name` | Provider |
| `rocket.configuration.name`, `.families[].name` | Rocket and family |
| `pad.id`, `pad.name`, `pad.location.id` | Pad and location |
| `mission.type`, `mission.orbit.abbrev` | Mission type and orbit |

**Not present in 2.3.0:** `holdreason`. The plan's `hold_reason` column is dropped. Scrub causes come from `updates[].comment` and `failreason`.

### What this means for LaunchPoller

- One request per poll covers every Florida launch: `/launches/upcoming/?location__ids=12,27&net__lte=<now+30d>&mode=detailed&ordering=net&limit=50`. Launches more than 30 days out can't scrub soon and are mostly placeholders
- The plan's 1 minute cadence inside T-2h needs 60 requests per hour, four times the free limit. Cadence used: 60 min normally, 10 min inside T-24h, 5 min inside T-2h (12 per hour at most), leaving headroom for retries
- Phase 2 backfill shares the same 15 per hour budget unless a paid key is added

Sample payload (trimmed to 2 launches, from dev): `ingestion-service/src/test/resources/ll2/upcoming-detailed.json`.

## 45th Weather Squadron launch forecasts

Checked 2026-12-06. **Blocked for automated clients.**

- `GET https://45thweathersquadron.nebula.spaceforce.mil/` returns `HTTP 202` with an empty body and `x-amzn-waf-action: challenge`. The site is behind AWS WAF with a JavaScript challenge, which plain HTTP clients can't pass
- Getting through would mean evading bot protection on a government site, so ForecastPdfFetcher is on hold until a sanctioned path is found (see open questions below)

Open questions:
1. Is there an official feed, mailing list or public archive of the forecast PDFs?
2. LL2 `probability` and `weather_concerns` sometimes carry the official forecast numbers. They are archived in every snapshot already, as a partial fallback

## Open-Meteo

Verified 2026-12-06 with a real request.

| Item | Finding |
|---|---|
| Forecast URL | `https://api.open-meteo.com/v1/forecast` |
| Auth | None |
| Cape point | `latitude=28.5&longitude=-80.6` resolves to 28.505, -80.590 |
| Hourly fields | `temperature_2m`, `cloud_cover`, `precipitation_probability`, `cape`, `wind_speed_10m`, `wind_gusts_10m` all returned |
| Units | `wind_speed_unit=mph`, `temperature_unit=fahrenheit`, `timezone=UTC` work |
| Shape | `{hourly_units: {...}, hourly: {time: [...], <field>: [...]}}`, times like `2026-12-06T00:00` in UTC |

Historical APIs for the backfill are under "Open-Meteo history" below.

### US-wide check (2026-12-16)

- Upcoming launches with NET before 2027-02-01 across all 11 US sites: 24 (Vandenberg 9, Cape Canaveral 8, Wallops 4, KSC 2, Starbase 1). Florida alone: 10
- In list mode LL2 omits `pad.location`, use normal or detailed mode to tell sites apart
- `probability` and `weather_concerns` were empty for every one of them, including Amazon Leo LF-04 three days before launch. Corrected 2026-12-19: `probability` is filled in late. LF-04 got 55 on 2026-12-18 (matching the 45% PoV) and 70 in the first snapshot after liftoff. Use only values from snapshots taken before launch, and check coverage over past launches in Phase 2
- Replaying the poller cadence over the next 7 days of real NETs: Florida only needs about 42 LL2 requests a day, all US sites about 106 a day (limit 360). Both stay under the rate limiter's 12 per hour cap

### First real forecast PDF (2026-12-17)

- File: "Falcon 9 KF-4 L-2 Forecast - 19 Dec Launch.pdf", 220 KB, one page, downloaded by hand by the owner
- 45 WS calls the mission "KF-4" while LL2 calls it "Amazon Leo (LF-04)". Names don't match across sources, so match PDFs to launches on rocket plus valid window, not on mission name
- Text extracts cleanly. Fields on the page: Mission, Issued (local and Z), Valid windows for the primary and backup day (local and Z), Forecast Discussion, then for "Launch Day" and "24-Hour Delay": PoV percent, Primary Concerns, Weather/Visibility, Temp/Humidity, Liftoff Winds (200 ft) as direction and mph range, cloud layers (type, coverage, base, tops), Booster Recovery Weather, Solar Activity, and "Next Forecast Will Be Issued"
- Values in this one: primary day PoV 45% (Thick Cloud Layers Rule, Cumulus Cloud Rule), backup day PoV 10% (Cumulus Cloud Rule)

### Scrub detection rule (2026-12-17)

- A scrub is two consecutive snapshots of a launch where the NET moved later by at least 1 hour and past the end of the old launch window, the old NET had precision SEC, MIN or HR, the old status was not Success, Failure or Partial Failure, and the old NET was no more than 24 hours after the poll that saw the move (it can be in the past if the move was noticed late)
- Moves of under an hour, and longer moves that stay inside the old window, are the same attempt running late. Without a window end only the 1 hour limit applies. Moves seen more than 24 hours ahead are reschedules. Both are left out, and the thresholds live in ScrubRule
- Cause: keyword rules over LL2 `updates[].comment` posted from 6 hours before the earlier snapshot to 24 hours after the move (newest first), then `failreason`. Order RECOVERY, WEATHER, RANGE, TECHNICAL, else UNKNOWN. Update ids are part of the snapshot hash, so a comment posted later creates a new snapshot and a rerun upgrades an UNKNOWN cause
- One row per launch and old NET (`scrub_event` unique key), rebuilt over all snapshots on every service start. A rebuild also removes events the current rule no longer finds
- Corrected 2026-12-19 after a false scrub: KF-4 slipped 08:53 -> 08:54 -> 09:19 -> 10:52 -> 11:18 UTC inside its 08:54 to 11:18 window and launched at 11:18. The first version ignored the window and flagged the 09:19 -> 10:52 step
- Still not checked against a real scrub. LL2 editors only wrote "Now targeting Dec 19 at ..." for these slips, with no reason

### Forecast PDF parsing (2026-12-18)

- PDFBox 3.0.7 with `setSortByPosition(true)` keeps each table row on one line. Without it the vertical "Launch Day" and "24-Hour Delay" labels and the cloud table come out in a less useful order
- The text splits on "Probability of Violating Weather Constraints": the part before is the header and discussion, then the launch day section, then the 24-hour delay section. The vertical side labels come out at the very end ("Notes 24-Hour Delay Launch Day"), so the order of the two sections is what tells them apart
- Times: dates are local, and each time is given as local and Z, e.g. `19-Dec-26 / 0349 – 0633L (0849 – 1133Z)`. The Z time is used. When the Z time is earlier than the local time it falls on the next UTC day. The dash is an en dash (U+2013)
- Cloud rows sit inside other lines, e.g. `Temp/Humidity: 61°F / 83% Cumulus Scattered 2,000 12,000 Solar Activity: Low`, so layers are found by the pattern type, coverage, base, tops anywhere in the section
- Not on this form: the plan's `pov_48h` and `upper_wind_shear`. Columns for them were not added
- Status: FAILED without the launch day PoV or valid window, PARTIAL when anything else is missing, OK otherwise

### Open-Meteo recheck (2026-12-18)

- Same request as the poller (`hourly=temperature_2m,cloud_cover,precipitation_probability,cape,wind_speed_10m,wind_gusts_10m&wind_speed_unit=mph&temperature_unit=fahrenheit&timezone=UTC&forecast_days=2`) returned HTTP 200, 2.8 KB, 48 hourly values from the current UTC hour. Saved as `ingestion-service/src/test/resources/open-meteo-forecast.json`

### Past scrubs in LL2 (2026-12-19, Phase 2 investigation)

Checked on the 800 most recent past launches at the two Florida locations (of 1419), from `/launches/previous/?location__ids=12,27&mode=detailed&limit=100`. 100 detailed launches per request works. Counts come from keyword rules plus reading the weather comments, so treat them as close, not exact.

- `updates[]` is the only usable history. LL2 does not keep old NETs. Comments exist for 7 of 31 launches in 2020 and every launch since 2021, none before. Dated weather comments are common from 2022, so the usable range is 2022 onward: 395 launches flown
- Weather stopped about 48 attempts in that range: about 35 launch site weather, 9 booster or capsule recovery weather, 4 ascent corridor weather. Some are the same weather on consecutive days (4 in September 2022)
- About 101 more stopped attempts do not name weather, and about 78 of those give no reason at all ("Scrubbed for the day"). They can't be labeled "not weather" without another source
- Dated forecast comments ("Weather is 55% GO") exist before liftoff for 336 of the 395 flown launches, and in the 4 days before 39 of the 50 weather stops the rules matched (2 of those 50 were false matches). PoV = 100 minus GO. These are timestamped, so they can be used without leaking the outcome
- The launch level `probability` field is set for 383 of 395, but it is the last value, sometimes edited after liftoff (KF-4). Don't use it as a pre-launch feature
- That these percentages are the 45th WS forecast is confirmed for one launch only (KF-4: 55% GO on 2026-12-18, PDF said 45% PoV)
- The 45th WS PoV leaves out booster recovery weather (stated on the PDF), so a recovery weather scrub is not a miss for the official forecast

### Scrub reasons from launch coverage (2026-12-19)

- `model-service/dataset/attempts.py` replaces the rough counts above. It separates a scrub (attempt called off) from a slip (a day or so of delay, often decided days ahead) and drops slips that still flew the same day
- The 45 scrubs with no stated reason are in `model-service/dataset/scrub_reasons.csv`. Each reason was checked against the text of the linked page, not only the search summary. 25 got a reason: 10 launch site weather, 3 recovery weather, 12 other. 20 stay unknown and must not be used as "not weather" (19 since 2022)
- Three are marked `likely` because the page infers the reason or sources disagree: Starlink 10-2 on 2024-06-12, Starlink 6-83 on 2025-05-12 and KF-02 on 2025-08-08
- Known gap: LL2 misses some scrubs. Nusantara Lima was also scrubbed on 2025-09-09 and 2025-09-10 local time per Spaceflight Now, and LL2 has only the first scrub
- Upper level winds count as ascent weather, not launch site weather. They are a limit on the rocket in flight and the two 45th WS PDFs we have don't list them
- `GET /api-throttle/` returns the current LL2 usage and does not count against the limit

### Open-Meteo history (2026-12-19)

Checked with real requests for the Cape point, 2022-01-01 to 2026-12-18. No key needed. Same hourly shape as the live API.

| API | What it returns | Coverage found |
|---|---|---|
| `historical-forecast-api.open-meteo.com/v1/forecast` | The newest forecast for each hour | Cloud mid, precipitation, CAPE and gusts: every hour since 2022. `precipitation_probability` only from 2024-04-25 |
| `previous-runs-api.open-meteo.com/v1/forecast` with `<field>_previous_day1` | The forecast made 24 hours earlier | Total cloud, precipitation, CAPE and gusts from 2024-01-19 12:00 UTC. Low and mid cloud came back empty |
| `archive-api.open-meteo.com/v1/archive` | Reanalysis of what happened | CAPE came back empty, and it is after the fact weather. Not used |

- Five years in one request took 52 s, so `dataset/weather.py` asks for one year at a time, three at once (41 s for all 8 files)
- `precipitation_probability` was left out because it misses more than two of the five years

## LLM and agent libraries (2026-12-19)

| Model | Input | Cached input | Output | Source |
|---|---|---|---|---|
| `claude-haiku-5-5` | $0.10 | $0.01 | $0.50 | platform.claude.com pricing page, prompts up to 100K tokens |
| `gpt-6-luna` | $0.10 | $0.01 | $0.50 | developers.openai.com pricing page |

- Prices are per million tokens. They are the cheapest current model of each provider and cost the same, so price didn't decide it. Haiku is the default because `gpt-6-luna` only takes tools on Chat Completions (what Spring AI uses) with reasoning off
- The Claude API has no free tier, the smallest credit purchase is $5. Claude Max, Ultra and Team plans include some monthly API credits
- Haiku 5.5 rejects `temperature`. Spring AI 2.1 no longer sends it
- Spring AI 2.1.1 needs Spring Boot 4.2, so agent-service runs on 4.2.1 while ingestion-service stays on 3.5
- MCP server: `spring-ai-starter-mcp-server-webmvc` with `protocol: STREAMABLE`, endpoint `/mcp`, no login by default
- Embeddings: `all-MiniLM-L6-v2` through `spring-ai-starter-model-transformers`, 384 dimensions, runs locally. Downloads the model and PyTorch libraries on first use
- Langfuse takes OTLP over HTTP at `/api/public/otel/v1/traces` with `Authorization: Bearer <secret key>` and `langfuse-project-id`. Its self-hosting page asks for 4 cores and 16 GiB

### Launch weather rules

- NASA fact sheet FS-2020-05-568-KSC, Falcon 9 Crew Dragon Launch Weather Criteria: https://www.nasa.gov/wp-content/uploads/2021/07/falcon9_crewdragon_launch_weather_criteria_fact_sheet.pdf (HTTP 200, one page). Rewritten in `agent-service/src/main/resources/knowledge/launch-weather-rules.md`
- A web search also listed older 45th WS forecast PDFs on `www.patrick.spaceforce.mil/Portals/14/`. On 2026-12-22, with the owner's OK, one identified request for its robots.txt got HTTP 403 "Access Denied" from Akamai. Same decision as for the 45th WS site: no automated downloads. The owner downloaded two PDFs by hand (Crew-5 and Artemis I, 2022). Two Starlink ones (6-55, 6-58, May 2024) did not download from the `?ver=` links the search gave. A copy of 45 WS files on afspc.github.io also came up in search. Not used: unclear who runs it, and it would be indirect fetching around the WAF

### Older forecast PDF layout (2022, checked 2026-12-22)

Two PDFs from patrick.spaceforce.mil, read by eye and through PDFBox: Falcon 9 NASA Crew-5 L-1 (Oct 2022) and SLS Artemis I L-1 (Nov 2022). Same one page "Launch Mission Execution Forecast", with these differences from 2026:

- Dates are written `4 Oct 2022`, not `17-Dec-26`
- Only one valid window, no backup window line
- PoV can be a bound, `<10%`. The parser stores 10 and marks the forecast PARTIAL with "PoV exact value", so a bound is never read as a value
- Delay sections can be 24 and 48 hours (Crew-5) or only 72 hours (Artemis I). PDFBox puts the sideways labels at the end of the text (`Notes 48-Hour Delay 24-Hour Delay Launch Day`), so the parser ranks the delay labels by hours to find the 24 hour section. A 72 hour delay is not stored as the next day chance
- Crew-5 has separate `Weather:` and `Visibility:` lines, stored joined as `None / 7 miles`
- SLS liftoff winds are at 132 ft and in knots, stored converted to mph and rounded. SLS has no booster recovery line
- Crew-5 lists Ascent Corridor Weather, Artemis I lists Upper-Level Winds. Neither is stored

