from dataset import backfill as bf


class FakeLl2:
    """Serves numbered launches and counts page requests"""

    def __init__(self, total, used=0):
        self.total, self.used, self.offsets = total, used, []

    def __call__(self, path, params=None):
        if path == "/api-throttle/":
            return {"your_request_limit": 15, "current_use": self.used}
        self.used += 1
        self.offsets.append(params["offset"])
        ids = range(params["offset"], min(params["offset"] + params["limit"], self.total))
        return {"count": self.total, "results": [{"id": i, "net": f"2022-{i:06d}"} for i in ids]}


def test_downloads_every_launch_once(tmp_path):
    ll2 = FakeLl2(total=250)

    assert bf.backfill(tmp_path, ll2) is True
    assert ll2.offsets == [0, 100, 200]
    assert len(bf.load_launches(tmp_path)) == 250


def test_stops_at_the_budget_and_resumes_where_it_left_off(tmp_path):
    first = FakeLl2(total=250, used=13)
    assert bf.backfill(tmp_path, first) is False
    assert first.offsets == [0]

    second = FakeLl2(total=250)
    assert bf.backfill(tmp_path, second) is True
    assert second.offsets == [100, 200]


def test_rerun_only_refetches_the_last_partial_page(tmp_path):
    bf.backfill(tmp_path, FakeLl2(total=250))
    later = FakeLl2(total=260)

    assert bf.backfill(tmp_path, later) is True
    assert later.offsets == [200]
    assert len(bf.load_launches(tmp_path)) == 260
