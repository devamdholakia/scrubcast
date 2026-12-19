"""Download past US launches from Launch Library 2, one saved page at a time

    python -m dataset.backfill

Stops when the hourly LL2 budget runs low. Run it again later and it carries on from the
saved pages. Pages go from oldest to newest, so a full page never changes and is never
fetched twice.
"""

import json
import sys
import urllib.parse
import urllib.request
from pathlib import Path

BASE = "https://ll.thespacedevs.com/2.3.0"
PAGES = Path(__file__).resolve().parents[2] / "data" / "raw" / "ll2"
# Same 11 US sites as the poller, ids in docs/SOURCES.md
US_LOCATIONS = "12,27,11,21,143,29,25,155,31,1,162"
# Editor comments about scrubs are only dependable from 2022
SINCE = "2022-01-01T00:00:00Z"
PAGE_SIZE = 100
# Left over for manual checks, the limit is shared by everything on this network
RESERVE = 1


def get_json(path, params=None):
    url = f"{BASE}{path}" + (f"?{urllib.parse.urlencode(params)}" if params else "")
    request = urllib.request.Request(url, headers={"User-Agent": "scrubcast-backfill"})
    with urllib.request.urlopen(request, timeout=110) as response:
        return json.load(response)


def budget_left(get=get_json):
    # This endpoint doesn't count against the limit
    throttle = get("/api-throttle/")
    return throttle["your_request_limit"] - throttle["current_use"] - RESERVE


def page_path(folder, offset):
    return Path(folder) / f"page-{offset:05d}.json"


def next_offset(folder):
    """First page that is missing or not full yet"""
    offset = 0
    while page_path(folder, offset).exists():
        page = json.loads(page_path(folder, offset).read_text(encoding="utf-8"))
        if len(page["results"]) < PAGE_SIZE:
            break
        offset += PAGE_SIZE
    return offset


def backfill(folder=PAGES, get=get_json):
    """True when everything is downloaded, False when the budget ran out first"""
    Path(folder).mkdir(parents=True, exist_ok=True)
    offset = next_offset(folder)
    left = budget_left(get)
    while True:
        if left <= 0:
            print(f"LL2 budget used up at offset {offset}. Run again within the hour")
            return False
        page = get("/launches/previous/", {
            "location__ids": US_LOCATIONS, "net__gte": SINCE, "mode": "detailed",
            "ordering": "net", "limit": PAGE_SIZE, "offset": offset,
        })
        left -= 1
        target = page_path(folder, offset)
        partial = target.with_suffix(".tmp")
        partial.write_text(json.dumps(page), encoding="utf-8")
        partial.replace(target)
        print(f"saved {target.name}: {len(page['results'])} launches of {page['count']}")
        if len(page["results"]) < PAGE_SIZE:
            return True
        offset += PAGE_SIZE


def load_launches(folder=PAGES):
    """Every downloaded launch once, oldest first"""
    launches = {}
    for path in sorted(Path(folder).glob("page-*.json")):
        for launch in json.loads(path.read_text(encoding="utf-8"))["results"]:
            launches[launch["id"]] = launch
    return sorted(launches.values(), key=lambda launch: launch["net"])


if __name__ == "__main__":
    sys.exit(0 if backfill() else 2)
