package app.vitals.pulse.data

import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate

/**
 * Scored days as JSON: what the phone hands the tablet (everything) and the watch
 * (the last week, without the intraday heart-rate and stress traces).
 */
data class Snapshot(val days: List<DayScore>, val updated: Long, val age: Int, val source: String = "") {

    fun toJson(intraday: Boolean = true): String = JSONObject()
        .put("v", 1).put("updated", updated).put("age", age).put("source", source)
        .put("days", JSONArray().apply { days.forEach { put(day(it, intraday)) } })
        .toString()

    companion object {
        fun fromJson(s: String?): Snapshot? = runCatching {
            val j = JSONObject(s ?: return null)
            val a = j.getJSONArray("days")
            Snapshot(List(a.length()) { day(a.getJSONObject(it)) }, j.optLong("updated"), j.optInt("age", 26), j.optString("source"))
        }.getOrNull()

        private fun JSONObject.opt(k: String, v: Any?) = if (v == null) this else put(k, v)
        private fun JSONObject.dbl(k: String) = if (isNull(k) || !has(k)) null else getDouble(k)
        private fun JSONObject.int(k: String) = if (isNull(k) || !has(k)) null else getInt(k)

        private fun samples(s: List<Sample>) = JSONArray().apply { s.forEach { put(JSONArray().put(it.t).put(it.v)) } }
        private fun samples(a: JSONArray?) = if (a == null) emptyList() else List(a.length()) { a.getJSONArray(it).let { p -> Sample(p.getLong(0), p.getDouble(1)) } }
        private fun map(m: Map<String, Double>) = JSONObject().apply { m.forEach { (k, v) -> put(k, v) } }
        private fun map(o: JSONObject?) = o?.keys()?.asSequence()?.associateWith { o.getDouble(it) } ?: emptyMap()

        private fun sleep(s: SleepSession) = JSONObject().put("start", s.start).put("end", s.end)
            .put("stages", JSONArray().apply { s.stages.forEach { put(JSONArray().put(it.start).put(it.end).put(it.stage.name)) } })
            .opt("totals", s.totals?.let { t -> JSONArray().apply { t.forEach { put(it) } } })

        private fun sleep(o: JSONObject?): SleepSession? = o?.let { s ->
            val st = s.optJSONArray("stages") ?: JSONArray()
            SleepSession(
                s.getLong("start"), s.getLong("end"),
                List(st.length()) { k -> st.getJSONArray(k).let { x -> StageSpan(x.getLong(0), x.getLong(1), Stage.valueOf(x.getString(2))) } },
                s.optJSONArray("totals")?.let { t -> LongArray(t.length()) { t.getLong(it) } },
            )
        }

        private fun day(d: DayScore, intraday: Boolean) = JSONObject()
            .put("date", d.date.toString()).opt("recovery", d.recovery).put("strain", d.strain).opt("sleepPerf", d.sleepPerf)
            .put("sleepNeedH", d.sleepNeedH).opt("asleepH", d.asleepH).put("napH", d.napH).opt("sleep", d.sleep?.let(::sleep))
            .opt("efficiency", d.efficiency).opt("restorativePct", d.restorativePct).opt("consistency", d.consistency)
            .opt("rhr", d.rhr).opt("hrv", d.hrvProxy).put("hrvIsRmssd", d.hrvIsRmssd).opt("resp", d.resp)
            .opt("skinTempDev", d.skinTempDev).opt("spo2", d.spo2).put("steps", d.steps).put("activeKcal", d.activeKcal)
            .opt("stressAvg", d.stressAvg).put("stressHighMin", d.stressHighMin).put("trimp", d.trimp)
            .put("zones", JSONArray().apply { d.zoneMinutes.forEach { put(it) } }).opt("maxHr", d.maxHr)
            .put("baselines", map(d.baselines)).put("contributors", map(d.contributors))
            .apply { if (intraday) put("hrDay", samples(d.hrDay)).put("stressDay", samples(d.stressDay)) }

        private fun day(o: JSONObject) = DayScore(
            date = LocalDate.parse(o.getString("date")),
            recovery = o.int("recovery"),
            strain = o.optDouble("strain", 0.0),
            sleepPerf = o.int("sleepPerf"),
            sleepNeedH = o.optDouble("sleepNeedH", 8.0),
            asleepH = o.dbl("asleepH"),
            napH = o.optDouble("napH", 0.0),
            sleep = sleep(o.optJSONObject("sleep")),
            efficiency = o.dbl("efficiency"),
            restorativePct = o.dbl("restorativePct"),
            consistency = o.int("consistency"),
            rhr = o.dbl("rhr"),
            hrvProxy = o.dbl("hrv"),
            hrvIsRmssd = o.optBoolean("hrvIsRmssd"),
            resp = o.dbl("resp"),
            skinTempDev = o.dbl("skinTempDev"),
            spo2 = o.dbl("spo2"),
            steps = o.optInt("steps"),
            activeKcal = o.optInt("activeKcal"),
            stressAvg = o.dbl("stressAvg"),
            stressHighMin = o.optInt("stressHighMin"),
            trimp = o.optDouble("trimp", 0.0),
            zoneMinutes = o.optJSONArray("zones")?.let { z -> IntArray(z.length()) { z.getInt(it) } } ?: IntArray(5),
            maxHr = o.int("maxHr"),
            baselines = map(o.optJSONObject("baselines")),
            contributors = map(o.optJSONObject("contributors")),
            hrDay = samples(o.optJSONArray("hrDay")),
            stressDay = samples(o.optJSONArray("stressDay")),
        )
    }
}
