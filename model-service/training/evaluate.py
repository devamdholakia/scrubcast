"""Score the candidates against the official forecast, always on launches newer than the training data

    python -m training.evaluate

Fixed before any score was seen: the inputs, the regularization (scikit-learn default), quarterly
refits from 2024, and the rule for what gets served. Weather is only kept if it still lowers the
Brier score with day ahead forecasts, because same day ones are newer than the official forecast
"""

import json
from dataclasses import dataclass
from datetime import datetime, timezone
from pathlib import Path

import numpy as np
from sklearn.calibration import CalibratedClassifierCV
from sklearn.linear_model import LogisticRegression
from sklearn.metrics import brier_score_loss, log_loss, roc_auc_score
from sklearn.model_selection import TimeSeriesSplit
from sklearn.pipeline import make_pipeline
from sklearn.preprocessing import StandardScaler

from training.features import DAY_AHEAD, SAME_DAY, has, labels, load_rows, matrix

OUT = Path(__file__).resolve().parents[2] / "data" / "evaluation.json"
FIRST_TEST = datetime(2024, 1, 1, tzinfo=timezone.utc)
OFFICIAL = "official"
RECALIBRATED = "recalibrated"
WITH_DAY_AHEAD = "with_day_ahead"
BOOTSTRAPS = 10_000


@dataclass
class Candidate:
    key: str
    name: str
    pov: bool
    train_on: str | None = None
    score_on: str | None = None
    calibrated: bool = False


CANDIDATES = [
    Candidate(RECALIBRATED, "Official PoV, recalibrated", True),
    Candidate("with_same_day", "Official PoV + same day weather", True, SAME_DAY, SAME_DAY),
    Candidate(WITH_DAY_AHEAD, "Official PoV + weather, scored on day ahead forecasts", True, SAME_DAY, DAY_AHEAD),
    Candidate("calibrated", "Official PoV + same day weather, sigmoid calibration", True, SAME_DAY, SAME_DAY, True),
    Candidate("weather_only", "Same day weather only", False, SAME_DAY, SAME_DAY),
]


def new_model(calibrated=False):
    model = make_pipeline(StandardScaler(), LogisticRegression())
    return CalibratedClassifierCV(model, method="sigmoid", cv=TimeSeriesSplit(2)) if calibrated else model


def quarter(at):
    return at.year, (at.month - 1) // 3


def walk_forward(candidate, rows, test):
    """Predict each quarter with a model fit on everything before it"""
    usable = [r for r in rows if has(r, candidate.pov, candidate.train_on)]
    out = []
    for q in sorted({quarter(r["at"]) for r in test}):
        past = [r for r in usable if quarter(r["at"]) < q]
        now = [r for r in test if quarter(r["at"]) == q]
        model = new_model(candidate.calibrated).fit(matrix(past, candidate.pov, candidate.train_on), labels(past))
        out.append(model.predict_proba(matrix(now, candidate.pov, candidate.score_on))[:, 1])
    return np.concatenate(out)


def past_rate(rows, test):
    return np.array([labels([r for r in rows if quarter(r["at"]) < quarter(t["at"])]).mean() for t in test])


def difference(p, reference, y, launches, seed=1):
    """Brier score of p minus the reference with a 95% interval, resampling whole launches"""
    gap = (p - y) ** 2 - (reference - y) ** 2
    _, group = np.unique(launches, return_inverse=True)
    totals, sizes = np.bincount(group, gap), np.bincount(group)
    picks = np.random.default_rng(seed).integers(0, len(totals), (BOOTSTRAPS, len(totals)))
    low, high = np.percentile(totals[picks].sum(1) / sizes[picks].sum(1), [2.5, 97.5])
    return [float(gap.mean()), float(low), float(high)]


def evaluate(rows):
    test = [r for r in rows if r["at"] >= FIRST_TEST and has(r, True, SAME_DAY) and has(r, True, DAY_AHEAD)]
    y = labels(test)
    launches = [r["launch_id"] for r in test]
    predictions = {
        OFFICIAL: ("Official PoV as is", np.array([r["pov_pct"] / 100 for r in test])),
        "past_rate": ("Always the past scrub rate", past_rate(rows, test)),
        **{c.key: (c.name, walk_forward(c, rows, test)) for c in CANDIDATES},
    }
    official, recalibrated = predictions[OFFICIAL][1], predictions[RECALIBRATED][1]
    return {
        "rows": len(test), "scrubs": int(y.sum()), "launches": len(set(launches)),
        "first": test[0]["at"].date().isoformat(), "last": test[-1]["at"].date().isoformat(),
        "labels": y.tolist(),
        "models": {key: {
            "name": name,
            "brier": float(brier_score_loss(y, p)),
            "log_loss": float(log_loss(y, np.clip(p, 0.01, 0.99))),
            "auc": float(roc_auc_score(y, p)),
            "mean": float(p.mean()),
            "vs_official": difference(p, official, y, launches),
            "vs_recalibrated": difference(p, recalibrated, y, launches),
            "predictions": p.tolist(),
        } for key, (name, p) in predictions.items()},
    }


def weather_earned_its_place(result):
    models = result["models"]
    return models[WITH_DAY_AHEAD]["brier"] < models[RECALIBRATED]["brier"]


if __name__ == "__main__":
    result = evaluate(load_rows())
    OUT.write_text(json.dumps(result), encoding="utf-8")
    print(f"{result['rows']} attempts, {result['scrubs']} weather scrubs, {result['first']} to {result['last']}")
    for m in result["models"].values():
        print(f"{m['name']:55} brier {m['brier']:.4f}  log loss {m['log_loss']:.3f}  auc {m['auc']:.2f}  mean {m['mean']:.3f}"
              f"  vs official {m['vs_official'][0]:+.4f} [{m['vs_official'][1]:+.4f}, {m['vs_official'][2]:+.4f}]"
              f"  vs recal {m['vs_recalibrated'][0]:+.4f} [{m['vs_recalibrated'][1]:+.4f}, {m['vs_recalibrated'][2]:+.4f}]")
    print("weather stays in the served model:", weather_earned_its_place(result))
