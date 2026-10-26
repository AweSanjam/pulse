package app.vitals.pulse.engine

import app.vitals.pulse.data.DayScore

/**
 * Every stat a deep-dive screen can open. [higherIsBetter] is null when both directions
 * matter (skin temperature) or neither does (steps are context, not a goal here).
 */
enum class Metric(val title: String, val unit: String, val higherIsBetter: Boolean?, val baselineKey: String? = null) {
    RECOVERY("Recovery", "%", true),
    STRAIN("Strain", "of 21", null),
    SLEEP("Sleep", "h", true),
    HRV("HRV index", "", true, "hrv"),
    RHR("Resting HR", "bpm", false, "rhr"),
    RESP("Respiratory", "rpm", false, "resp"),
    SPO2("Blood oxygen", "%", true),
    SKIN("Skin temp", "°C vs baseline", null),
    STEPS("Steps", "", null),
    ACTIVE("Active", "kcal", null),
    STRESS("Stress", "avg", false);

    fun of(d: DayScore): Double? = when (this) {
        RECOVERY -> d.recovery?.toDouble()
        STRAIN -> d.strain
        SLEEP -> d.asleepH?.plus(d.napH)
        HRV -> d.hrvProxy
        RHR -> d.rhr
        RESP -> d.resp
        SPO2 -> d.spo2
        SKIN -> d.skinTempDev
        STEPS -> d.steps.toDouble().takeIf { it > 0 }
        ACTIVE -> d.activeKcal.toDouble().takeIf { it > 0 }
        STRESS -> d.stressAvg
    }

    /** Value as shown on tiles. */
    fun format(v: Double?): String = when {
        v == null -> "--"
        this == SLEEP -> "${v.toInt()}:${"%02d".format(((v % 1) * 60).toInt())}"
        this == SKIN -> (if (v >= 0) "+" else "") + "%.1f".format(v)
        this == STRAIN || this == RESP -> "%.1f".format(v)
        this == STEPS -> "%,d".format(v.toInt())
        else -> v.toInt().toString()
    }
}
