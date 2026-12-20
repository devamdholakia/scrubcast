import re
from pathlib import Path

import yaml

HERE = Path(__file__).resolve().parent.parent
SPEC = yaml.safe_load((HERE / "questions.yaml").read_text(encoding="utf-8"))
QUESTIONS = SPEC["questions"]
TOOLS = {"getUpcomingLaunches", "getLaunch", "getOfficialForecast", "getScrubPrediction", "getLaunchHistory",
         "searchLaunchKnowledge"}


def test_at_least_50_questions_with_unique_ids():
    ids = [q["id"] for q in QUESTIONS]
    assert len(ids) >= 50
    assert len(ids) == len(set(ids))


def test_every_kind_from_the_plan_is_there():
    assert {q["type"] for q in QUESTIONS} == {"factual", "comparison", "reasoning", "trick"}


def test_tools_exist_and_patterns_compile():
    for q in QUESTIONS:
        for entry in q.get("tools", []):
            assert set(entry.split("|")) <= TOOLS, q["id"]
        for pattern in q.get("facts", []) + q.get("wrong", []):
            re.compile(pattern)
        assert q.get("facts") or q.get("wrong"), q["id"]


def test_snapshot_is_in_the_repo():
    assert (HERE / SPEC["snapshot"]).exists()
