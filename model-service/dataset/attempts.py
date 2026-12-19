"""Turn LL2 launches into launch attempts with a reason for every stopped one

LL2 keeps no NET history, so stopped attempts come from dated editor comments.
Wording rules only. Reasons confirmed from other sources live in scrub_reasons.csv
"""

import csv
import re
from dataclasses import asdict, dataclass
from datetime import datetime, timedelta
from pathlib import Path

REASONS = Path(__file__).with_name("scrub_reasons.csv")

# A scrub is a launch day attempt called off. A slip is a day or so of delay, often decided days ahead
SCRUB = "scrub"
SLIP = "slip"

# Reasons. Only launch_weather is a weather scrub, the 45th WS PoV leaves the others out
FLOWN = "flown"
LAUNCH_WEATHER = "launch_weather"
RECOVERY_WEATHER = "recovery_weather"
ASCENT_WEATHER = "ascent_weather"
OTHER = "other"
UNKNOWN = "unknown"
ALL_REASONS = {LAUNCH_WEATHER, RECOVERY_WEATHER, ASCENT_WEATHER, OTHER, UNKNOWN}

# Several comments about one stopped attempt arrive within hours of each other
SAME_ATTEMPT = timedelta(hours=12)
# An older forecast comment was about an earlier date
GO_MAX_AGE = timedelta(days=4)


def _re(pattern):
    return re.compile(pattern, re.IGNORECASE)


STOP = _re(r"\bscrub|\bstand(?:ing)? down|\bstood down|\babort(?:ed)?\b(?!/| (?:contingency|recovery|/|site|weather))"
           r"|\b24[- ]?h(?:ou)?rs? (?:slip|delay|recycle)|\b(?:delayed|slipp?e?d?|pushed) by (?:a|1|one|24)[ -]?(?:day|h)")
LAUNCH_DAY = _re(r"\bscrub|\bstand(?:ing)? down|\bstood down|\babort(?:ed)?\b(?!/| (?:contingency|recovery|/|site|weather))")
MOVE = _re(r"\bdelay|\bpostpon|\bslip|\bpush|\bNET\b")
WEATHER = _re(r"(?<!space )(?<!launch )\bweather\b|\bwinds?\b|\bclouds?\b|\blightning\b|\bthunderstorms?\b|\banvil\b|\bcumulus\b")
DUE_TO_WEATHER = _re(r"(?:due to|because of|pending|for)\b[^.;]*\b(?:weather|winds?|clouds?|lightning)\b")
NOT_LAUNCH_DAY = _re(r"space weather|solar storm|winter storm|hurricane|vehicle processing")
RECOVERY = _re(r"recovery|offshore|booster landing|splashdown|landing sites?|droneship")
# Upper level winds are a limit on the rocket in flight. The 45th WS forecasts we have do not list them
ASCENT = _re(r"\bascent\b|flight path|upper[- ]level winds?")
STATED = _re(r"due to|because|caused|\bissue|\bfor (?:more|additional)|\bto allow\b|review|troubleshoot|hurricane")
GO = _re(r"weather[^.%]*?(\d{1,3})\s*%|(\d{1,3})\s*%\s*(?:go\b|favou?rable|chance of favou?rable)")


@dataclass
class Attempt:
    launch_id: str
    name: str
    site: str
    location_id: int
    pad: str
    provider: str
    rocket: str
    at: str  # liftoff, or when the stop was posted
    kind: str  # flown, scrub or slip
    reason: str
    reason_source: str
    go_pct: int | None  # last forecast posted before the stop or liftoff
    go_at: str | None
    comment: str


def _time(value):
    return datetime.fromisoformat(value.replace("Z", "+00:00"))


def go_percent(comment):
    match = GO.search(comment)
    if not match:
        return None
    value = int(match.group(1) or match.group(2))
    return value if value <= 100 else None


def stop_reason(comment):
    """The reason a comment gives for a stopped attempt, or None when it isn't about one"""
    weather = bool(DUE_TO_WEATHER.search(comment)) or (bool(WEATHER.search(comment)) and bool(STOP.search(comment))
                                                       and go_percent(comment) is None)
    weather = weather and not NOT_LAUNCH_DAY.search(comment)
    if not STOP.search(comment) and not (weather and MOVE.search(comment)):
        return None
    if weather:
        if RECOVERY.search(comment):
            return RECOVERY_WEATHER
        return ASCENT_WEATHER if ASCENT.search(comment) else LAUNCH_WEATHER
    return OTHER if STATED.search(comment) else UNKNOWN


