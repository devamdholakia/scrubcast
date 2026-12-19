import json
from datetime import date, datetime, timedelta, timezone

from dataset import weather

TODAY = date(2024, 1, 3)


def fake_get(url, params):
    """Two hours of 1s and 2s for every field asked for"""
    return {"hourly": {"time": [f"{params['start_date']}T00:00", f"{params['start_date']}T01:00"],
                       **{f: [1.0, 2.0] for f in params["hourly"].split(",")}}}


def test_fetches_each_year_once_and_the_current_year_again(tmp_path):
    asked = []

    def get(url, params):
        asked.append((params["start_date"], params["end_date"]))
        return fake_get(url, params)

    weather.fetch_all(tmp_path, get, TODAY)
    assert sorted(asked) == [("2022-01-01", "2022-12-31"), ("2023-01-01", "2023-12-31"),
                             ("2024-01-01", "2024-01-02"), ("2024-01-01", "2024-01-02")]
    asked.clear()
    weather.fetch_all(tmp_path, get, TODAY)
    assert asked == [("2024-01-01", "2024-01-02")] * 2


def test_loads_both_kinds_under_plain_field_names(tmp_path):
    weather.fetch_all(tmp_path, fake_get, TODAY)
    hours = weather.load_hours(tmp_path)
    one = datetime(2024, 1, 1, 1, tzinfo=timezone.utc)
    assert hours["day_ahead"][one]["cape"] == 2.0
    assert hours["same_day"][one]["cloud_cover_mid"] == 2.0


def test_around_takes_the_worst_of_three_hours():
    noon = datetime(2024, 1, 1, 12, tzinfo=timezone.utc)
    hours = {noon + timedelta(hours=h): {"cape": c} for h, c in [(-2, 900.0), (-1, 5.0), (0, 1.0), (1, 7.0), (2, 900.0)]}
    assert weather.around(hours, noon + timedelta(minutes=59)) == {"cape": 7.0}


def test_around_is_empty_when_an_hour_is_missing():
    noon = datetime(2024, 1, 1, 12, tzinfo=timezone.utc)
    hours = {noon + timedelta(hours=h): {"cape": 1.0} for h in (-1, 0)}
    assert weather.around(hours, noon) == {}
    assert weather.around({**hours, noon + timedelta(hours=1): {"cape": None}}, noon) == {}
