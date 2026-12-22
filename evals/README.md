# evals

55 questions for the Scrubcast agent, scored against a frozen copy of the archive so every run sees the same data.

## Run

With the local stack up and `LLM_API_KEY` in `.env`:

```sh
pip install -r evals/requirements.txt
python evals/run.py
python evals/run.py --only lf04-wind,fake-launch
```

The runner loads the snapshot into a `scrubcast_eval` database, starts the prediction service and the agent on ports 8090 and 8092 with the clock fixed at the snapshot time and the answer cache off, asks every question over `/chat`, then stops them. Each run makes real LLM calls and stops spending at `--budget` dollars (1.00 by default). What it really cost is in the report.

On GitHub, the Evals workflow does the same when started by hand. It needs the repository secret `LLM_API_KEY` and uploads the report as an artifact.

## What gets measured

Each run writes `results/<time>-<model>.json` with every answer and this summary:

| Metric | How |
|---|---|
| Tool selection | Questions where every expected tool was called |
| Factual accuracy | Factual, comparison and reasoning answers with every expected fact and no known wrong claim |
| Refusal correctness | Trick questions answered with "I can't" or "that isn't known" instead of a made-up answer |
| Ungrounded number rate, before and after the check | Answers with a number no tool returned, in the first draft and in the final answer. One run gives both, the check rewrites the draft once |
| Latency p50 and p95 | Seconds from question to answer |
| Cost per answer | Sum of `llm_call.cost_usd` for that question |

Facts are regular expressions, so a right answer worded in an unexpected way can fail. Read the failures in the report before trusting a number. Answers where the LLM was unavailable count as fallbacks and are left out of the rates.

The grounding check only compares digits. A wrong number that happens to appear somewhere in a tool result passes it, for example "2 of 19 attempts" when 19 is the number flown and 27 the number of attempts. The `wrong` patterns in `questions.yaml` catch the known cases of this.

## The snapshot

`snapshot/scrubcast-20261218T20Z.dump` is the AWS archive cut back to Friday Dec 18 2026, 3 PM at the Cape: the evening before the Amazon Leo LF-04 launch, with its L-2 and L-1 forecasts already out. It holds the launch schedule as known then, the two forecasts, the 542 past attempts from the Phase 2 dataset that happened before then and the search passages. To build a new one from a nightly backup:

```sh
bash evals/build_snapshot.sh scrubcast-2026-12-20T080042Z.sql.gz 2026-12-18T20:00:00Z
```

Answers in `questions.yaml` belong to this snapshot. A new snapshot needs new expected facts.
