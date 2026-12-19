import logging

from fastapi import FastAPI
from pydantic import BaseModel, Field

from app.model import ScrubModel

log = logging.getLogger("uvicorn.error")
app = FastAPI(title="scrubcast model-service")
model = ScrubModel.latest()


class LaunchFeatures(BaseModel):
    launch_id: str | None = None
    rocket: str | None = None
    # Official Probability of Violation in percent, for launch day and the 24 hour delay
    pov_pct: float | None = Field(default=None, ge=0, le=100)
    backup_pov_pct: float | None = Field(default=None, ge=0, le=100)


@app.get("/health")
def health() -> dict[str, str]:
    return {"status": "UP"}


@app.post("/predict")
def predict(launch: LaunchFeatures) -> dict:
    today = model.weather_scrub(launch.pov_pct)
    by_backup = None
    if launch.pov_pct is not None and launch.backup_pov_pct is not None:
        # Weather only, and treats the two days as independent
        by_backup = 1 - today * model.weather_scrub(launch.backup_pov_pct)
    log.info("prediction model=%s launch=%s pov=%s backup_pov=%s p_weather_scrub=%.4f",
             model.version, launch.launch_id, launch.pov_pct, launch.backup_pov_pct, today)
    return {
        "model_version": model.version,
        "launch_id": launch.launch_id,
        "p_weather_scrub": today,
        "p_no_weather_scrub_by_backup": by_backup,
        "based_on": "past_rate" if launch.pov_pct is None else "official_pov",
        "factors": model.factors(launch.pov_pct),
        "other_scrub_rate": model.other_scrub(launch.rocket),
    }


@app.get("/model/info")
def info() -> dict:
    return model.data
