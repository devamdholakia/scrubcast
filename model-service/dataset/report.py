"""Write docs/DATA_REPORT.md from the downloaded data

    python -m dataset.report
"""

from collections import Counter, defaultdict
from pathlib import Path

from dataset import attempts, weather
from dataset.backfill import load_launches
from dataset.export import OUT, build, write

REPORT = Path(__file__).resolve().parents[2] / "docs" / "DATA_REPORT.md"


def share(part, whole):
    return f"{part} ({100 * part / whole:.1f}%)" if whole else "0"


def table(header, rows):
    lines = [header, ["---"] * len(header), *rows]
    return "\n".join("| " + " | ".join(str(cell) for cell in line) + " |" for line in lines)


def florida_section(rows):
    usable = [r for r in rows if r["weather_scrub"] is not None]
    scrubs = [r for r in usable if r["weather_scrub"] == 1]
    with_pov = [r for r in usable if r.get("pov_pct") is not None]
    pov_scrubs = [r for r in with_pov if r["weather_scrub"] == 1]

    def covered(kind, among):
        return sum(1 for r in among if r.get(f"{kind}_cape") is not None)

    summary = table(["Florida dataset", "Value"], [
        ["Rows (one per attempt or slip)", len(rows)],
        ["Usable rows (label 0 or 1)", len(usable)],
        ["Launch site weather scrubs", share(len(scrubs), len(usable))],
        ["Usable rows with an official forecast", share(len(with_pov), len(usable))],
        ["Weather scrubs with an official forecast", f"{len(pov_scrubs)} of {len(scrubs)}"],
        ["Usable rows with same day model weather", share(covered(weather.SAME_DAY, usable), len(usable))],
        ["Usable rows with day ahead model weather", share(covered(weather.DAY_AHEAD, usable), len(usable))],
        ["Weather scrubs with day ahead model weather", f"{covered(weather.DAY_AHEAD, scrubs)} of {len(scrubs)}"],
    ])
    kinds = Counter((r["kind"], r["reason"]) for r in rows)
    outcomes = table(["Outcome", "Reason", "Rows", "Label"], [
        [kind, reason, count, {None: "not used", 0: 0, 1: 1}[
            next(r["weather_scrub"] for r in rows if (r["kind"], r["reason"]) == (kind, reason))]]
        for (kind, reason), count in sorted(kinds.items())])
    years = table(["Year", "Usable rows", "Weather scrubs", "With official forecast"], [
        [year, len(group), sum(r["weather_scrub"] for r in group), sum(r.get("pov_pct") is not None for r in group)]
        for year, group in grouped(usable, lambda r: r["at"].year)])
    return f"{summary}\n\n### Outcomes\n\n{outcomes}\n\n### By year\n\n{years}"


def grouped(rows, key):
    groups = defaultdict(list)
    for r in rows:
        groups[key(r)].append(r)
    return sorted(groups.items())


def us_table(title, rows, field):
    out = []
    for value, group in grouped(rows, lambda r: r[field]):
        stops = [r for r in group if r["kind"] != attempts.FLOWN]
        scrubs = [r for r in stops if r["kind"] == attempts.SCRUB]
        out.append([value, len(group) - len(stops), len(scrubs), len(stops) - len(scrubs),
                    sum(r["reason"] == attempts.LAUNCH_WEATHER for r in stops),
                    sum(r["reason"] == attempts.UNKNOWN for r in stops)])
    out.sort(key=lambda line: (-line[1], line[0]))
    return table([title, "Launches", "Scrubs", "Slips", "Launch weather", "No reason given"], out)


def render(launches, florida, reviewed=None):
    us = attempts.extract_all(launches, reviewed)
    nets = sorted(launch["net"][:10] for launch in launches)
    return f"""# Data report

Written by `python -m dataset.report` in model-service. Don't edit by hand. Covers {len(launches)} US launches from {nets[0]} to {nets[-1]}, from Launch Library 2. Definitions and known gaps are in [DATA_MODEL.md](DATA_MODEL.md).

## Florida

{florida_section(florida)}

## All US sites

Launches count every liftoff, failures included. A scrub is an attempt called off on the day, a slip is a delay of a day or so. The last two columns cover scrubs and slips together. Reasons come from LL2 editor comments, and only the Florida scrubs were checked against other sources. Comments may be thinner at other sites, so don't read these as exact scrub rates.

{us_table("Site", us, "site")}

{us_table("Rocket", us, "rocket")}
"""


if __name__ == "__main__":
    downloaded = load_launches()
    rows = build(downloaded, weather.load_hours())
    write(rows)
    REPORT.write_text(render(downloaded, rows), encoding="utf-8", newline="\n")
    print(f"wrote {len(rows)} rows to {OUT}")
    print(f"wrote {REPORT}")
