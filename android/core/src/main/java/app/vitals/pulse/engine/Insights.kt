package app.vitals.pulse.engine

import app.vitals.pulse.data.DayScore
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

enum class Tone { GOOD, NEUTRAL, WARN }

/** [metric] is the stat a deep dive on this note opens. */
data class Insight(val title: String, val body: String, val tone: Tone, val metric: Metric? = null)

/** Rule-based coaching notes; always available on-device, no model needed. */
object Insights {

    private fun f1(v: Double) = String.format(Locale.US, "%.1f", v)
    private fun hm(h: Double) = "${h.toInt()}h ${((h % 1) * 60).roundToInt()}m"

    fun recoveryZone(r: Int?) = when {
        r == null -> "Not enough data"
        r >= 67 -> "Green: primed to push"
        r >= 34 -> "Yellow: maintain"
        else -> "Red: prioritise rest"
    }

    /** Target strain range for the day, WHOOP-style: higher recovery earns a higher target. */
    fun strainTarget(r: Int?): ClosedFloatingPointRange<Double> = when {
        r == null -> 8.0..14.0
        r >= 67 -> 14.0..18.0
        r >= 34 -> 10.0..14.0
        else -> 5.0..10.0
    }

    fun forDay(d: DayScore, history: List<DayScore>): List<Insight> {
        val out = mutableListOf<Insight>()
        val r = d.recovery
        if (r != null) {
            val drivers = d.contributors.entries.sortedBy { it.value }
            val worst = drivers.first()
            val best = drivers.last()
            val name = mapOf("hrv" to "HRV", "rhr" to "resting HR", "sleep" to "sleep", "resp" to "breathing rate", "temp" to "skin temperature")
            out += Insight(
                "Recovery $r%",
                "${recoveryZone(r)}. Biggest drag: ${name[worst.key]}; strongest: ${name[best.key]}. " +
                    "Target strain today ${strainTarget(r).start.toInt()}-${strainTarget(r).endInclusive.toInt()}.",
                if (r >= 67) Tone.GOOD else if (r >= 34) Tone.NEUTRAL else Tone.WARN, Metric.RECOVERY,
            )
        }
        val rhrBase = d.baselines["rhr"]
        if (d.rhr != null && rhrBase != null && d.rhr - rhrBase >= 4) out += Insight(
            "Resting HR up ${(d.rhr - rhrBase).roundToInt()} bpm",
            "Sleeping heart rate ${d.rhr.roundToInt()} vs your ${rhrBase.roundToInt()} baseline. Common causes: late meals, alcohol, " +
                "a hard previous day, heat, or the start of illness.",
            Tone.WARN, Metric.RHR,
        )
        val respBase = d.baselines["resp"]
        if (d.resp != null && respBase != null && d.resp - respBase >= 1.0) out += Insight(
            "Breathing rate elevated",
            "${f1(d.resp)} breaths/min vs ${f1(respBase)} usual. A sustained rise of 1+ is one of the earliest signs of getting sick.",
            Tone.WARN, Metric.RESP,
        )
        if (d.skinTempDev != null && abs(d.skinTempDev) >= 0.7) out += Insight(
            "Skin temperature ${if (d.skinTempDev > 0) "+" else ""}${f1(d.skinTempDev)}°C",
            "Away from your baseline overnight. Check room temperature and how you feel before training hard.",
            Tone.WARN, Metric.SKIN,
        )
        if (d.asleepH != null) {
            val short = d.sleepNeedH - d.asleepH - d.napH
            out += if (short > 0.75) Insight(
                "Sleep debt ${hm(short)}",
                "You got ${hm(d.asleepH + d.napH)} of a ${hm(d.sleepNeedH)} need. Going to bed ${(short * 60 / 2).roundToInt()} min earlier " +
                    "for two nights clears most of it.",
                Tone.WARN, Metric.SLEEP,
            ) else Insight("Sleep need met", "${hm(d.asleepH + d.napH)} against a ${hm(d.sleepNeedH)} need.", Tone.GOOD, Metric.SLEEP)
        }
        d.restorativePct?.let {
            if (it < 0.35) out += Insight(
                "Low restorative sleep",
                "Deep + REM was ${(it * 100).roundToInt()}% of sleep (aim for 40%+). Consistent bed times and a cooler, darker room help most.",
                Tone.NEUTRAL, Metric.SLEEP,
            )
        }
        d.consistency?.let {
            if (it < 60) out += Insight(
                "Irregular sleep schedule ($it%)",
                "Bed and wake times moved a lot over the last 4 nights. Regular timing is the cheapest recovery boost there is.",
                Tone.NEUTRAL, Metric.SLEEP,
            )
        }
        if (d.napH >= 0.5) out += Insight("Split sleep", "${hm(d.napH)} of extra sleep outside your main sleep counted toward today's need.", Tone.NEUTRAL, Metric.SLEEP)
        val week = history.takeLast(7)
        if (week.size >= 5) {
            val avgStrain = week.map { it.strain }.average()
            val avgRec = week.mapNotNull { it.recovery }.takeIf { it.isNotEmpty() }?.average()
            if (avgRec != null && avgStrain > 14 && avgRec < 45) out += Insight(
                "Load outpacing recovery",
                "7-day average strain ${f1(avgStrain)} with recovery averaging ${avgRec.roundToInt()}%. Plan a lighter day.",
                Tone.WARN, Metric.STRAIN,
            )
        }
        if (d.stressHighMin >= 90) out += Insight(
            "High stress ${d.stressHighMin} min",
            "Mobvoi flagged high stress for a long stretch today. A 10-minute slow-breathing break lowers it measurably.",
            Tone.NEUTRAL, Metric.STRESS,
        )
        return out
    }

