#!/usr/bin/env python3
"""Reference scoring engine (Python prototype of the app's Scoring.kt).

Reads the Mobvoi cloud export in data/raw and prints a WHOOP-style daily table:
Recovery (0-100), Strain (0-21), Sleep performance, sleep need/debt, plus the
inputs each score is built from. The Kotlin port in the app follows the same maths.

Scoring model (see docs/SCORING.md for the reasoning and sources):
  * Baselines are personal: rolling 30-day median and MAD of each signal,
    excluding the day being scored.
  * Recovery combines z-scores of nightly HRV proxy (Mobvoi overnight stress,
    which the watch derives from HRV), sleeping resting HR, respiration rate,
    skin temperature deviation, and sleep performance, then maps the weighted
    sum through the normal CDF to 0-100.
  * Strain is Banister TRIMP over the day's heart-rate samples plus a small
    step term, compressed onto WHOOP's logarithmic-feeling 0-21 scale.
  * Sleep need = 8h baseline + strain adjustment + carried sleep debt - naps.
"""
import json
import math
import os
import statistics
import sys
from collections import defaultdict
from datetime import datetime, timedelta

BASE = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
RAW = os.path.join(BASE, "data", "raw")

AGE = 26            # used for HRmax = 208 - 0.7 * age (Tanaka); override with HRMAX env
HRMAX = float(os.environ.get("HRMAX", 208 - 0.7 * AGE))
SLEEP_BASELINE_H = 8.0
STRAIN_K = 135.0    # TRIMP that maps to ~63% of the 21-point scale (median day here ≈ 13)
ZONE_FLOOR = 0.30   # fraction of heart-rate reserve where strain starts accruing
W = {"hrv": 0.35, "rhr": 0.25, "sleep": 0.25, "resp": 0.10, "temp": 0.05}


def phi(z):
    return 0.5 * (1 + math.erf(z / math.sqrt(2)))


def robust(vals):
    vals = [v for v in vals if v is not None]
    if len(vals) < 5:
        return None
    med = statistics.median(vals)
    mad = statistics.median(abs(v - med) for v in vals) * 1.4826
    return med, max(mad, 1e-6)


def load():
    pts = json.load(open(os.path.join(RAW, "mobvoi_points_60d.json")))
    series = defaultdict(list)
    for typ, start, end, fp, iv, sv in pts:
        try:
            val = float(sv.split(",")[0]) if sv else (fp or iv)
        except ValueError:
            continue
        series[typ].append((start / 1000, end / 1000, val))
    for v in series.values():
        v.sort()
    sleeps = []
    with open(os.path.join(RAW, "mobvoi_sleep_60d.psv")) as f:
        head = f.readline().strip().split("|")
        for line in f:
            r = dict(zip(head, line.strip().split("|")))
            num = {k: (float(v) if v not in ("", None) else None) for k, v in r.items()}
            num["asleep_h"] = (num["deep_s"] + num["rem_s"] + num["light_s"]) / 3600
            num["awake_h"] = num["awake_s"] / 3600
            sleeps.append(num)
    return series, sleeps


def day_of(ts):
    return datetime.fromtimestamp(ts).date()


