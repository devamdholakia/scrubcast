import pytest
from fastapi.testclient import TestClient

from app.main import app, model

client = TestClient(app)


def predict(**features):
    response = client.post("/predict", json=features)
    assert response.status_code == 200
    return response.json()


def test_higher_pov_means_higher_chance():
    chances = [predict(pov_pct=p)["p_weather_scrub"] for p in (0, 10, 45, 80, 100)]
    assert chances == sorted(chances)
    assert all(0 < c < 1 for c in chances)


def test_names_the_model_and_the_factor():
    body = predict(launch_id="abc", rocket="Falcon 9 Block 5", pov_pct=45)
    assert body["model_version"] == model.version
    assert body["launch_id"] == "abc"
    assert body["factors"][0]["name"] == "official_pov"
    assert body["other_scrub_rate"]["rocket_family"] == "Falcon 9"


def test_backup_day_combines_both_days():
    body = predict(pov_pct=60, backup_pov_pct=20)
    both = body["p_weather_scrub"] * predict(pov_pct=20)["p_weather_scrub"]
    assert body["p_no_weather_scrub_by_backup"] == pytest.approx(1 - both)
    assert predict(pov_pct=60)["p_no_weather_scrub_by_backup"] is None


def test_without_a_forecast_it_says_past_rate():
    body = predict(rocket="Some New Rocket")
    assert body["based_on"] == "past_rate"
    assert body["p_weather_scrub"] == model.data["base_rate"]
    assert body["other_scrub_rate"]["rocket_family"] == "all"


def test_rejects_an_impossible_pov():
    assert client.post("/predict", json={"pov_pct": 140}).status_code == 422


def test_prediction_is_logged_with_its_version(caplog):
    with caplog.at_level("INFO", logger="uvicorn.error"):
        predict(launch_id="abc", pov_pct=45)
    assert f"model={model.version} launch=abc" in caplog.text


def test_model_info():
    body = client.get("/model/info").json()
    assert body["version"] == model.version
    assert body["evaluation"]["recalibrated"]["brier"] > 0
