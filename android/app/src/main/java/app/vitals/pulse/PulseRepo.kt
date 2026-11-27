package app.vitals.pulse

import android.content.Context
import android.util.Log
import app.vitals.pulse.data.DayScore
import app.vitals.pulse.data.Fitbit
import app.vitals.pulse.data.HealthConnectRepo
import app.vitals.pulse.data.LaptopCompanion
import app.vitals.pulse.data.MobvoiCloud
import app.vitals.pulse.data.RawData
import app.vitals.pulse.data.Snapshot
import app.vitals.pulse.engine.Scoring
import app.vitals.pulse.sync.PairLink
import app.vitals.pulse.sync.WearPaths
import com.google.android.gms.tasks.Tasks
import com.google.android.gms.wearable.PutDataMapRequest
import com.google.android.gms.wearable.Wearable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

data class Sources(
    val healthConnect: String = "Checking...",
    val mobvoi: String = "Not connected",
    val fitbit: String = "Not connected",
    val companion: String = "Not checked",
    val model: String = "Checking...",
    val watch: String = "Not checked",
)

data class RepoState(
    val loading: Boolean = true,
    val days: List<DayScore> = emptyList(),
    val sources: Sources = Sources(),
    val hcNeedsPermission: Boolean = false,
    val updated: Long = 0,
)

/** Laptop companion URL baked in at build time: `pulseCompanion=http://<tailscale-ip>:8787` in ~/.gradle/gradle.properties. */
val DEFAULT_COMPANION: String = BuildConfig.COMPANION_URL
private const val DAYS = 60
private const val TAG = "PulseRepo"

/**
 * The phone owns the data: it reads Health Connect, the Mobvoi cloud and the laptop companion,
 * scores 60 days, and hands the result on: to the watch over the Wear Data Layer (last 7 days)
 * and to paired tablets through [link] (everything). Lives for the whole process so the sync
 * service and the UI share one copy.
 */
object PulseRepo {
    private lateinit var app: Context
    lateinit var link: PairLink
        private set
    lateinit var hc: HealthConnectRepo
        private set
    private val lock = Mutex()
    private val _state = MutableStateFlow(RepoState())
    val state: StateFlow<RepoState> = _state
    @Volatile var activeCompanion: LaptopCompanion? = null
        private set

    private val prefs get() = app.getSharedPreferences("pulse", Context.MODE_PRIVATE)
    val companionUrl get() = prefs.getString("companion", DEFAULT_COMPANION)!!
    val age get() = prefs.getInt("age", 26)
    private val cache get() = File(app.filesDir, "snapshot.json")

    fun init(ctx: Context) {
        if (::app.isInitialized) return
        app = ctx.applicationContext
        hc = HealthConnectRepo(app)
        link = PairLink(app, host = true).apply {
            provider = { fresh -> if (fresh) refresh(); snapshotJson() }
            serve()
        }
        // Show the last result instantly; a refresh replaces it.
        Snapshot.fromJson(runCatching { cache.readText() }.getOrNull())?.let { s ->
            _state.update { it.copy(days = s.days, updated = s.updated) }
        }
    }

    fun setCompanion(url: String) = prefs.edit().putString("companion", url.trimEnd('/')).apply()
    fun setAge(a: Int) = prefs.edit().putInt("age", a).apply()

    fun snapshotJson(): String? = runCatching { cache.readText() }.getOrNull()

    /** Re-reads every source, rescores, caches, and pushes to the watch. Safe to call from anywhere. */
    suspend fun refresh(modelStatus: String? = null) = lock.withLock {
        _state.update { it.copy(loading = true) }
        var raw = RawData()
        var src = Sources(model = modelStatus ?: _state.value.sources.model)
        var needsPerm = false
        if (!hc.available) src = src.copy(healthConnect = "Unavailable on this device")
        else {
            val granted = runCatching { hc.granted() }.getOrDefault(emptySet())
            if (granted.isEmpty()) {
                src = src.copy(healthConnect = "Permission needed")
                needsPerm = true
            } else {
                runCatching { withContext(Dispatchers.IO) { hc.load(DAYS.toLong()) } }
                    .onSuccess {
                        raw = raw.merge(it)
                        src = src.copy(healthConnect = "${it.sleeps.size} sleeps, ${it.heartRate.size} HR samples")
                    }
                    .onFailure { e -> src = src.copy(healthConnect = "Error: ${e.message}") }
            }
        }
        if (MobvoiCloud.cookie() != null) {
            runCatching { MobvoiCloud.load(DAYS) }
                .onSuccess {
                    raw = raw.merge(it)
                    src = src.copy(mobvoi = if (it.stress.isEmpty() && it.heartRate.isEmpty()) "Signed out" else "${it.stress.size} stress, ${it.skinTemp.size} temp points")
                }
                .onFailure { e -> src = src.copy(mobvoi = "Error: ${e.message}") }
        }
        if (Fitbit.connected(app)) {
            runCatching { withContext(Dispatchers.IO) { Fitbit.load(app, DAYS) } }
                .onSuccess {
                    raw = raw.merge(it)
                    src = src.copy(fitbit = "${it.sleeps.size} sleeps, ${it.hrv.size} HRV nights, ${it.workouts.size} activities")
                }
                .onFailure { e -> src = src.copy(fitbit = "Error: ${e.message}") }
        }
        // Tailscale address first, then localhost for when the phone is on USB with `adb reverse tcp:8787 tcp:8787`.
        val companion = listOf(companionUrl, "http://127.0.0.1:8787").distinct().map { LaptopCompanion(it) }.firstOrNull { it.reachable() }
        activeCompanion = companion
        if (companion != null) {
            runCatching { companion.load() }
                .onSuccess {
                    raw = raw.merge(it)
                    src = src.copy(companion = "Connected: ${it.sleeps.size} sleeps, ${it.stress.size} stress")
                }
                .onFailure { e -> src = src.copy(companion = "Error: ${e.message}") }
        } else src = src.copy(companion = "Offline (Tailscale / laptop)")

        val days = withContext(Dispatchers.Default) { Scoring(age = age).score(raw, DAYS) }
        val now = System.currentTimeMillis()
        if (days.any { it.recovery != null || it.asleepH != null }) {
            val snap = Snapshot(days, now, age, "phone")
            withContext(Dispatchers.IO) { runCatching { cache.writeText(snap.toJson()) } }
            src = src.copy(watch = pushToWatch(snap))
        } else src = src.copy(watch = "Nothing to send yet")
        _state.update { RepoState(false, days.ifEmpty { it.days }, src, needsPerm, now) }
    }

    /** Last 7 scored days, without intraday traces, as one Data Layer item. */
    private suspend fun pushToWatch(s: Snapshot): String = withContext(Dispatchers.IO) {
        runCatching {
            val nodes = Tasks.await(Wearable.getNodeClient(app).connectedNodes)
            val req = PutDataMapRequest.create(WearPaths.WEEK).apply {
                dataMap.putString("json", s.copy(days = s.days.takeLast(8)).toJson(intraday = false))
                dataMap.putLong("ts", s.updated)
            }.asPutDataRequest().setUrgent()
            Tasks.await(Wearable.getDataClient(app).putDataItem(req))
            if (nodes.isEmpty()) "Queued (watch not connected)" else "Sent to ${nodes.joinToString { it.displayName }}"
        }.getOrElse { Log.w(TAG, "watch push failed", it); "Wear OS unavailable: ${it.message}" }
    }
}
