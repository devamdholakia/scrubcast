"""Runs the eval questions against the agent on frozen data and writes a report to evals/results

Usage, from the repo root with the local stack up and LLM_API_KEY in .env:
    python evals/run.py
    python evals/run.py --only lf04-wind,fake-launch
Each run makes real LLM calls. The run stops itself once it has spent --budget dollars
"""

import argparse
import json
import sys
import time
import urllib.request
from datetime import datetime, timezone
from pathlib import Path

import yaml

import scoring
import services

HERE = Path(__file__).resolve().parent


def ask(url, question):
    """One question over the same SSE endpoint the web page uses"""
    request = urllib.request.Request(f"{url}/chat", json.dumps({"question": question}).encode(),
                                     {"Content-Type": "application/json", "Accept": "text/event-stream"})
    tools, answer, event = [], None, None
    with urllib.request.urlopen(request, timeout=150) as response:
        for raw in response:
            line = raw.decode("utf-8").rstrip("\r\n")
            if line.startswith("event:"):
                event = line[6:].strip()
            elif line.startswith("data:"):
                data = json.loads(line[5:])
                if event == "tool":
                    tools.append(data["name"])
                elif event == "answer":
                    answer = data
    if answer is None:
        raise RuntimeError("The agent sent no answer")
    return answer, tools


def spent_since(last_id):
    row = services.psql(f"SELECT coalesce(sum(cost_usd), 0), coalesce(max(id), {last_id}) FROM llm_call WHERE id > {last_id}")
    cost, newest = row.split("|")
    return float(cost), int(newest)


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--questions", default=HERE / "questions.yaml", type=Path)
    parser.add_argument("--only", help="Comma separated question ids")
    parser.add_argument("--budget", default="1.00", help="Dollars this run may spend, 1.00 by default")
    args = parser.parse_args()

    spec = yaml.safe_load(args.questions.read_text(encoding="utf-8"))
    questions = spec["questions"]
    if args.only:
        wanted = set(args.only.split(","))
        questions = [q for q in questions if q["id"] in wanted]

    settings = services.env_file()
    if not settings.get("LLM_API_KEY"):
        sys.exit("Set LLM_API_KEY in .env first. Evals need a real LLM")
    # The spending cap counts llm_call rows, and the eval database starts empty every run
    settings.update({"LLM_ENABLED": "true", "LLM_DAILY_BUDGET_USD": args.budget})

    stamp = datetime.now(timezone.utc).strftime("%Y-%m-%dT%H%MZ")
    results = HERE / "results"
    rows = []
    with services.running(HERE / spec["snapshot"], spec["fixed_time"], settings, results / "logs") as url:
        last_id = 0
        for number, question in enumerate(questions, 1):
            start = time.perf_counter()
            try:
                answer, tools = ask(url, question["question"])
            except (OSError, RuntimeError, ValueError) as e:
                # Counted like a fallback, so one broken answer doesn't lose the run
                answer, tools = {"text": f"ERROR: {e}", "fallback": True}, []
            seconds = round(time.perf_counter() - start, 2)
            cost, last_id = spent_since(last_id)
            result = scoring.score(question, answer, tools)
            rows.append({"id": question["id"], "type": question["type"], "question": question["question"],
                         "answer": answer["text"], "tools_used": tools, "seconds": seconds, "cost_usd": cost,
                         "score": result})
            mark = "ok " if result["facts_ok"] and result.get("tools_ok", True) else "BAD"
            print(f"{number:2}/{len(questions)} {mark} {question['id']} ({seconds} s)")

    model = settings.get("LLM_MODEL", "claude-haiku-5-5")
    summary = scoring.summarize(rows)
    report = {"run_at": stamp, "model": model, "snapshot": spec["snapshot"], "fixed_time": spec["fixed_time"],
              "summary": summary, "questions": rows}
    results.mkdir(exist_ok=True)
    path = results / f"{stamp}-{model}.json"
    path.write_text(json.dumps(report, indent=1, ensure_ascii=False), encoding="utf-8")

    print()
    for key, value in summary.items():
        print(f"{key:30} {value}")
    print(f"\nWrote {path.relative_to(HERE.parent)}")


if __name__ == "__main__":
    main()
