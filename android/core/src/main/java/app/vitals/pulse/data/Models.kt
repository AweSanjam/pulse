package app.vitals.pulse.data

import java.time.LocalDate

/** A single timestamped reading (epoch seconds). */
data class Sample(val t: Long, val v: Double)

enum class Stage(val totalIndex: Int) { AWAKE(3), LIGHT(2), DEEP(0), REM(1) }

data class StageSpan(val start: Long, val end: Long, val stage: Stage)

data class SleepSession(
    val start: Long,
    val end: Long,
    val stages: List<StageSpan>,
    /** Stage totals in seconds (deep, rem, light, awake) when a source has totals but no timeline. */
    val totals: LongArray? = null,
) {
    private fun secs(s: Stage) = totals?.takeIf { stages.isEmpty() }?.get(s.totalIndex)
        ?: stages.filter { it.stage == s }.sumOf { it.end - it.start }
    val deepS get() = secs(Stage.DEEP)
    val remS get() = secs(Stage.REM)
    val lightS get() = if (stages.isEmpty() && totals == null) end - start else secs(Stage.LIGHT)
    val awakeS get() = secs(Stage.AWAKE)
    val asleepH get() = (deepS + remS + lightS) / 3600.0
    val hasStages get() = totals != null || stages.any { it.stage != Stage.LIGHT }
}

data class Workout(val start: Long, val end: Long, val title: String)

/**
 * Everything the scoring engine needs, merged from Health Connect, the Mobvoi
 * cloud (stress / skin temperature / respiration) and the laptop companion.
 */
data class RawData(
    val heartRate: List<Sample> = emptyList(),
    val hrv: List<Sample> = emptyList(),          // RMSSD ms, when a source provides it
    val stress: List<Sample> = emptyList(),       // Mobvoi 0-100, derived from HRV on the watch
    val spo2: List<Sample> = emptyList(),
    val resp: List<Sample> = emptyList(),
    val skinTemp: List<Sample> = emptyList(),
    val steps: List<Sample> = emptyList(),        // t = interval start, v = count
    val activeKcal: List<Sample> = emptyList(),
    val sleeps: List<SleepSession> = emptyList(),
    val workouts: List<Workout> = emptyList(),
) {
    fun merge(o: RawData) = RawData(
        (heartRate + o.heartRate).distinctBy { it.t }.sortedBy { it.t },
        (hrv + o.hrv).distinctBy { it.t }.sortedBy { it.t },
        (stress + o.stress).distinctBy { it.t }.sortedBy { it.t },
        (spo2 + o.spo2).distinctBy { it.t }.sortedBy { it.t },
        (resp + o.resp).distinctBy { it.t }.sortedBy { it.t },
        (skinTemp + o.skinTemp).distinctBy { it.t }.sortedBy { it.t },
        if (steps.isNotEmpty()) steps else o.steps,
        if (activeKcal.isNotEmpty()) activeKcal else o.activeKcal,
        mergeSleeps(sleeps, o.sleeps),
        (workouts + o.workouts).distinctBy { it.start }.sortedBy { it.start },
    )

    private fun mergeSleeps(a: List<SleepSession>, b: List<SleepSession>): List<SleepSession> {
        // Prefer sessions that carry stage data when two sources describe the same night.
        val out = a.toMutableList()
        for (s in b) {
            val i = out.indexOfFirst { it.start < s.end && s.start < it.end }
            if (i < 0) out += s else if (!out[i].hasStages && s.hasStages) out[i] = s
        }
        return out.sortedBy { it.start }
    }
}

/** One scored day, i.e. what a WHOOP-style "day" card shows. */
data class DayScore(
    val date: LocalDate,
    val recovery: Int?,              // 1-99
    val strain: Double,              // 0-21
    val sleepPerf: Int?,             // 0-100 %
    val sleepNeedH: Double,
    val asleepH: Double?,
    val napH: Double,
    val sleep: SleepSession?,
    val efficiency: Double?,
    val restorativePct: Double?,
    val consistency: Int?,
    val rhr: Double?,
    val hrvProxy: Double?,           // RMSSD ms if available, else 100 - overnight stress
    val hrvIsRmssd: Boolean,
    val resp: Double?,
    val skinTempDev: Double?,
    val spo2: Double?,
    val steps: Int,
    val activeKcal: Int,
    val stressAvg: Double?,
    val stressHighMin: Int,
    val trimp: Double,
    val zoneMinutes: IntArray,       // time in HR zones 1-5 (minutes)
    val maxHr: Int?,
    val baselines: Map<String, Double>,
    val contributors: Map<String, Double>,   // z-scores that drove recovery
    val hrDay: List<Sample>,
    val stressDay: List<Sample>,
)
