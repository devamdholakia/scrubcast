"""Hourly Cape weather since 2022 from Open-Meteo, saved one year at a time

    python -m dataset.weather

same_day is the newest forecast for each hour, usually a few hours old. day_ahead is what the
model said 24 hours earlier, which is fairer next to an L-1 forecast but starts in 2024
"""

import json
import urllib.parse
import urllib.request
from concurrent.futures import ThreadPoolExecutor
from datetime import datetime, timedelta, timezone
from pathlib import Path

FOLDER = Path(__file__).resolve().parents[2] / "data" / "raw" / "open-meteo"
# Same point as the live WeatherPoller
POINT = {"latitude": 28.5, "longitude": -80.6}
FIELDS = ["cloud_cover", "cloud_cover_low", "cloud_cover_mid", "cloud_cover_high",
          "precipitation", "cape", "wind_speed_10m", "wind_gusts_10m"]
SAME_DAY = "same_day"
DAY_AHEAD = "day_ahead"
# Cloud layers aren't kept for older runs
SOURCES = {
    SAME_DAY: ("https://historical-forecast-api.open-meteo.com/v1/forecast", FIELDS, "", 2022),
    DAY_AHEAD: ("https://previous-runs-api.open-meteo.com/v1/forecast",
                ["cloud_cover", "precipitation", "cape", "wind_speed_10m", "wind_gusts_10m"], "_previous_day1", 2024),
}


def get_json(url, params):
    with urllib.request.urlopen(f"{url}?{urllib.parse.urlencode(params)}", timeout=110) as response:
        return json.load(response)


def fetch_year(kind, year, today, folder=FOLDER, get=get_json):
    url, fields, suffix, _ = SOURCES[kind]
    target = Path(folder) / f"{kind}-{year}.json"
    # A finished year never changes, the current one is fetched again
    if target.exists() and year < today.year:
        return target
    last = min(datetime(year, 12, 31).date(), today - timedelta(days=1))
    data = get(url, {**POINT, "start_date": f"{year}-01-01", "end_date": last.isoformat(),
                     "hourly": ",".join(f + suffix for f in fields), "wind_speed_unit": "mph", "timezone": "UTC"})
    target.parent.mkdir(parents=True, exist_ok=True)
    partial = target.with_suffix(".tmp")
    partial.write_text(json.dumps(data), encoding="utf-8")
    partial.replace(target)
    return target


def fetch_all(folder=FOLDER, get=get_json, today=None):
    today = today or datetime.now(timezone.utc).date()
    jobs = [(kind, year) for kind, source in SOURCES.items() for year in range(source[3], today.year + 1)]
    with ThreadPoolExecutor(max_workers=3) as pool:
        for path in pool.map(lambda job: fetch_year(*job, today, folder, get), jobs):
            print(f"saved {path.name}")


def load_hours(folder=FOLDER):
    """{kind: {hour: {field: value}}} with hours in UTC"""
    hours = {kind: {} for kind in SOURCES}
    for kind, (_, fields, suffix, _) in SOURCES.items():
        for path in sorted(Path(folder).glob(f"{kind}-*.json")):
            hourly = json.loads(path.read_text(encoding="utf-8"))["hourly"]
            for i, time in enumerate(hourly["time"]):
                hour = datetime.fromisoformat(time).replace(tzinfo=timezone.utc)
                hours[kind][hour] = {f: hourly[f + suffix][i] for f in fields}
    return hours


def around(hours, at):
    """Worst value of each field from the hour before to the hour after, empty when an hour is missing"""
    middle = at.replace(minute=0, second=0, microsecond=0)
    rows = [hours.get(middle + timedelta(hours=h)) for h in (-1, 0, 1)]
    if None in rows or any(value is None for row in rows for value in row.values()):
        return {}
    return {field: max(row[field] for row in rows) for field in rows[0]}


if __name__ == "__main__":
    fetch_all()