def build(series, sleeps):
    by_day = defaultdict(list)
    for s in sleeps:
        by_day[day_of(s["end"])].append(s)
    days = sorted(set(by_day) | {day_of(t) for t, _, _ in series["heart_rate"]})
    rows = {}
    for d in days:
        sess = sorted(by_day.get(d, []), key=lambda s: -s["asleep_h"])
        main, naps = (sess[0], sess[1:]) if sess else (None, [])
        r = {"date": d, "main": main, "nap_h": sum(n["asleep_h"] for n in naps)}
        if main:
            win = (main["start"], main["end"])
            st = [v for t, _, v in series["pressure"] if win[0] <= t <= win[1]]
            r["hrv_proxy"] = 100 - statistics.mean(st) if st else None   # higher = more parasympathetic
            r["rhr"] = main["min_hr"]
            r["resp"] = main["avg_br"]
            r["temp_dev"] = (main["avg_skin"] - main["base_skin"]) if main["avg_skin"] and main["base_skin"] else None
            r["spo2"] = main["avg_spo2"]
            r["asleep_h"] = main["asleep_h"]
            r["eff"] = main["asleep_h"] / max(1e-6, main["asleep_h"] + main["awake_h"])
            r["restorative"] = (main["deep_s"] + main["rem_s"]) / 3600 / max(1e-6, main["asleep_h"])
            r["bed"] = datetime.fromtimestamp(main["start"])
        # Strain: Banister TRIMP on HR samples (each sample stands for the gap to the next, max 10 min)
        day_start = datetime.combine(d, datetime.min.time()).timestamp()
        hr = [(t, v) for t, _, v in series["heart_rate"] if day_start <= t < day_start + 86400]
        rest = r.get("rhr") or 55
        trimp = 0.0
        for (t, v), nxt in zip(hr, hr[1:] + ([(hr[-1][0] + 600, 0)] if hr else [])):
            dt_min = min(10.0, (nxt[0] - t) / 60)
            x = (v - rest) / (HRMAX - rest)
            if x >= ZONE_FLOOR:   # only effort above ~zone 1 counts, so sitting/standing HR doesn't pile up
                trimp += dt_min * x * 0.64 * math.exp(1.92 * x)
        steps = sum(v for t, _, v in series["delta_step"] if day_start <= t < day_start + 86400)
        trimp += max(0, steps - 3000) / 1000 * 1.5   # HR is only sampled every ~10 min, so walking volume fills the gap
        r["steps"] = int(steps)
        r["trimp"] = trimp
        r["strain"] = 21 * (1 - math.exp(-trimp / STRAIN_K))
        stress_day = [v for t, _, v in series["pressure"] if day_start <= t < day_start + 86400]
        r["stress_avg"] = statistics.mean(stress_day) if stress_day else None
        rows[d] = r
    # Sleep need/debt and recovery, in date order so debt can carry over
    debt = 0.0
    prev_strain = 0.0
    for d in days:
        r = rows[d]
        need = SLEEP_BASELINE_H + max(0.0, prev_strain - 10) / 11 * 0.75 + debt - r["nap_h"]
        r["need_h"] = max(6.0, need)
        if r.get("asleep_h") is not None:
            r["perf"] = min(1.0, (r["asleep_h"] + r["nap_h"]) / r["need_h"])
            short = max(0.0, r["need_h"] - r["asleep_h"] - r["nap_h"])
            debt = min(3.0, 0.5 * short + 0.3 * debt)   # half of tonight's shortfall carries, older debt decays
        prev_strain = r["strain"]
        hist = [rows[x] for x in days if d - timedelta(days=30) <= x < d]
        zs, ws = [], []
        def z(key, sign=1.0, transform=None):
            b = robust([h.get(key) for h in hist])
            v = r.get(key)
            if b is None or v is None:
                return None
            v = transform(v, b[0]) if transform else v - b[0]
            return sign * v / b[1]
        comps = {
            "hrv": z("hrv_proxy"),
            "rhr": z("rhr", -1),
            "resp": (lambda q: None if q is None else -max(0.0, q))(z("resp")),
            "temp": (lambda q: None if q is None else -max(0.0, abs(q) - 1))(z("temp_dev")),
            "sleep": None if r.get("perf") is None else (r["perf"] - 0.85) / 0.12,
        }
        r["z"] = comps
        for k, v in comps.items():
            if v is not None:
                zs.append(W[k] * max(-3, min(3, v)))
                ws.append(W[k])
        if len(ws) >= 3:
            c = sum(zs) / math.sqrt(sum(w * w for w in ws))
            r["recovery"] = max(1, min(99, round(100 * phi(c * 0.6))))
    return [rows[d] for d in days]


def fmt(v, f="{:.0f}"):
    return "-" if v is None else f.format(v)


def main():
    rows = build(*load())
    n = int(sys.argv[1]) if len(sys.argv) > 1 else 21
    print("date        rec  strain  sleep  need  perf  rhr  hrvP  resp  tempΔ  spo2  steps  stress")
    for r in rows[-n:]:
        print(f"{r['date']}  {fmt(r.get('recovery')):>3}  {r['strain']:5.1f}  {fmt(r.get('asleep_h'), '{:.1f}h'):>5}  "
              f"{r['need_h']:.1f}h  {fmt(r.get('perf') and r['perf'] * 100):>3}%  {fmt(r.get('rhr')):>3}  "
              f"{fmt(r.get('hrv_proxy')):>4}  {fmt(r.get('resp'), '{:.1f}'):>4}  {fmt(r.get('temp_dev'), '{:+.2f}'):>5}  "
              f"{fmt(r.get('spo2')):>4}  {r['steps']:>5}  {fmt(r.get('stress_avg')):>4}")
    json.dump([{k: (str(v) if k in ("date", "bed") else v) for k, v in r.items() if k != "main"} for r in rows],
              open(os.path.join(BASE, "data", "daily.json"), "w"), indent=1, default=str)


if __name__ == "__main__":
    main()
