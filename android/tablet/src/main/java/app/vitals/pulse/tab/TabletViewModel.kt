package app.vitals.pulse.tab

import android.app.Application
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.vitals.pulse.data.DayScore
import app.vitals.pulse.data.LaptopCompanion
import app.vitals.pulse.data.Snapshot
import app.vitals.pulse.engine.Insights
import app.vitals.pulse.sync.Found
import app.vitals.pulse.sync.PairLink
import app.vitals.pulse.ui.ChatMsg
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

data class TabState(
    val loading: Boolean = false,
    val days: List<DayScore> = emptyList(),
    val selected: Int = -1,
    val age: Int = 26,
    val updated: Long = 0,
    val phone: String = "Not paired",
    val laptop: String = "Not checked",
    val companionUrl: String = DEFAULT_COMPANION,
    val chat: List<ChatMsg> = emptyList(),
    val thinking: Boolean = false,
    val found: List<Found> = emptyList(),
    val searching: Boolean = false,
    val pairError: String? = null,
)

/** Laptop companion URL baked in at build time: `pulseCompanion=http://<tailscale-ip>:8787` in ~/.gradle/gradle.properties. */
val DEFAULT_COMPANION: String = BuildConfig.COMPANION_URL

/**
 * The tablet keeps no sources of its own: it pulls the phone's scored days over the pair-code
 * link (cached so it opens instantly) and sends coach questions to Claude on the laptop.
 */
class TabletViewModel(app: Application) : AndroidViewModel(app) {
    private val prefs = app.getSharedPreferences("pulse_tab", Context.MODE_PRIVATE)
    private val cache = File(app.filesDir, "snapshot.json")
    val link = PairLink(app, host = false)
    private val _state = MutableStateFlow(TabState(companionUrl = prefs.getString("companion", DEFAULT_COMPANION)!!))
    val state: StateFlow<TabState> = _state.asStateFlow()
    private var askJob: Job? = null

    init {
        Snapshot.fromJson(runCatching { cache.readText() }.getOrNull())?.let(::show)
        viewModelScope.launch {
            // Light pull every 10 minutes while open; the phone re-reads its own sources every 30.
            while (isActive) {
                sync(fresh = false)
                checkLaptop()
                delay(10 * 60_000L)
            }
        }
    }

    private fun show(s: Snapshot) = _state.update { st ->
        st.copy(
            days = s.days, age = s.age, updated = s.updated,
            selected = if (st.selected in s.days.indices && st.days.size == s.days.size) st.selected
            else s.days.indexOfLast { it.recovery != null || it.asleepH != null }.takeIf { it >= 0 } ?: s.days.lastIndex,
        )
    }

    /** [fresh] asks the phone to re-read Health Connect / Mobvoi / laptop first (slower). */
    fun sync(fresh: Boolean) = viewModelScope.launch {
        val peer = link.peers.value.firstOrNull()
        if (peer == null) { _state.update { it.copy(phone = "Not paired") }; return@launch }
        _state.update { it.copy(loading = true, phone = "Syncing with ${peer.name}…") }
        val json = link.fetch(fresh)
        val snap = Snapshot.fromJson(json)
        if (snap != null) {
            withContext(Dispatchers.IO) { runCatching { cache.writeText(json!!) } }
            show(snap)
            _state.update { it.copy(loading = false, phone = "${peer.name} · ${snap.days.size} days") }
        } else _state.update {
            it.copy(loading = false, phone = "${peer.name} unreachable at ${link.peers.value.firstOrNull()?.host}. Pulse open on the phone, same Wi-Fi or Tailscale?")
        }
    }

    /** Tailscale address first, then localhost for USB with `adb reverse tcp:8787 tcp:8787`. */
    private suspend fun laptop(): LaptopCompanion? =
        listOf(_state.value.companionUrl, "http://127.0.0.1:8787").distinct().map { LaptopCompanion(it) }.firstOrNull { it.reachable() }

    fun checkLaptop() = viewModelScope.launch {
        val c = laptop()
        _state.update { it.copy(laptop = if (c != null) "Connected · ${c.baseUrl.removePrefix("http://")}" else "Offline (laptop asleep or Tailscale off)") }
    }

    fun select(i: Int) = _state.update { it.copy(selected = i.coerceIn(0, it.days.lastIndex)) }

    fun setCompanion(url: String) {
        prefs.edit().putString("companion", url.trimEnd('/')).apply()
        _state.update { it.copy(companionUrl = url.trimEnd('/')) }
        checkLaptop()
    }

    fun discover() = viewModelScope.launch {
        _state.update { it.copy(searching = true, pairError = null) }
        val f = link.discover(2500)
        _state.update { it.copy(searching = false, found = f) }
    }

    /** Pairs with the phone at [host] (found on Wi-Fi, or typed: its Wi-Fi or Tailscale address). */
    fun pair(host: String, port: Int, code: String, done: () -> Unit) = viewModelScope.launch {
        _state.update { it.copy(pairError = null) }
        val err = link.pair(host.trim(), port, code)
        _state.update { it.copy(pairError = err) }
        if (err == null) { done(); sync(fresh = false) }
    }

    fun forgetPhone() {
        link.peers.value.firstOrNull()?.let { link.forget(it.id) }
        _state.update { it.copy(phone = "Not paired") }
    }

    fun setPhoneAddress(addr: String) { link.setPeerHost(addr); sync(fresh = false) }

    fun ask(question: String) {
        val s = _state.value
        if (question.isBlank() || s.days.isEmpty()) return
        askJob?.cancel()
        val hist = s.days.subList(0, (s.selected + 1).coerceAtLeast(1))
        val ctx = Insights.brief(hist.last(), hist) + "\n" + Insights.contextFor(hist, 30)
        _state.update { it.copy(chat = it.chat + ChatMsg(true, question) + ChatMsg(false, "", "Claude (laptop)"), thinking = true) }
        askJob = viewModelScope.launch {
            val answer = try {
                (laptop() ?: LaptopCompanion(s.companionUrl)).ask(question, ctx)
            } catch (e: Exception) {
                "Couldn't answer: ${e.message ?: e.javaClass.simpleName}\nIs the laptop on and Tailscale connected on this tablet?"
            }
            _state.update { st -> st.copy(chat = st.chat.dropLast(1) + ChatMsg(false, answer, "Claude (laptop)"), thinking = false) }
        }
    }
}
