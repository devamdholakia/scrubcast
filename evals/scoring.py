"""Scores eval answers. Pure functions, so they are tested without an LLM"""

import math
import re


def tools_ok(expected, used):
    """Every expected entry was called. An entry like "a|b" is met by either tool"""
    return all(any(name in used for name in entry.split("|")) for entry in expected)


def missing_facts(facts, text):
    return [f for f in facts if not re.search(f, text, re.IGNORECASE)]


def wrong_claims(wrong, text):
    return [w for w in wrong if re.search(w, text, re.IGNORECASE)]


def score(question, answer, used_tools):
    """One question. answer is the agent's Answer as JSON"""
    text = answer.get("text", "")
    missing = missing_facts(question.get("facts", []), text)
    wrong = wrong_claims(question.get("wrong", []), text)
    result = {
        "facts_ok": not missing and not wrong,
        "missing_facts": missing,
        "wrong_claims": wrong,
        "fallback": answer.get("fallback", False),
        "ungrounded_before": answer.get("firstTryUngrounded", []),
        "ungrounded_after": answer.get("ungroundedNumbers", []),
    }
    if "tools" in question:
        result["tools_ok"] = tools_ok(question["tools"], used_tools)
    return result


def percentile(values, share):
    """Nearest rank, so the result is always a latency that really happened"""
    ordered = sorted(values)
    return ordered[max(0, math.ceil(share * len(ordered)) - 1)] if ordered else None


def rate(flags):
    flags = list(flags)
    return round(sum(flags) / len(flags), 3) if flags else None


def summarize(rows):
    """rows are the per question results, each with type, score, seconds and cost_usd"""
    answered = [r for r in rows if not r["score"]["fallback"]]
    trick = [r for r in answered if r["type"] == "trick"]
    other = [r for r in answered if r["type"] != "trick"]
    costs = [r["cost_usd"] for r in answered]
    return {
        "questions": len(rows),
        "answered": len(answered),
        "fallbacks": len(rows) - len(answered),
        "tool_selection": rate(r["score"]["tools_ok"] for r in answered if "tools_ok" in r["score"]),
        "factual_accuracy": rate(r["score"]["facts_ok"] for r in other),
        "refusal_correctness": rate(r["score"]["facts_ok"] for r in trick),
        "ungrounded_rate_before_check": rate(bool(r["score"]["ungrounded_before"]) for r in answered),
        "ungrounded_rate_after_check": rate(bool(r["score"]["ungrounded_after"]) for r in answered),
        "latency_p50_s": percentile([r["seconds"] for r in answered], 0.5),
        "latency_p95_s": percentile([r["seconds"] for r in answered], 0.95),
        "cost_per_answer_usd": round(sum(costs) / len(costs), 6) if costs else None,
        "cost_total_usd": round(sum(r["cost_usd"] for r in rows), 6),
        "by_type": {t: rate(r["score"]["facts_ok"] for r in answered if r["type"] == t)
                    for t in sorted({r["type"] for r in rows})},
    }