def stop_kind(comment):
    # "Delayed following the Starlink 6-25 scrub" is about another launch
    about_another = re.search(r"(?:following|due to) (?:the )?(?:scrub of|[^.]* scrub\b)", comment, re.IGNORECASE)
    # "Standing down from the July CFT launch opportunity" came weeks before the attempt
    weeks_ahead = re.search(r"down from the \w+ [^.]*opportunity", comment, re.IGNORECASE)
    return SCRUB if LAUNCH_DAY.search(comment) and not about_another and not weeks_ahead else SLIP


def extract(launch, reviewed=None):
    """Stopped attempts in order, then the flown one"""
    reviewed = reviewed or {}
    liftoff = _time(launch["net"])
    comments = sorted(
        ((_time(u["created_on"]), " ".join(u["comment"].split())) for u in launch.get("updates") or [] if u.get("comment")),
        key=lambda item: item[0],
    )
    stops, forecast = [], None
    for at, text in comments:
        if at >= liftoff:
            break
        reason = stop_reason(text)
        # Moved later and still flew the same day: one late attempt, not a stopped one
        if reason and stop_kind(text) == SLIP and liftoff - at < SAME_ATTEMPT:
            continue
        if reason is None:
            pct = go_percent(text)
            if pct is not None:
                forecast = (at, pct)
            continue
        last = stops[-1] if stops else None
        if last and at - last["at"] < SAME_ATTEMPT:
            last["comment"] += " / " + text
            # A later comment often adds the reason
            if last["reason"] == UNKNOWN or (last["reason"] == OTHER and reason not in (OTHER, UNKNOWN)):
                last["reason"] = reason
        else:
            stops.append({"at": at, "reason": reason, "comment": text, "go": _fresh(forecast, at)})
        # The next forecast belongs to the next attempt
        forecast = None

    attempts = []
    for stop in stops:
        at = stop["at"].strftime("%Y-%m-%dT%H:%M:%SZ")
        review = reviewed.get((launch["id"], at))
        attempts.append(_row(launch, at, stop_kind(stop["comment"]), review["reason"] if review else stop["reason"],
                             review["source"] if review else "ll2_comment", stop["go"], stop["comment"]))
    attempts.append(_row(launch, launch["net"], FLOWN, FLOWN, "ll2_status", _fresh(forecast, liftoff), ""))
    return attempts


def _fresh(forecast, at):
    return forecast if forecast and at - forecast[0] <= GO_MAX_AGE else None


def _row(launch, at, kind, reason, source, go, comment):
    return Attempt(
        launch_id=launch["id"],
        name=launch["name"],
        site=launch["pad"]["location"]["name"],
        location_id=launch["pad"]["location"]["id"],
        pad=launch["pad"]["name"],
        provider=launch["launch_service_provider"]["name"],
        rocket=launch["rocket"]["configuration"]["name"],
        at=at,
        kind=kind,
        reason=reason,
        reason_source=source,
        go_pct=go[1] if go else None,
        go_at=go[0].strftime("%Y-%m-%dT%H:%M:%SZ") if go else None,
        comment=comment,
    )


def load_reviewed(path=REASONS):
    """Reasons confirmed outside LL2, keyed by launch and stop time"""
    if not Path(path).exists():
        return {}
    with open(path, encoding="utf-8", newline="") as f:
        rows = list(csv.DictReader(f))
    for row in rows:
        if row["reason"] not in ALL_REASONS:
            raise ValueError(f"unknown reason {row['reason']} for {row['launch_id']}")
        if row["reason"] != UNKNOWN and not row["source"].startswith("http"):
            raise ValueError(f"a reviewed reason needs a source link: {row['launch_id']} {row['stopped_at']}")
    return {(row["launch_id"], row["stopped_at"]): row for row in rows if row["reason"] != UNKNOWN}


def extract_all(launches, reviewed=None):
    reviewed = load_reviewed() if reviewed is None else reviewed
    return [asdict(attempt) for launch in launches for attempt in extract(launch, reviewed)]
