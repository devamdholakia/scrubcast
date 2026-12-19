# Data report

Written by `python -m dataset.report` in model-service. Don't edit by hand. Covers 688 US launches from 2022-01-06 to 2026-12-19, from Launch Library 2. Definitions and known gaps are in [DATA_MODEL.md](DATA_MODEL.md).

## Florida

| Florida dataset | Value |
| --- | --- |
| Rows (one per attempt or slip) | 543 |
| Usable rows (label 0 or 1) | 459 |
| Launch site weather scrubs | 27 (5.9%) |
| Usable rows with an official forecast | 349 (76.0%) |
| Weather scrubs with an official forecast | 20 of 27 |
| Usable rows with same day model weather | 458 (99.8%) |
| Usable rows with day ahead model weather | 300 (65.4%) |
| Weather scrubs with day ahead model weather | 16 of 27 |

### Outcomes

| Outcome | Reason | Rows | Label |
| --- | --- | --- | --- |
| flown | flown | 395 | 0 |
| scrub | ascent_weather | 2 | 0 |
| scrub | launch_weather | 27 | 1 |
| scrub | other | 29 | 0 |
| scrub | recovery_weather | 6 | 0 |
| scrub | unknown | 20 | not used |
| slip | ascent_weather | 3 | not used |
| slip | launch_weather | 15 | not used |
| slip | other | 7 | not used |
| slip | recovery_weather | 6 | not used |
| slip | unknown | 33 | not used |

### By year

| Year | Usable rows | Weather scrubs | With official forecast |
| --- | --- | --- | --- |
| 2022 | 70 | 6 | 62 |
| 2023 | 83 | 5 | 71 |
| 2024 | 112 | 6 | 70 |
| 2025 | 126 | 6 | 83 |
| 2026 | 68 | 4 | 63 |

## All US sites

Launches count every liftoff, failures included. A scrub is an attempt called off on the day, a slip is a delay of a day or so. The last two columns cover scrubs and slips together. Reasons come from LL2 editor comments, and only the Florida scrubs were checked against other sources. Comments may be thinner at other sites, so don't read these as exact scrub rates.

| Site | Launches | Scrubs | Slips | Launch weather | No reason given |
| --- | --- | --- | --- | --- | --- |
| Cape Canaveral SFS, FL, USA | 306 | 64 | 39 | 34 | 34 |
| Vandenberg SFB, CA, USA | 240 | 50 | 22 | 13 | 51 |
| Kennedy Space Center, FL, USA | 89 | 20 | 25 | 8 | 19 |
| Corn Ranch, Van Horn, TX, USA | 19 | 11 | 1 | 4 | 4 |
| Wallops Flight Facility, Virginia, USA | 17 | 6 | 4 | 4 | 5 |
| SpaceX Starbase, TX, USA | 15 | 6 | 0 | 1 | 3 |
| Pacific Spaceport Complex, Alaska, USA | 2 | 5 | 1 | 2 | 4 |

| Rocket | Launches | Scrubs | Slips | Launch weather | No reason given |
| --- | --- | --- | --- | --- | --- |
| Falcon 9 | 580 | 101 | 71 | 44 | 91 |
| New Shepard | 19 | 11 | 1 | 4 | 4 |
| Starship | 15 | 6 | 0 | 1 | 3 |
| Electron | 14 | 5 | 4 | 4 | 4 |
| Atlas V 551 | 11 | 5 | 2 | 3 | 0 |
| Falcon Heavy | 11 | 4 | 6 | 3 | 5 |
| Firefly Alpha | 6 | 10 | 4 | 4 | 6 |
| Antares 230+ | 3 | 1 | 0 | 0 | 1 |
| Astra Rocket 3 | 3 | 3 | 0 | 1 | 0 |
| Delta IV Heavy | 3 | 2 | 0 | 0 | 0 |
| New Glenn | 3 | 2 | 2 | 0 | 0 |
| Atlas V 541 | 2 | 1 | 0 | 1 | 0 |
| Atlas V N22 | 2 | 3 | 1 | 0 | 1 |
| Minotaur IV | 2 | 0 | 0 | 0 | 0 |
| Space Launch System (SLS) | 2 | 2 | 0 | 0 | 0 |
| Vulcan VC2S | 2 | 0 | 0 | 0 | 0 |
| Vulcan VC4S | 2 | 0 | 0 | 0 | 0 |
| Atlas V 401 | 1 | 0 | 0 | 0 | 0 |
| Atlas V 421 | 1 | 0 | 0 | 0 | 0 |
| Atlas V 501 | 1 | 0 | 0 | 0 | 0 |
| Atlas V 511 | 1 | 0 | 0 | 0 | 0 |
| Atlas V 531 | 1 | 0 | 0 | 0 | 0 |
| RS1 | 1 | 4 | 1 | 1 | 4 |
| Terran 1 | 1 | 2 | 0 | 0 | 1 |
| Vulcan VC6L | 1 | 0 | 0 | 0 | 0 |