    /** Plain-sentence facts for the selected day; small on-device models answer far better from these than from a table. */
    fun brief(d: DayScore, history: List<DayScore>): String = buildString {
        appendLine("FACTS FOR ${d.date} (use these exact numbers):")
        d.recovery?.let { appendLine("- Recovery is $it% (${recoveryZone(it)}). Strain target today ${strainTarget(it).start.toInt()}-${strainTarget(it).endInclusive.toInt()}.") }
        val name = mapOf("hrv" to "HRV", "rhr" to "resting heart rate", "sleep" to "sleep performance", "resp" to "breathing rate", "temp" to "skin temperature")
        d.contributors.entries.sortedBy { it.value }.forEach { (k, z) ->
            appendLine("- ${name[k]} ${if (z >= 0.5) "helped" else if (z <= -0.5) "hurt" else "was neutral for"} recovery (z=${f1(z)}).")
        }
        d.rhr?.let { appendLine("- Resting HR ${it.roundToInt()} bpm, baseline ${d.baselines["rhr"]?.roundToInt() ?: "?"}.") }
        d.hrvProxy?.let { appendLine("- HRV ${if (d.hrvIsRmssd) "" else "index "}${it.roundToInt()}, baseline ${d.baselines["hrv"]?.roundToInt() ?: "?"}.") }
        d.resp?.let { appendLine("- Breathing ${f1(it)}/min, baseline ${d.baselines["resp"]?.let { b -> f1(b) } ?: "?"}.") }
        d.asleepH?.let { appendLine("- Slept ${hm(it + d.napH)} (incl. ${hm(d.napH)} naps) vs need ${hm(d.sleepNeedH)}; performance ${d.sleepPerf}%. Consistency ${d.consistency ?: "?"}%.") }
        appendLine("- Strain so far ${f1(d.strain)} of 21, ${d.steps} steps.")
        forDay(d, history).drop(1).forEach { appendLine("- ${it.title}: ${it.body}") }
    }

    /** Compact text block describing the last [n] days, used as context for the language models. */
    fun contextFor(days: List<DayScore>, n: Int = 14): String = buildString {
        appendLine("Daily metrics from a TicWatch Pro 5 (most recent last). HRV is ${if (days.any { it.hrvIsRmssd }) "RMSSD ms" else "a proxy: 100 minus Mobvoi overnight stress"}.")
        appendLine("date | recovery% | strain/21 | sleep h (need) | perf% | RHR | HRV | resp | skinΔ°C | SpO2 | steps | stress")
        for (d in days.takeLast(n)) {
            appendLine(
                listOf(
                    d.date, d.recovery ?: "-", f1(d.strain), d.asleepH?.let { "${f1(it + d.napH)} (${f1(d.sleepNeedH)})" } ?: "-",
                    d.sleepPerf ?: "-", d.rhr?.roundToInt() ?: "-", d.hrvProxy?.roundToInt() ?: "-", d.resp?.let { f1(it) } ?: "-",
                    d.skinTempDev?.let { f1(it) } ?: "-", d.spo2?.roundToInt() ?: "-", d.steps, d.stressAvg?.roundToInt() ?: "-",
                ).joinToString(" | ")
            )
        }
    }
}
