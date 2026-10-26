# How Pulse scores a day

WHOOP does not publish its formulas. Pulse rebuilds the same three scores from what WHOOP says goes
into them, using published sports-science methods and personal baselines. The TicWatch Pro 5 doesn't
expose raw HRV, so Mobvoi's overnight stress score, which the watch computes from HRV, stands in for it.

## Baselines
Every signal is compared with your own rolling 30-day median. The spread is the MAD × 1.4826, a robust
standard deviation that one odd night can't skew. Today is excluded, and a signal needs at least 5 prior
nights before it counts.

## Recovery (1–99%)
WHOOP's inputs are HRV, resting HR, respiratory rate, sleep, and (newer straps) skin temperature and SpO2.

| Input | z-score direction | Weight |
|---|---|---|
| HRV (RMSSD, or 100 − mean overnight Mobvoi stress) | higher = better | 0.35 |
| Resting HR (lowest 30-min mean while asleep) | lower = better | 0.25 |
| Sleep performance | (perf − 0.85) / 0.12 | 0.25 |
| Respiratory rate | only rises are penalised | 0.10 |
| Skin temperature | only deviations beyond 1 SD are penalised | 0.05 |

The weighted z-sum is normalised by √Σw² and mapped through the normal CDF: `recovery = Φ(0.6·c)`. At least
3 inputs are needed. Zones follow WHOOP: 67+ green, 34–66 yellow, under 34 red.

## Strain (0–21)
- **Banister TRIMP** on each HR sample: `minutes × x × 0.64·e^(1.92x)`, where x = (HR − resting) / (HRmax − resting).
  HRmax comes from Tanaka: 208 − 0.7 × age.
- Only effort above 30% of heart-rate reserve counts, so sitting and standing don't pile up all day.
- **Walking term:** the watch logs HR only about every 10 minutes outside workouts, so steps above 3,000
  add 1.5 TRIMP per 1,000 steps.
- The total is compressed so the scale saturates the way WHOOP's does: `strain = 21·(1 − e^(−TRIMP/135))`.
  On your 60 days the median day lands at about 13.
- The daily strain target comes from recovery: green 14–18, yellow 10–14, red 5–10.

## Sleep
- **Need** follows WHOOP's description: 8 h baseline, plus up to 45 min for the previous day's strain
  above 10, plus carried debt, minus naps. Debt carries half of the last night's shortfall and decays
  older debt by 70%, capped at 3 h.
- **Performance** = (main sleep + naps) / need, capped at 100%.
- **Efficiency** = time asleep / time in bed.
- **Restorative** = (deep + REM) / time asleep.
- **Consistency**: 100 minus the spread of bed and wake times over the last 4 nights.

## Known limits
- HR sampling is sparse, so strain and zone minutes are estimates. Dense HR during recorded workouts
  improves them.
- HRV is a proxy unless a source writes RMSSD to Health Connect.
- The weights are a reasoned starting point, not fitted to outcomes. Tune `weights` in Scoring.kt.

Sources: WHOOP's descriptions of Recovery, Strain and Sleep Need (whoop.com/thelocker), Banister TRIMP
and Edwards zones (Sports Medicine – Open 2022 load-variable table), and acute:chronic load bands
(runalyze.com glossary).
