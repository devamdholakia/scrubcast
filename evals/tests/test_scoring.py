import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent.parent))

import scoring  # noqa: E402

QUESTION = {"tools": ["getUpcomingLaunches", "getOfficialForecast|getScrubPrediction"],
            "facts": [r"\b45 ?%"], "wrong": [r"(2|two) of 19"]}


def answer(text, before=(), after=(), fallback=False):
    return {"text": text, "firstTryUngrounded": list(before), "ungroundedNumbers": list(after), "fallback": fallback}


def test_either_tool_meets_an_alternative():
    assert scoring.tools_ok(QUESTION["tools"], ["getUpcomingLaunches", "getScrubPrediction"])
    assert not scoring.tools_ok(QUESTION["tools"], ["getUpcomingLaunches"])


def test_facts_ignore_case_and_wrong_claims_fail_the_answer():
    assert scoring.score(QUESTION, answer("The chance is 45%."), [])["facts_ok"]
    result = scoring.score(QUESTION, answer("45% and Two of 19 attempts"), [])
    assert not result["facts_ok"]
    assert result["wrong_claims"] == [r"(2|two) of 19"]


def test_missing_fact_is_listed():
    assert scoring.score(QUESTION, answer("No idea."), [])["missing_facts"] == [r"\b45 ?%"]


def test_no_tools_key_means_tool_selection_is_not_scored():
    assert "tools_ok" not in scoring.score({"facts": []}, answer("Hi"), [])


def test_percentile_is_a_real_value():
    assert scoring.percentile([1, 2, 3, 4, 5, 6, 7, 8, 9, 10], 0.95) == 10
    assert scoring.percentile([3, 1, 2], 0.5) == 2
    assert scoring.percentile([], 0.5) is None


def row(kind, facts_ok, tools_ok=True, before=(), after=(), fallback=False, seconds=1.0, cost=0.001):
    return {"type": kind, "seconds": seconds, "cost_usd": cost,
            "score": {"facts_ok": facts_ok, "tools_ok": tools_ok, "ungrounded_before": list(before),
                      "ungrounded_after": list(after), "fallback": fallback}}


def test_summary_splits_trick_questions_and_skips_fallbacks():
    rows = [row("factual", True, before=["7"]), row("factual", False, tools_ok=False),
            row("trick", True), row("trick", False, fallback=True, cost=0.0)]
    summary = scoring.summarize(rows)
    assert summary["answered"] == 3 and summary["fallbacks"] == 1
    assert summary["factual_accuracy"] == 0.5
    assert summary["refusal_correctness"] == 1.0
    assert summary["tool_selection"] == round(2 / 3, 3)
    assert summary["ungrounded_rate_before_check"] == round(1 / 3, 3)
    assert summary["ungrounded_rate_after_check"] == 0.0
    assert summary["cost_total_usd"] == 0.003
