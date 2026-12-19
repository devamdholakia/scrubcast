from datetime import datetime, timedelta, timezone

import pyarrow.parquet as pq
import pytest

from dataset import report, weather
from dataset.export import build, label, write


def launch(launch_id, net, *updates, location=12):
    return {
        "id": launch_id, "name": f"Falcon 9 | {launch_id}", "net": net,
        "pad": {"name": "SLC-40", "location": {"id": location, "name": "Cape" if location == 12 else "Vandenberg"}},
        "launch_service_provider": {"name": "SpaceX"},
        "rocket": {"configuration": {"name": "Falcon 9"}},
        "updates": [{"created_on": at, "comment": comment} for at, comment in updates],
    }


LAUNCHES = [
    launch("a", "2026-05-15T22:05:00Z",
           ("2026-05-12T14:00:00Z", "Weather is 40% GO."),
           ("2026-05-13T22:00:00Z", "Scrub due to launch site weather."),
           ("2026-05-15T10:05:00Z", "Weather is 90% GO.")),
    launch("b", "2026-06-02T10:00:00Z", ("2026-06-01T10:00:00Z", "Scrubbed for the day.")),
    launch("c", "2026-06-05T10:00:00Z", ("2026-06-03T10:00:00Z", "24 hours slip due to weather")),
    launch("d", "2026-06-06T10:00:00Z", location=11),
]


def every_hour(value):
    start = datetime(2026, 5, 1, tzinfo=timezone.utc)
    return {kind: {start + timedelta(hours=h): dict.fromkeys(source[1], value) for h in range(24 * 60)}
            for kind, source in weather.SOURCES.items()}


@pytest.mark.parametrize("kind, reason, expected", [
    ("scrub", "launch_weather", 1),
    ("scrub", "recovery_weather", 0),
    ("scrub", "other", 0),
    ("flown", "flown", 0),
    ("scrub", "unknown", None),
    ("slip", "launch_weather", None),
])
def test_label(kind, reason, expected):
    assert label({"kind": kind, "reason": reason}) == expected


def test_one_row_per_florida_attempt():
    rows = build(LAUNCHES, every_hour(3.0), {})
    assert [(r["launch_id"], r["kind"], r["weather_scrub"]) for r in rows] == [
        ("a", "scrub", 1), ("a", "flown", 0), ("b", "scrub", None), ("b", "flown", 0),
        ("c", "slip", None), ("c", "flown", 0)]
    scrub, flown = rows[:2]
    assert (scrub["pov_pct"], scrub["pov_age_hours"]) == (60, 32)
    assert (flown["pov_pct"], flown["pov_age_hours"]) == (10, 12)
    assert (flown["hour_local"], flown["month"]) == (18, 5)
    assert flown["day_ahead_cape"] == 3.0
    # No attempt hour, so no weather
    assert "same_day_cape" not in rows[4]


def test_parquet_round_trip(tmp_path):
    path = tmp_path / "out.parquet"
    write(build(LAUNCHES, every_hour(3.0), {}), path)
    table = pq.read_table(path).to_pylist()
    assert len(table) == 6
    assert table[0]["weather_scrub"] == 1
    assert table[2]["weather_scrub"] is None
    assert table[4]["same_day_cape"] is None


def test_report_counts():
    text = report.render(LAUNCHES, build(LAUNCHES, every_hour(3.0), {}), {})
    assert "| Usable rows (label 0 or 1) | 4 |" in text
    assert "| Launch site weather scrubs | 1 (25.0%) |" in text
    assert "| Vandenberg | 1 | 0 | 0 |" in text
