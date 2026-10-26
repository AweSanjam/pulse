package app.vitals.pulse.engine

import app.vitals.pulse.data.DayScore
import app.vitals.pulse.data.RawData
import app.vitals.pulse.data.Sample
import app.vitals.pulse.data.SleepSession
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * WHOOP-style scoring on TicWatch data. Same maths as engine/engine.py on the laptop;
 * docs/SCORING.md explains each choice.
 */
class Scoring(
    private val age: Int = 26,
    private val sleepBaselineH: Double = 8.0,
    private val zone: ZoneId = ZoneId.systemDefault(),
) {
    private val hrMax = 208 - 0.7 * age          // Tanaka et al. 2001
    private val strainK = 135.0                  // TRIMP at which strain reaches ~63% of 21
    private val zoneFloor = 0.30                 // fraction of HR reserve where strain starts to accrue
    private val weights = mapOf("hrv" to 0.35, "rhr" to 0.25, "sleep" to 0.25, "resp" to 0.10, "temp" to 0.05)

    private fun dateOf(t: Long) = Instant.ofEpochSecond(t).atZone(zone).toLocalDate()
    private fun dayStart(d: LocalDate) = d.atStartOfDay(zone).toEpochSecond()
    private fun List<Sample>.between(a: Long, b: Long) = filter { it.t in a until b }

    private class Night(
        val main: SleepSession?, val napH: Double, val hrv: Double?, val hrvIsRmssd: Boolean,
        val rhr: Double?, val resp: Double?, val temp: Double?, val spo2: Double?,
    )

    fun score(raw: RawData, days: Int): List<DayScore> {
        val today = LocalDate.now(zone)
        val dates = (days - 1 downTo 0).map { today.minusDays(it.toLong()) }
        val hrByMinute = raw.heartRate.distinctBy { it.t / 60 }

        val nights = dates.associateWith { d ->
            val sess = raw.sleeps.filter { dateOf(it.end) == d }.sortedByDescending { it.asleepH }
            val main = sess.firstOrNull()
            if (main == null) Night(null, 0.0, null, false, null, null, null, null) else {
                val rmssd = raw.hrv.between(main.start, main.end).map { it.v }
                val stress = raw.stress.between(main.start, main.end).map { it.v }
                val hr = hrByMinute.between(main.start, main.end)
                Night(
                    main, sess.drop(1).sumOf { it.asleepH },
                    hrv = if (rmssd.isNotEmpty()) rmssd.average() else stress.takeIf { it.isNotEmpty() }?.let { 100 - it.average() },
                    hrvIsRmssd = rmssd.isNotEmpty(),
                    rhr = lowestRollingMean(hr, 1800),
                    resp = raw.resp.between(main.start, main.end).map { it.v }.takeIf { it.isNotEmpty() }?.average(),
                    temp = raw.skinTemp.between(main.start, main.end).map { it.v }.takeIf { it.isNotEmpty() }?.average(),
                    spo2 = raw.spo2.between(main.start, main.end).map { it.v }.takeIf { it.isNotEmpty() }?.average(),
                )
            }
        }

        val out = mutableListOf<DayScore>()
        var debt = 0.0
        var prevStrain = 0.0
        for ((i, d) in dates.withIndex()) {
            val n = nights.getValue(d)
            val a = dayStart(d)
            val b = a + 86_400
            val hrDay = hrByMinute.between(a, b)
            val rest = n.rhr ?: nights.values.mapNotNull { it.rhr }.median() ?: 55.0

            // Strain: Banister TRIMP over HR samples, each standing for the gap to the next (max 10 min)
            var trimp = 0.0
            val zones = IntArray(5)
            var zoneSecs = DoubleArray(5)
            for ((k, s) in hrDay.withIndex()) {
                val dtMin = min(10.0, ((hrDay.getOrNull(k + 1)?.t ?: (s.t + 600)) - s.t) / 60.0)
                val x = (s.v - rest) / (hrMax - rest)
                if (x >= zoneFloor) trimp += dtMin * x * 0.64 * exp(1.92 * x)
                val pct = s.v / hrMax
                val z = when { pct >= 0.9 -> 4; pct >= 0.8 -> 3; pct >= 0.7 -> 2; pct >= 0.6 -> 1; pct >= 0.5 -> 0; else -> -1 }
                if (z >= 0) zoneSecs[z] += dtMin * 60
            }
            for (z in 0..4) zones[z] = (zoneSecs[z] / 60).roundToInt()
            val steps = raw.steps.between(a, b).sumOf { it.v }
            trimp += max(0.0, steps - 3000) / 1000 * 1.5
            val strain = 21 * (1 - exp(-trimp / strainK))

            // Sleep need = baseline + yesterday's strain + carried debt - naps; performance = sleep / need
            val need = max(6.0, sleepBaselineH + max(0.0, prevStrain - 10) / 11 * 0.75 + debt - n.napH)
            val asleep = n.main?.asleepH
            val perf = asleep?.let { min(1.0, (it + n.napH) / need) }
            if (asleep != null) debt = min(3.0, 0.5 * max(0.0, need - asleep - n.napH) + 0.3 * debt)
            prevStrain = strain

            // Recovery from personal 30-day baselines (median / MAD), excluding today
            val hist = dates.subList(max(0, i - 30), i).map { nights.getValue(it) }
            val base = mutableMapOf<String, Double>()
            fun z(name: String, v: Double?, hv: List<Double?>, sign: Double): Double? {
                val (med, mad) = robust(hv.filterNotNull()) ?: return null
                base[name] = med
                return v?.let { sign * (it - med) / mad }
            }
            val zHrv = z("hrv", n.hrv, hist.map { it.hrv }, 1.0)
            val zRhr = z("rhr", n.rhr, hist.map { it.rhr }, -1.0)
            val zResp = z("resp", n.resp, hist.map { it.resp }, 1.0)?.let { -max(0.0, it) }
            val tempBase = hist.mapNotNull { it.temp }.median()
            val zTemp = z("temp", n.temp, hist.map { it.temp }, 1.0)?.let { -max(0.0, abs(it) - 1) }
            val zSleep = perf?.let { (it - 0.85) / 0.12 }
            val comps = linkedMapOf("hrv" to zHrv, "rhr" to zRhr, "sleep" to zSleep, "resp" to zResp, "temp" to zTemp)
            val used = comps.filterValues { it != null }
            val recovery = if (used.size >= 3) {
                val ws = used.keys.map { weights.getValue(it) }
                val c = used.entries.sumOf { (k, v) -> weights.getValue(k) * v!!.coerceIn(-3.0, 3.0) } / sqrt(ws.sumOf { it * it })
                (100 * phi(c * 0.6)).roundToInt().coerceIn(1, 99)
            } else null

            val stressDay = raw.stress.between(a, b)
            val main = n.main
            out += DayScore(
                date = d, recovery = recovery, strain = strain,
                sleepPerf = perf?.let { (it * 100).roundToInt() }, sleepNeedH = need, asleepH = asleep, napH = n.napH,
                sleep = main,
                efficiency = main?.let { it.asleepH / max(1e-6, it.asleepH + it.awakeS / 3600.0) },
                restorativePct = main?.takeIf { it.hasStages }?.let { (it.deepS + it.remS) / 3600.0 / max(1e-6, it.asleepH) },
                consistency = consistency(dates.subList(max(0, i - 3), i + 1).mapNotNull { nights.getValue(it).main }),
                rhr = n.rhr, hrvProxy = n.hrv, hrvIsRmssd = n.hrvIsRmssd, resp = n.resp,
                skinTempDev = if (n.temp != null && tempBase != null) n.temp - tempBase else null,
                spo2 = n.spo2, steps = steps.roundToInt(),
                activeKcal = raw.activeKcal.between(a, b).sumOf { it.v }.roundToInt(),
                stressAvg = stressDay.map { it.v }.takeIf { it.isNotEmpty() }?.average(),
                stressHighMin = stressDay.withIndex().sumOf { (k, s) ->
                    if (s.v >= 60) min(60L, ((stressDay.getOrNull(k + 1)?.t ?: (s.t + 1800)) - s.t) / 60).toInt() else 0
                },
                trimp = trimp, zoneMinutes = zones, maxHr = hrDay.maxOfOrNull { it.v }?.roundToInt(),
                baselines = base, contributors = used.mapValues { it.value!! },
                hrDay = hrDay, stressDay = stressDay,
            )
        }
        return out
    }

    /** Sleep consistency: how much bed and wake times moved over the last few nights (100 = identical). */
    private fun consistency(nights: List<SleepSession>): Int? {
        if (nights.size < 3) return null
        fun mins(t: Long): Double {
            val z = Instant.ofEpochSecond(t).atZone(zone)
            return ((z.hour * 60 + z.minute - 18 * 60 + 1440) % 1440).toDouble()   // minutes since 18:00
        }
        val sd = (std(nights.map { mins(it.start) }) + std(nights.map { mins(it.end) })) / 2
        return (100 - sd / 1.5).roundToInt().coerceIn(0, 100)
    }

    private fun lowestRollingMean(s: List<Sample>, windowS: Long): Double? {
        if (s.isEmpty()) return null
        var best = Double.MAX_VALUE
        for (i in s.indices) {
            val w = s.subList(i, s.size).takeWhile { it.t - s[i].t <= windowS }
            if (w.size >= 2 || s.size < 3) best = min(best, w.map { it.v }.average())
        }
        return best.takeIf { it < Double.MAX_VALUE }
    }

    companion object {
        fun phi(z: Double): Double {
            // Abramowitz-Stegun erf approximation
            val x = abs(z) / sqrt(2.0)
            val t = 1 / (1 + 0.3275911 * x)
            val y = 1 - (((((1.061405429 * t - 1.453152027) * t) + 1.421413741) * t - 0.284496736) * t + 0.254829592) * t * exp(-x * x)
            return 0.5 * (1 + if (z >= 0) y else -y)
        }

        fun List<Double>.median(): Double? = if (isEmpty()) null else sorted().let { s ->
            if (s.size % 2 == 1) s[s.size / 2] else (s[s.size / 2 - 1] + s[s.size / 2]) / 2
        }

        fun robust(v: List<Double>): Pair<Double, Double>? {
            if (v.size < 5) return null
            val med = v.median()!!
            val mad = v.map { abs(it - med) }.median()!! * 1.4826
            return med to max(mad, 1e-6)
        }

        fun std(v: List<Double>): Double {
            val m = v.average()
            return sqrt(v.sumOf { (it - m) * (it - m) } / v.size)
        }
    }
}
