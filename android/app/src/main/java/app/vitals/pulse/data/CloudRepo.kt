package app.vitals.pulse.data

import android.util.JsonReader
import android.webkit.CookieManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL

private fun open(url: String, cookie: String? = null, timeoutMs: Int = 30_000): HttpURLConnection =
    (URL(url).openConnection() as HttpURLConnection).apply {
        connectTimeout = timeoutMs
        readTimeout = timeoutMs
        cookie?.let { setRequestProperty("Cookie", it) }
        setRequestProperty("Accept", "application/json")
    }

/**
 * The Mobvoi web API behind h.mobvoi.com, called with the session cookie the user
 * gets by signing in inside [MobvoiLoginActivity]. It adds what Mobvoi does not
 * write to Health Connect: stress (HRV-derived), skin temperature and respiration.
 */
object MobvoiCloud {
    private const val HOST = "https://h.mobvoi.com"

    fun cookie(): String? = CookieManager.getInstance().getCookie(HOST)?.takeIf { it.isNotBlank() }

    suspend fun signedIn(): Boolean = withContext(Dispatchers.IO) {
        val c = cookie() ?: return@withContext false
        runCatching { watchSource(c) != null }.getOrDefault(false)
    }

    private fun watchSource(cookie: String): String? {
        val conn = open("$HOST/api/healthWear3/v1/users/me/data_sources", cookie)
        if (conn.responseCode != 200) return null
        val arr = JSONObject(conn.inputStream.bufferedReader().readText()).optJSONArray("data_sources") ?: return null
        var phone: String? = null
        for (i in 0 until arr.length()) {
            val d = arr.getJSONObject(i)
            val type = d.optJSONObject("device")?.optString("type")
            if (type == "watch") return d.getString("data_source_name")
            phone = d.getString("data_source_name")
        }
        return phone
    }

    /** Pulls [days] of raw points in 10-day windows, streaming the JSON so big ranges stay light on memory. */
    suspend fun load(days: Int): RawData = withContext(Dispatchers.IO) {
        val c = cookie() ?: return@withContext RawData()
        val src = watchSource(c) ?: return@withContext RawData()
        val buckets = HashMap<String, MutableList<Sample>>()
        val now = System.currentTimeMillis()
        var end = now
        while (end > now - days * 86_400_000L) {
            val start = maxOf(now - days * 86_400_000L, end - 10 * 86_400_000L)
            val conn = open("$HOST/api/healthWear3/v1/users/me/data-sources/$src/data-sets/$start-$end?data_type=step", c, 60_000)
            if (conn.responseCode == 200) JsonReader(InputStreamReader(conn.inputStream)).use { readPoints(it, buckets) }
            end = start
        }
        fun s(k: String) = buckets[k].orEmpty().sortedBy { it.t }
        RawData(
            heartRate = s("heart_rate"), stress = s("pressure"), spo2 = s("blood_oxygen"),
            resp = s("respiration_rate"), skinTemp = s("skin_temperature"), steps = s("delta_step"),
            activeKcal = s("delta_calorie"),
        )
    }

    private fun readPoints(r: JsonReader, out: HashMap<String, MutableList<Sample>>) {
        r.beginObject()
        while (r.hasNext()) {
            if (r.nextName() != "data_sets") { r.skipValue(); continue }
            r.beginArray()
            while (r.hasNext()) {
                r.beginObject()
                while (r.hasNext()) {
                    if (r.nextName() != "points") { r.skipValue(); continue }
                    r.beginArray()
                    while (r.hasNext()) {
                        var type = ""; var t = 0L; var sv = ""; var deleted = 0
                        r.beginObject()
                        while (r.hasNext()) when (r.nextName()) {
                            "data_type" -> type = r.nextString()
                            "start_time_millis" -> t = r.nextLong() / 1000
                            "string_val" -> sv = r.nextString()
                            "deleted" -> deleted = r.nextInt()
                            else -> r.skipValue()
                        }
                        r.endObject()
                        val v = sv.substringBefore(',').toDoubleOrNull()
                        if (deleted == 0 && v != null) out.getOrPut(type) { mutableListOf() } += Sample(t, v)
                    }
                    r.endArray()
                }
                r.endObject()
            }
            r.endArray()
        }
        r.endObject()
    }
}
