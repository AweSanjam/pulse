package app.vitals.pulse.data

import android.content.Context
import android.net.Uri
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

/**
 * Fitbit Web API as a data source. Works with any Fitbit tracker, without the Google Health app.
 *
 * Sign-in is OAuth 2.0 with PKCE, so no client secret ships in the app. Register your own Fitbit
 * app at dev.fitbit.com (type "Personal", redirect URL `pulse://fitbit/callback`) and paste its
 * Client ID into Sources. Tokens stay in this app's private preferences.
 */
object Fitbit {
    const val REDIRECT = "pulse://fitbit/callback"
    private const val AUTH = "https://www.fitbit.com/oauth2/authorize"
    private const val TOKEN = "https://api.fitbit.com/oauth2/token"
    private const val API = "https://api.fitbit.com"
    private const val SCOPES = "sleep heartrate activity oxygen_saturation respiratory_rate profile"
    private val zone: ZoneId get() = ZoneId.systemDefault()

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("fitbit", Context.MODE_PRIVATE)

    fun clientId(ctx: Context): String = prefs(ctx).getString("clientId", "") ?: ""
    fun saveClientId(ctx: Context, id: String) = prefs(ctx).edit().putString("clientId", id.trim()).apply()
    fun connected(ctx: Context) = prefs(ctx).getString("refresh", null) != null
    fun signOut(ctx: Context) = prefs(ctx).edit().remove("refresh").remove("access").remove("expires").apply()

