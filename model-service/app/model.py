"""The served model: the official PoV turned into a scrub chance, read from a JSON file"""

import json
import math
from pathlib import Path

MODELS = Path(__file__).with_name("models")
FAMILIES = ("Falcon 9", "Falcon Heavy", "Atlas V", "Delta IV", "Vulcan", "New Glenn", "Starship")


def family(rocket):
    return next((f for f in FAMILIES if rocket.startswith(f)), rocket)


class ScrubModel:
    def __init__(self, data):
        self.data = data
        self.version = data["version"]

    @classmethod
    def latest(cls, folder=MODELS):
        # Versions end in a date, so the last name is the newest
        return cls(json.loads(sorted(Path(folder).glob("*.json"))[-1].read_text(encoding="utf-8")))

    def weather_scrub(self, pov_pct):
        """Chance of a launch site weather scrub, or the long run rate when there's no forecast yet"""
        if pov_pct is None:
            return self.data["base_rate"]
        p = min(max(pov_pct / 100, 0.01), 0.99)
        return 1 / (1 + math.exp(-(self.data["intercept"] + self.data["slope"] * math.log(p / (1 - p)))))

    def other_scrub(self, rocket):
        """Past rate of scrubs for other reasons, over all rockets when this one has too few attempts"""
        rates = self.data["other_scrub_rates"]
        name = family(rocket) if rocket and family(rocket) in rates else "all"
        return {"rocket_family": name, **rates[name]}

    def factors(self, pov_pct):
        base = self.data["base_rate"]
        if pov_pct is None:
            return [{"name": "past_weather_scrub_rate", "value": base, "effect": 0.0}]
        # How far the forecast moves the chance away from the long run rate
        return [{"name": "official_pov", "value": pov_pct, "effect": self.weather_scrub(pov_pct) - base}]
