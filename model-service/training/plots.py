"""Charts for docs/RESULTS.md from the saved evaluation

    python -m training.plots
"""

import json
from pathlib import Path

import matplotlib

matplotlib.use("Agg")
import matplotlib.pyplot as plt
import numpy as np

from training.evaluate import OFFICIAL, OUT, RECALIBRATED

IMAGES = Path(__file__).resolve().parents[2] / "docs" / "images"
BLUE, ORANGE, INK, MUTED, GRID = "#257de0", "#f47230", "#191919", "#666666", "#e5e5e5"
# Official PoV bands in percent
BANDS = [(0, 10), (10, 30), (30, 50), (50, 100)]


def wilson(hits, n, z=1.96):
    """95% interval for a rate, sane for small counts"""
    middle = (hits + z * z / 2) / (n + z * z)
    half = z / (n + z * z) * (hits * (n - hits) / n + z * z / 4) ** 0.5
    return middle - half, middle + half


def bands(result):
    """Forecast against outcome in each PoV band"""
    y = np.array(result["labels"])
    official, recalibrated = (np.array(result["models"][k]["predictions"]) for k in (OFFICIAL, RECALIBRATED))
    out = []
    for low, high in BANDS:
        mask = (official * 100 > low if low else official >= 0) & (official * 100 <= high)
        if mask.any():
            out.append({"band": f"{low} to {high}%", "n": int(mask.sum()), "scrubs": int(y[mask].sum()),
                        "official": float(official[mask].mean()), "recalibrated": float(recalibrated[mask].mean())})
    return out


def style(ax, title, grid):
    ax.set_title(title, loc="left", color=INK, fontsize=11, pad=12)
    ax.tick_params(colors=MUTED, length=0, labelsize=9)
    ax.spines[:].set_visible(False)
    ax.grid(axis=grid, color=GRID, linewidth=1)
    ax.set_axisbelow(True)


def brier_chart(result, path):
    models = sorted(result["models"].values(), key=lambda m: -m["brier"])
    fig, ax = plt.subplots(figsize=(9, 3.8), dpi=150)
    ax.barh([m["name"] for m in models], [m["brier"] for m in models], height=0.5, color=BLUE)
    for i, m in enumerate(models):
        ax.text(m["brier"] + 0.001, i, f"{m['brier']:.3f}", va="center", color=INK, fontsize=9)
    style(ax, f"Brier score, lower is better ({result['rows']} attempts, {result['scrubs']} weather scrubs)", "x")
    ax.set_xlim(0, 0.095)
    fig.savefig(path, bbox_inches="tight", facecolor="white")
    plt.close(fig)


def calibration_chart(result, path):
    groups = bands(result)
    fig, ax = plt.subplots(figsize=(6.5, 5.5), dpi=150)
    ax.plot([0, 100], [0, 100], color=MUTED, linewidth=1.5, dashes=(4, 2.7))
    ax.text(80, 84, "Perfect forecast", color=MUTED, fontsize=9, ha="right")
    for key, name, color in ((OFFICIAL, "Official PoV as is", BLUE), (RECALIBRATED, "Recalibrated", ORANGE)):
        x = [100 * g[key] for g in groups]
        y = [100 * g["scrubs"] / g["n"] for g in groups]
        limits = [wilson(g["scrubs"], g["n"]) for g in groups]
        ax.vlines(x, [100 * max(l, 0) for l, _ in limits], [100 * h for _, h in limits], color=color, linewidth=2, alpha=0.4)
        ax.plot(x, y, "o", color=color, markersize=9, markeredgecolor="white", markeredgewidth=2, label=name, zorder=3)
    style(ax, "Forecast chance against how often weather scrubbed", "both")
    ax.set(xlim=(-2, 100), ylim=(-2, 100))
    ax.set_xlabel("Forecast chance (%)", color=MUTED, fontsize=9)
    ax.set_ylabel("Attempts scrubbed for weather (%)", color=MUTED, fontsize=9)
    ax.legend(frameon=False, labelcolor=INK, fontsize=9, loc="upper left")
    fig.savefig(path, bbox_inches="tight", facecolor="white")
    plt.close(fig)


if __name__ == "__main__":
    evaluation = json.loads(OUT.read_text(encoding="utf-8"))
    IMAGES.mkdir(parents=True, exist_ok=True)
    brier_chart(evaluation, IMAGES / "brier.png")
    calibration_chart(evaluation, IMAGES / "calibration.png")
    for group in bands(evaluation):
        print(group)
