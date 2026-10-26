package app.vitals.pulse.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

private fun open(url: String, timeoutMs: Int): HttpURLConnection =
    (URL(url).openConnection() as HttpURLConnection).apply {
        connectTimeout = timeoutMs
        readTimeout = timeoutMs
        setRequestProperty("Accept", "application/json")
    }

/**
 * The optional laptop companion reached over Tailscale. It serves the same data
 * exported from the Mobvoi web dashboard (including Mobvoi's own sleep-stage
 * reports) and answers questions with Claude Code for deeper analysis.
 */
class LaptopCompanion(val baseUrl: String) {

    suspend fun reachable(): Boolean = withContext(Dispatchers.IO) {
        runCatching { open("$baseUrl/api/ping", 2500).responseCode == 200 }.getOrDefault(false)
    }

    suspend fun load(): RawData = withContext(Dispatchers.IO) {
        val conn = open("$baseUrl/api/raw", 20_000)
        if (conn.responseCode != 200) return@withContext RawData()
        val j = JSONObject(conn.inputStream.bufferedReader().readText())
        fun series(k: String): List<Sample> {
            val a = j.optJSONArray(k) ?: return emptyList()
            return (0 until a.length()).map { val p = a.getJSONArray(it); Sample(p.getLong(0), p.getDouble(1)) }
        }
        val sl = j.optJSONArray("sleeps") ?: JSONArray()
        val sleeps = (0 until sl.length()).map { i ->
            val s = sl.getJSONObject(i)
            val st = s.optJSONArray("stages") ?: JSONArray()
            val tot = s.optJSONArray("totals")
            SleepSession(s.getLong("start"), s.getLong("end"), (0 until st.length()).map { k ->
                val x = st.getJSONArray(k)
                StageSpan(x.getLong(0), x.getLong(1), Stage.valueOf(x.getString(2)))
            }, tot?.let { t -> LongArray(4) { t.getLong(it) } })
        }
        RawData(
            heartRate = series("heart_rate"), stress = series("stress"), spo2 = series("spo2"),
            resp = series("resp"), skinTemp = series("skin_temp"), steps = series("steps"),
            activeKcal = series("kcal"), sleeps = sleeps,
        )
    }

    suspend fun ask(question: String, context: String): String = withContext(Dispatchers.IO) {
        val conn = open("$baseUrl/api/ask", 180_000).apply {
            requestMethod = "POST"
            doOutput = true
            setRequestProperty("Content-Type", "application/json")
        }
        conn.outputStream.use { it.write(JSONObject().put("question", question).put("context", context).toString().toByteArray()) }
        if (conn.responseCode != 200) error("Companion returned ${conn.responseCode}")
        JSONObject(conn.inputStream.bufferedReader().readText()).getString("answer")
    }
}
