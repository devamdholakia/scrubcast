"""Attempt rows to model inputs"""

import math
from pathlib import Path

import numpy as np
import pyarrow.parquet as pq

DATASET = Path(__file__).resolve().parents[2] / "data" / "florida_attempts.parquet"
SAME_DAY = "same_day"
DAY_AHEAD = "day_ahead"
# All three exist in both kinds of forecast and in the live weather poller
WEATHER = ["wind_gusts_10m", "cape", "cloud_cover"]


def pov_logit(pov_pct):
    """Log odds of the official PoV, so a plain copy of it is slope 1 and intercept 0"""
    p = min(max(pov_pct / 100, 0.01), 0.99)
    return math.log(p / (1 - p))


def load_rows(path=DATASET):
    """Attempts with a label, oldest first"""
    rows = [r for r in pq.read_table(path).to_pylist() if r["weather_scrub"] is not None]
    return sorted(rows, key=lambda r: r["at"])


def has(row, pov=True, kind=None):
    return (not pov or row["pov_pct"] is not None) and (kind is None or row[f"{kind}_cape"] is not None)


def matrix(rows, pov=True, kind=None):
    """One line per row: PoV log odds, then gusts in mph, CAPE in J/kg and cloud cover in percent"""
    return np.array([
        ([pov_logit(r["pov_pct"])] if pov else []) + ([r[f"{kind}_{f}"] for f in WEATHER] if kind else [])
        for r in rows], dtype=float)


def labels(rows):
    return np.array([r["weather_scrub"] for r in rows])
