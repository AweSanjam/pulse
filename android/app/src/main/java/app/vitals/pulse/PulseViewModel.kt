package app.vitals.pulse

import android.app.Application
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.vitals.pulse.ai.Coach
import app.vitals.pulse.data.DayScore
import app.vitals.pulse.data.LaptopCompanion
import app.vitals.pulse.engine.Insights
import app.vitals.pulse.ui.ChatMsg
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class UiState(
    val loading: Boolean = true,
    val days: List<DayScore> = emptyList(),
    val selected: Int = -1,
    val sources: Sources = Sources(),
    val hcNeedsPermission: Boolean = false,
    val chat: List<ChatMsg> = emptyList(),
    val thinking: Boolean = false,
    val useClaude: Boolean = false,
    val companionUrl: String = DEFAULT_COMPANION,
    val age: Int = 26,
)

class PulseViewModel(app: Application) : AndroidViewModel(app) {
    private val prefs = app.getSharedPreferences("pulse", Context.MODE_PRIVATE)
    val hc get() = PulseRepo.hc
    val link get() = PulseRepo.link
    val coach = Coach(app)
    private val _state = MutableStateFlow(
        UiState(companionUrl = PulseRepo.companionUrl, age = PulseRepo.age, useClaude = prefs.getBoolean("useClaude", false))
    )
    val state: StateFlow<UiState> = _state.asStateFlow()
    private var askJob: Job? = null

    init {
        viewModelScope.launch {
            PulseRepo.state.collect { r ->
                _state.update { s ->
                    s.copy(
                        loading = r.loading, days = r.days, sources = r.sources, hcNeedsPermission = r.hcNeedsPermission,
                        // Keep the chosen day across refreshes, unless it no longer exists.
                        selected = if (s.selected in r.days.indices && s.days.size == r.days.size) s.selected else lastScoredIndex(r.days),
                    )
                }
            }
        }
        refresh()
    }

    fun refresh() = viewModelScope.launch {
        PulseRepo.refresh(if (coach.installed) "Qwen2.5 1.5B ready" else "Model not installed")
    }

    private fun lastScoredIndex(days: List<DayScore>): Int {
        val i = days.indexOfLast { it.recovery != null || it.asleepH != null }
        return if (i >= 0) i else days.lastIndex
    }

    fun select(i: Int) = _state.update { it.copy(selected = i.coerceIn(0, it.days.lastIndex)) }

    fun setCompanion(url: String) {
        PulseRepo.setCompanion(url)
        _state.update { it.copy(companionUrl = url.trimEnd('/')) }
    }

    fun setAge(age: Int) {
        PulseRepo.setAge(age)
        _state.update { it.copy(age = age) }
        refresh()
    }

    fun setUseClaude(on: Boolean) {
        prefs.edit().putBoolean("useClaude", on).apply()
        _state.update { it.copy(useClaude = on) }
    }

    fun ask(question: String) {
        if (question.isBlank() || _state.value.days.isEmpty()) return
        askJob?.cancel()
        val s = _state.value
        val hist = s.days.subList(0, (s.selected + 1).coerceAtLeast(1))
        val ctx = Insights.brief(hist.last(), hist) + "\n" + Insights.contextFor(hist, if (s.useClaude) 30 else 7)
        _state.update { it.copy(chat = it.chat + ChatMsg(true, question), thinking = true) }
        askJob = viewModelScope.launch {
            val useClaude = s.useClaude || !coach.installed
            val via = if (useClaude) "Claude (laptop)" else "Qwen on-device"
            _state.update { it.copy(chat = it.chat + ChatMsg(false, "", via)) }
            fun put(text: String) = _state.update { st -> st.copy(chat = st.chat.dropLast(1) + ChatMsg(false, text, via)) }
            try {
                if (useClaude) put((PulseRepo.activeCompanion ?: LaptopCompanion(s.companionUrl)).ask(question, ctx))
                else coach.ask(question, ctx).collect { put(it) }
            } catch (e: Exception) {
                put("Couldn't answer: ${e.message ?: e.javaClass.simpleName}" +
                    if (useClaude) "\nIs the laptop on and Tailscale connected?" else "")
            } finally {
                _state.update { it.copy(thinking = false) }
            }
        }
    }

    override fun onCleared() = coach.close()
}
