"""Fit the served model on every usable attempt and save it as plain JSON

    python -m training.train

Run training.evaluate first. Its scores are stored next to the model they belong to
"""

import json
import sys
from collections import defaultdict
from datetime import datetime, timezone
from pathlib import Path

from app.model import family
from training.evaluate import OFFICIAL, OUT as EVALUATION, RECALIBRATED, new_model, weather_earned_its_place
from training.features import has, labels, load_rows, matrix

MODELS = Path(__file__).resolve().parents[1] / "app" / "models"
# Fewer attempts than this say nothing about one rocket
MIN_ATTEMPTS = 10


def other_scrub_rates(rows):
    """Share of attempts scrubbed for neither weather nor recovery, mostly technical and range problems"""
    groups = defaultdict(list)
    for r in rows:
        groups[family(r["rocket"])].append(r["reason"] == "other")
        groups["all"].append(r["reason"] == "other")
    return {name: {"attempts": len(g), "scrubs": sum(g), "rate": sum(g) / len(g)}
            for name, g in sorted(groups.items()) if len(g) >= MIN_ATTEMPTS}


def fit(rows):
    """Logistic regression on the PoV log odds, written back in unscaled units"""
    with_pov = [r for r in rows if has(r)]
    scaler, regression = new_model().fit(matrix(with_pov), labels(with_pov))
    slope = regression.coef_[0][0] / scaler.scale_[0]
    return {
        "slope": float(slope),
        "intercept": float(regression.intercept_[0] - slope * scaler.mean_[0]),
        "base_rate": float(labels(rows).mean()),
        "attempts": len(with_pov),
        "weather_scrubs": int(labels(with_pov).sum()),
        "trained_through": rows[-1]["at"].date().isoformat(),
        "other_scrub_rates": other_scrub_rates(rows),
    }


def scores(result):
    keep = ("name", "brier", "log_loss", "vs_official")
    return {"attempts": result["rows"], "weather_scrubs": result["scrubs"],
            "first": result["first"], "last": result["last"],
            **{key: {k: result["models"][key][k] for k in keep} for key in (OFFICIAL, RECALIBRATED)}}


if __name__ == "__main__":
    evaluation = json.loads(EVALUATION.read_text(encoding="utf-8"))
    if weather_earned_its_place(evaluation):
        sys.exit("Weather passed the test, but the served model only knows the PoV. Extend app/model.py first")
    version = "pov-" + datetime.now(timezone.utc).date().isoformat()
    model = {"version": version, **fit(load_rows()), "evaluation": scores(evaluation)}
    path = MODELS / f"{version}.json"
    path.write_text(json.dumps(model, indent=2) + "\n", encoding="utf-8", newline="\n")
    print(json.dumps(model, indent=2))
