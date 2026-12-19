"""Build the Florida dataset: one row per launch attempt with weather and the label

    python -m dataset.export
"""

from datetime import datetime
from pathlib import Path
from zoneinfo import ZoneInfo

import pyarrow as pa
import pyarrow.parquet as pq

from dataset import attempts, weather
from dataset.backfill import load_launches

OUT = Path(__file__).resolve().parents[2] / "data" / "florida_attempts.parquet"
FLORIDA = {12, 27}
CAPE_TIME = ZoneInfo("America/New_York")

SCHEMA = pa.schema([
    *[(name, pa.string()) for name in ("launch_id", "name", "site", "pad", "provider", "rocket")],
    ("at", pa.timestamp("s", tz="UTC")),
    ("kind", pa.string()), ("reason", pa.string()), ("reason_source", pa.string()), ("comment", pa.string()),
    ("weather_scrub", pa.int8()),
    ("pov_pct", pa.int16()), ("pov_age_hours", pa.float32()),
    ("hour_local", pa.int8()), ("month", pa.int8()),
    *[(f"{kind}_{field}", pa.float32()) for kind, source in weather.SOURCES.items() for field in source[1]],
])


def label(attempt):
    """1 for a launch site weather scrub, 0 for anything else that ended on the day, None when it can't be used"""
    # A slip was decided ahead of time, so there is no attempt hour to attach weather to
    if attempt["kind"] == attempts.SLIP or attempt["reason"] == attempts.UNKNOWN:
        return None
    return int(attempt["reason"] == attempts.LAUNCH_WEATHER)


def row(attempt, hours):
    at = datetime.fromisoformat(attempt["at"].replace("Z", "+00:00"))
    local = at.astimezone(CAPE_TIME)
    out = {name: attempt[name] for name in ("launch_id", "name", "site", "pad", "provider", "rocket",
                                            "kind", "reason", "reason_source", "comment")}
    out |= {"at": at, "weather_scrub": label(attempt), "hour_local": local.hour, "month": local.month}
    if attempt["go_pct"] is not None:
        posted = datetime.fromisoformat(attempt["go_at"].replace("Z", "+00:00"))
        out |= {"pov_pct": 100 - attempt["go_pct"], "pov_age_hours": (at - posted).total_seconds() / 3600}
    if attempt["kind"] != attempts.SLIP:
        for kind in weather.SOURCES:
            out |= {f"{kind}_{field}": value for field, value in weather.around(hours[kind], at).items()}
    return out


def build(launches, hours, reviewed=None):
    florida = [launch for launch in launches if launch["pad"]["location"]["id"] in FLORIDA]
    rows = [row(attempt, hours) for attempt in attempts.extract_all(florida, reviewed)]
    return sorted(rows, key=lambda r: r["at"])


def write(rows, path=OUT):
    Path(path).parent.mkdir(parents=True, exist_ok=True)
    pq.write_table(pa.Table.from_pylist(rows, schema=SCHEMA), path)


if __name__ == "__main__":
    dataset = build(load_launches(), weather.load_hours())
    write(dataset)
    print(f"wrote {len(dataset)} rows to {OUT}")
