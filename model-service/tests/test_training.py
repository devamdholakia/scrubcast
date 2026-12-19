from datetime import datetime, timedelta, timezone

import numpy as np
import pytest

from training import evaluate, train
from training.features import pov_logit
from training.plots import wilson


def rows(count=400, seed=0):
    """Made up attempts where the real scrub chance is a third of the PoV"""
    random = np.random.default_rng(seed)
    start = datetime(2022, 1, 1, tzinfo=timezone.utc)
    out = []
    for i in range(count):
        pov = int(random.integers(1, 19)) * 5
        scrub = int(random.random() < pov / 300)
        weather = {f"{kind}_{field}": float(random.random()) for kind in ("same_day", "day_ahead")
                   for field in ("wind_gusts_10m", "cape", "cloud_cover")}
        out.append({"launch_id": str(i), "at": start + timedelta(days=4 * i), "weather_scrub": scrub, "pov_pct": pov,
                    "rocket": "Falcon 9", "reason": "launch_weather" if scrub else "flown", **weather})
    return out


def test_only_older_attempts_train_each_quarter(monkeypatch):
    data = rows()
    test = [r for r in data if r["at"] >= evaluate.FIRST_TEST]
    sizes = []

    class Spy:
        def fit(self, x, y):
            sizes.append(len(x))
            return self

        def predict_proba(self, x):
            return np.zeros((len(x), 2))

    monkeypatch.setattr(evaluate, "new_model", lambda calibrated: Spy())
    evaluate.walk_forward(evaluate.CANDIDATES[0], data, test)
    quarters = sorted({evaluate.quarter(r["at"]) for r in test})
    assert sizes == [sum(evaluate.quarter(r["at"]) < q for r in data) for q in quarters]


def test_recalibration_beats_a_forecast_that_runs_high():
    result = evaluate.evaluate(rows())
    gap, low, high = result["models"]["recalibrated"]["vs_official"]
    assert low < gap < high < 0
    assert result["models"]["official"]["vs_official"] == [0, 0, 0]


def test_saved_model_matches_scikit_learn():
    from app.model import ScrubModel

    data = rows()
    fitted = train.fit(data)
    served = ScrubModel({"version": "test", **fitted})
    direct = evaluate.new_model().fit(train.matrix(data), train.labels(data))
    for pov in (0, 5, 45, 100):
        assert served.weather_scrub(pov) == pytest.approx(direct.predict_proba([[pov_logit(pov)]])[0][1])


def test_other_scrub_rate_skips_rare_rockets():
    data = [{"rocket": "Atlas V 551", "reason": "other"}] + [{"rocket": "Atlas V 541", "reason": "flown"}] * 9 \
        + [{"rocket": "Terran 1", "reason": "other"}]
    rates = train.other_scrub_rates(data)
    assert rates["Atlas V"] == {"attempts": 10, "scrubs": 1, "rate": 0.1}
    assert "Terran 1" not in rates
    assert rates["all"]["scrubs"] == 2


def test_wilson_interval():
    low, high = wilson(1, 10)
    assert (round(low, 3), round(high, 3)) == (0.018, 0.404)
