package app.vitals.pulse.engine

import app.vitals.pulse.data.DayScore
import java.time.LocalDate
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** What a metric did over a range of days, for the deep-dive screens. */
data class MetricStats(
    val metric: Metric,
    val n: Int,
    val latest: Double?,
    val avg: Double?,
    val min: Pair<LocalDate, Double>?,
    val max: Pair<LocalDate, Double>?,
    val baseline: Double?,
    /** Least-squares change per 7 days across the range. */
    val perWeek: Double?,
    /** Pearson r between this metric and the same day's recovery (null for recovery itself). */
    val vsRecovery: Double?,
    val notes: List<String>,
)

object Analysis {
    private fun f1(v: Double) = String.format(Locale.US, "%.1f", v)

    fun stats(m: Metric, days: List<DayScore>): MetricStats {
        val pts = days.mapIndexedNotNull { i, d -> m.of(d)?.let { Triple(i, d, it) } }
        val vals = pts.map { it.third }
        val avg = vals.takeIf { it.isNotEmpty() }?.average()
        val min = pts.minByOrNull { it.third }?.let { it.second.date to it.third }
        val max = pts.maxByOrNull { it.third }?.let { it.second.date to it.third }
        val slope = if (pts.size >= 4) {
            val xs = pts.map { it.first.toDouble() }
            val mx = xs.average()
            val my = vals.average()
            val den = xs.sumOf { (it - mx) * (it - mx) }
            if (den > 0) xs.indices.sumOf { (xs[it] - mx) * (vals[it] - my) } / den * 7 else null
        } else null
        val r = if (m == Metric.RECOVERY) null else pearson(days.map { m.of(it) to it.recovery?.toDouble() })
        val base = m.baselineKey?.let { days.lastOrNull()?.baselines?.get(it) } ?: avg
        val latest = days.lastOrNull()?.let { m.of(it) }

        val notes = mutableListOf<String>()
        if (avg != null && slope != null && abs(slope) >= spread(vals) * 0.15) {
            val good = m.higherIsBetter?.let { (slope > 0) == it }
            notes += "Trending ${if (slope > 0) "up" else "down"} ${f1(abs(slope))} ${m.unit} per week" +
                (good?.let { if (it) ", in the right direction." else ", in the wrong direction." } ?: ".")
        } else if (vals.size >= 4) notes += "Holding steady over this range."
        if (latest != null && avg != null && vals.size >= 5) {
            val z = (latest - avg) / spread(vals).coerceAtLeast(1e-6)
            if (abs(z) >= 1) notes += "Latest is ${if (z > 0) "above" else "below"} your usual range (${f1(z)} SD from the range average)."
        }
        if (r != null && abs(r) >= 0.3) notes += "Moves ${if (r > 0) "with" else "against"} recovery (r = ${"%.2f".format(r)}): " +
            if (abs(r) >= 0.5) "a strong link in your data." else "a moderate link in your data."
        if (m == Metric.SLEEP) {
            val short = days.count { d -> d.asleepH?.let { it + d.napH < d.sleepNeedH - 0.5 } == true }
            if (days.isNotEmpty()) notes += "$short of ${days.size} nights fell more than 30 min short of need."
        }
        if (m == Metric.STRAIN && days.size >= 7) {
            val acute = days.takeLast(7).map { it.strain }.average()
            val chronic = days.takeLast(28).map { it.strain }.average()
            if (chronic > 0) {
                val acwr = acute / chronic
                notes += "7-day vs 28-day load ratio ${"%.2f".format(acwr)}: " + when {
                    acwr > 1.3 -> "ramping fast; injury and illness risk climbs above 1.3."
                    acwr < 0.8 -> "detraining territory; room to build."
                    else -> "in the 0.8–1.3 sweet spot."
                }
            }
        }
        if (m == Metric.RECOVERY) {
            val rec = days.mapNotNull { it.recovery }
            if (rec.isNotEmpty()) notes += "${rec.count { it >= 67 }} green, ${rec.count { it in 34..66 }} yellow, ${rec.count { it < 34 }} red days."
            val drags = days.flatMap { it.contributors.entries }.groupBy({ it.key }, { it.value })
                .mapValues { it.value.average() }.minByOrNull { it.value }
            drags?.let { notes += "Most common drag across the range: ${NAMES[it.key] ?: it.key}." }
        }
        return MetricStats(m, vals.size, latest, avg, min, max, base, slope, r, notes)
    }

    /** Recovery contributors for one day, worst first, with readable names. */
    fun drivers(d: DayScore): List<Pair<String, Double>> =
        d.contributors.entries.sortedBy { it.value }.map { (NAMES[it.key] ?: it.key) to it.value }

    val NAMES = mapOf("hrv" to "HRV", "rhr" to "Resting HR", "sleep" to "Sleep", "resp" to "Breathing rate", "temp" to "Skin temp")

    private fun spread(v: List<Double>): Double {
        if (v.size < 2) return 1.0
        val m = v.average()
        return sqrt(v.sumOf { (it - m) * (it - m) } / (v.size - 1))
    }

    private fun pearson(p: List<Pair<Double?, Double?>>): Double? {
        val xy = p.mapNotNull { (a, b) -> if (a != null && b != null) a to b else null }
        if (xy.size < 6) return null
        val mx = xy.map { it.first }.average()
        val my = xy.map { it.second }.average()
        val num = xy.sumOf { (it.first - mx) * (it.second - my) }
        val den = sqrt(xy.sumOf { (it.first - mx).let { d -> d * d } } * xy.sumOf { (it.second - my).let { d -> d * d } })
        return if (den > 0) (num / den).let { (it * 100).roundToInt() / 100.0 } else null
    }
}
