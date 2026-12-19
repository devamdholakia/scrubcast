import pytest

from dataset.attempts import extract, go_percent, load_reviewed, stop_kind, stop_reason


def launch(*updates, net="2026-05-15T22:05:00Z"):
    return {
        "id": "x", "name": "Falcon 9 | Test", "net": net,
        "pad": {"name": "SLC-40", "location": {"id": 12, "name": "Cape Canaveral SFS, FL, USA"}},
        "launch_service_provider": {"name": "SpaceX"},
        "rocket": {"configuration": {"name": "Falcon 9"}},
        "updates": [{"created_on": at, "comment": comment} for at, comment in updates],
    }


# All real LL2 comments
@pytest.mark.parametrize("comment, reason", [
    ("Scrub due to launch site weather.", "launch_weather"),
    ("Scrubbed due to upper level winds, next possible attempt tomorrow.", "ascent_weather"),
    ("24 hours slip due to weather.", "launch_weather"),
    ("Delayed to NET May 27 due to weather.", "launch_weather"),
    ("Scrubbed due to recovery weather conditions", "recovery_weather"),
    ("24 hours delay due to high winds for booster recovery.", "recovery_weather"),
    ("Scrubbed due to ascent corridor high winds.", "ascent_weather"),
    ("Scrubbed for the day due to ordnance circuit issue.", "other"),
    ("Delayed by a day due to Hurricane Ian", "other"),
    ("Scrubbed for the day.", "unknown"),
    ("Abort at T-45 seconds. Reverting to TBD March pending a new launch window.", "unknown"),
    ("Weather is 55% GO.", None),
    ("Now targeting Dec 19 at 10:52 UTC", None),
    ("Delayed due to solar storm, new launch date TBD.", None),
])
def test_reason_from_comment(comment, reason):
    assert stop_reason(comment) == reason


@pytest.mark.parametrize("comment, pct", [
    ("Weather is 55% GO.", 55),
    ("Updated launch weather, 60% GO.", 60),
    ("Weather 90%", 90),
    ("Weather is 50% favorable for launch.", 50),
    ("Weather is >95% Go.", 95),
    ("Launch success.", None),
])
def test_forecast_from_comment(comment, pct):
    assert go_percent(comment) == pct


def test_slips_and_other_launches_scrubs_are_not_scrubs():
    assert stop_kind("Scrubbed for the day.") == "scrub"
    assert stop_kind("Delayed by a day") == "slip"
    assert stop_kind("Delayed by a day following the Starlink 6-25 scrub") == "slip"


def test_each_attempt_gets_only_its_own_earlier_forecast():
    stopped, flown = extract(launch(
        ("2026-05-12T14:00:00Z", "Weather is 35% GO."),
        ("2026-05-13T22:55:00Z", "Scrub due to launch site weather."),
        ("2026-05-14T15:00:00Z", "Weather is 95% GO."),
        ("2026-05-15T23:00:00Z", "Weather was 10% GO."),
    ))

    assert (stopped.reason, stopped.go_pct) == ("launch_weather", 35)
    assert (flown.reason, flown.go_pct) == ("flown", 95)


def test_later_comment_about_the_same_scrub_adds_the_reason():
    attempts = extract(launch(
        ("2026-05-13T22:00:00Z", "Scrubbed for the day."),
        ("2026-05-13T23:00:00Z", "Scrubbed for the day due to high surface winds."),
    ))

    assert [a.reason for a in attempts] == ["launch_weather", "flown"]


def test_old_forecast_is_not_used():
    (flown,) = extract(launch(("2026-05-01T00:00:00Z", "Weather 90%")))
    assert flown.go_pct is None


def test_reviewed_reason_replaces_unknown():
    reviewed = {("x", "2026-05-13T22:00:00Z"): {"reason": "launch_weather", "source": "https://example.com"}}
    stopped = extract(launch(("2026-05-13T22:00:00Z", "Scrubbed for the day.")), reviewed)[0]

    assert (stopped.reason, stopped.reason_source) == ("launch_weather", "https://example.com")


def test_review_file_needs_a_source(tmp_path):
    path = tmp_path / "r.csv"
    path.write_text("launch_id,stopped_at,reason,source\nx,2026-05-13T22:00:00Z,launch_weather,\n")
    with pytest.raises(ValueError):
        load_reviewed(path)


def test_committed_review_file_is_valid():
    assert load_reviewed()


def test_slip_that_still_flew_the_same_day_is_not_a_stop():
    # Starlink 4-26, moved to 02:14 and launched then
    attempts = extract(launch(
        ("2022-08-09T22:30:00Z", "Delayed to 02:14 UTC due to upper level winds."), net="2022-08-10T02:14:00Z"))

    assert [a.reason for a in attempts] == ["flown"]


def test_standing_down_weeks_ahead_is_not_a_scrub():
    assert stop_kind("Standing down from the July CFT launch opportunity due to the discovery of new issues") == "slip"
    assert stop_kind("NET August 30 due to unfavorable weather at Dragon abort/nominal landing sites.") == "slip"
    assert stop_kind("Standing down from today's attempt due to weather") == "scrub"