    /** Starts sign-in: returns the URL to open in the browser, and remembers the PKCE verifier and state. */
    fun authUrl(ctx: Context, clientId: String): String {
        val rnd = SecureRandom()
        val verifier = b64(ByteArray(64).also(rnd::nextBytes))
        val challenge = b64(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray()))
        val state = b64(ByteArray(16).also(rnd::nextBytes))
        prefs(ctx).edit().putString("verifier", verifier).putString("state", state)
            .putString("clientId", clientId.trim()).apply()
        return AUTH + "?" + listOf(
            "response_type" to "code", "client_id" to clientId.trim(), "redirect_uri" to REDIRECT,
            "scope" to SCOPES, "code_challenge" to challenge, "code_challenge_method" to "S256", "state" to state,
        ).joinToString("&") { (k, v) -> "$k=${enc(v)}" }
    }

    /** Handles the pulse://fitbit/callback redirect. Returns true when tokens were stored. */
    fun finishSignIn(ctx: Context, uri: Uri): Boolean {
        val p = prefs(ctx)
        val code = uri.getQueryParameter("code") ?: return false
        if (uri.getQueryParameter("state") != p.getString("state", null)) return false
        val json = post(TOKEN, mapOf(
            "client_id" to clientId(ctx), "grant_type" to "authorization_code", "code" to code,
            "redirect_uri" to REDIRECT, "code_verifier" to (p.getString("verifier", "") ?: ""),
        ))
        return storeTokens(ctx, json)
    }

    private fun storeTokens(ctx: Context, json: JSONObject): Boolean {
        val access = json.optString("access_token").takeIf { it.isNotEmpty() } ?: return false
        val refresh = json.optString("refresh_token").takeIf { it.isNotEmpty() } ?: return false
        val expires = System.currentTimeMillis() + json.optLong("expires_in", 28800) * 1000
        prefs(ctx).edit().putString("access", access).putString("refresh", refresh).putLong("expires", expires).apply()
        return true
    }

    /** A valid access token, refreshed when it is near expiry. Fitbit rotates the refresh token each time. */
    private fun accessToken(ctx: Context): String {
        val p = prefs(ctx)
        val access = p.getString("access", null)
        if (access != null && System.currentTimeMillis() < p.getLong("expires", 0) - 60_000) return access
        val refresh = p.getString("refresh", null) ?: error("Fitbit not connected")
        check(storeTokens(ctx, post(TOKEN, mapOf(
            "client_id" to clientId(ctx), "grant_type" to "refresh_token", "refresh_token" to refresh,
        )))) { "Fitbit sign-in expired: reconnect in Sources" }
        return p.getString("access", null)!!
    }

    /** Reads the last [days] days and maps them onto the model Health Connect uses. */
    fun load(ctx: Context, days: Int): RawData {
        val end = LocalDate.now(zone)
        val start = end.minusDays(days.toLong())
        val token = accessToken(ctx)
        val sleeps = mutableListOf<SleepSession>()
        val hrv = mutableListOf<Sample>()
        val spo2 = mutableListOf<Sample>()
        val resp = mutableListOf<Sample>()
        val steps = mutableListOf<Sample>()
        val workouts = mutableListOf<Workout>()

        // Sleep: one call for the whole range, with stage timelines.
        get(token, "$API/1.2/user/-/sleep/date/$start/$end.json").optJSONArray("sleep")?.forEach { o ->
            parseSleep(o as JSONObject)?.let(sleeps::add)
        }
        // Daily HRV, SpO2, breathing rate and steps. Each endpoint takes at most 30 days per call.
        for ((a, b) in windows(start, end, 30)) {
            get(token, "$API/1/user/-/hrv/date/$a/$b.json").optJSONArray("hrv")?.forEach { o ->
                val j = o as JSONObject
                val rmssd = j.optJSONObject("value")?.optDouble("dailyRmssd", Double.NaN) ?: Double.NaN
                if (!rmssd.isNaN()) hrv += Sample(nightEnd(sleeps, j.getString("dateTime")), rmssd)
            }
            getArray(token, "$API/1/user/-/spo2/date/$a/$b.json").forEach { o ->
                val j = o as JSONObject
                j.optJSONObject("value")?.optDouble("avg", Double.NaN)?.takeIf { !it.isNaN() }?.let {
                    spo2 += Sample(atNoon(j.getString("dateTime")), it)
                }
            }
            get(token, "$API/1/user/-/br/date/$a/$b.json").optJSONArray("br")?.forEach { o ->
                val j = o as JSONObject
                j.optJSONObject("value")?.optDouble("breathingRate", Double.NaN)?.takeIf { !it.isNaN() }?.let {
                    resp += Sample(atNoon(j.getString("dateTime")), it)
                }
            }
            get(token, "$API/1/user/-/activities/steps/date/$a/$b.json").optJSONArray("activities-steps")?.forEach { o ->
                val j = o as JSONObject
                j.optString("value").toDoubleOrNull()?.let { steps += Sample(atNoon(j.getString("dateTime")), it) }
            }
        }
        // Logged and tracked activities, including Fitbit GPS runs and rides.
        get(token, "$API/1/user/-/activities/list.json?afterDate=$start&sort=asc&offset=0&limit=100")
            .optJSONArray("activities")?.forEach { o ->
                val j = o as JSONObject
                val s = localEpoch(j.getString("startTime"))
                workouts += Workout(s, s + j.optLong("duration", 0) / 1000, j.optString("activityName", "Workout"))
            }

        return RawData(
            hrv = hrv.sortedBy { it.t }, spo2 = spo2.sortedBy { it.t }, resp = resp.sortedBy { it.t },
            steps = steps.sortedBy { it.t }, sleeps = sleeps.sortedBy { it.start }, workouts = workouts.sortedBy { it.start },
        )
    }

    private fun parseSleep(o: JSONObject): SleepSession? {
        val start = localEpoch(o.getString("startTime"))
        val end = localEpoch(o.getString("endTime"))
        val data = o.optJSONObject("levels")?.optJSONArray("data") ?: JSONArray()
        val spans = mutableListOf<StageSpan>()
        for (i in 0 until data.length()) {
            val e = data.getJSONObject(i)
            val stage = when (e.optString("level")) {
                "deep" -> Stage.DEEP
                "rem" -> Stage.REM
                "light", "asleep" -> Stage.LIGHT
                "wake", "awake", "restless" -> Stage.AWAKE
                else -> null
            } ?: continue
            val s = localEpoch(e.getString("dateTime"))
            spans += StageSpan(s, s + e.optLong("seconds", 0), stage)
        }
        return SleepSession(start, end, spans.sortedBy { it.start })
    }

    /** HRV is scored only inside the sleep window, so a day's HRV is stamped at that night's wake-up. */
    private fun nightEnd(sleeps: List<SleepSession>, date: String): Long {
        val day = LocalDate.parse(date)
        return sleeps.lastOrNull { it.asleepH > 2 && Instant.ofEpochSecond(it.end).atZone(zone).toLocalDate() == day }?.end
            ?: LocalDateTime.of(day, LocalTime.of(7, 0)).atZone(zone).toEpochSecond()
    }

    private fun atNoon(date: String) = LocalDateTime.of(LocalDate.parse(date), LocalTime.NOON).atZone(zone).toEpochSecond()
    private fun localEpoch(s: String) = LocalDateTime.parse(s.take(19)).atZone(zone).toEpochSecond()

    private fun windows(start: LocalDate, end: LocalDate, size: Long): List<Pair<LocalDate, LocalDate>> {
        val out = mutableListOf<Pair<LocalDate, LocalDate>>()
        var a = start
        while (a < end) {
            val b = minOf(a.plusDays(size - 1), end)
            out += a to b
            a = b.plusDays(1)
        }
        return out
    }

    private fun get(token: String, url: String): JSONObject = JSONObject(http(url, "GET", token, null))
    private fun getArray(token: String, url: String): JSONArray = JSONArray(http(url, "GET", token, null))

    private fun post(url: String, form: Map<String, String>): JSONObject =
        JSONObject(http(url, "POST", null, form.entries.joinToString("&") { (k, v) -> "$k=${enc(v)}" }))

    private fun http(url: String, method: String, token: String?, body: String?): String {
        val c = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 15_000
            readTimeout = 30_000
            if (token != null) setRequestProperty("Authorization", "Bearer $token")
            if (body != null) {
                doOutput = true
                setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
                outputStream.use { it.write(body.toByteArray()) }
            }
        }
        val code = c.responseCode
        val text = (if (code in 200..299) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
        if (code == 429) error("Fitbit rate limit reached (150 calls an hour). Try again later.")
        if (code !in 200..299) error("Fitbit HTTP $code: ${text.take(160)}")
        return text
    }

    private fun b64(bytes: ByteArray) = Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")
}

// org.json.JSONArray is not Iterable on Android, so give it a forEach for the loops above.
inline fun JSONArray.forEach(action: (Any) -> Unit) {
    for (i in 0 until length()) action(get(i))
}
