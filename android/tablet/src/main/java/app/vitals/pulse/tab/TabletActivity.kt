package app.vitals.pulse.tab

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Insights
import androidx.compose.material.icons.rounded.MonitorHeart
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.vitals.pulse.engine.Insights
import app.vitals.pulse.sync.PairLink
import app.vitals.pulse.ui.ChatPane
import app.vitals.pulse.ui.Dim
import app.vitals.pulse.ui.Dive
import app.vitals.pulse.ui.InsightDeepDive
import app.vitals.pulse.ui.MetricDeepDive
import app.vitals.pulse.ui.Open
import app.vitals.pulse.ui.PulseTheme
import app.vitals.pulse.ui.SectionCard
import app.vitals.pulse.ui.Stat
import app.vitals.pulse.ui.TabletOverview
import app.vitals.pulse.ui.TrendsScreen

class TabletActivity : ComponentActivity() {
    private val vm: TabletViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent {
            PulseTheme {
                val s by vm.state.collectAsStateWithLifecycle()
                val peers by vm.link.peers.collectAsStateWithLifecycle()
                // First run: straight to pairing.
                var tab by rememberSaveable { mutableIntStateOf(if (peers.isEmpty() && s.days.isEmpty()) 3 else 0) }
                var dive by remember { mutableStateOf<Dive?>(null) }
                val open = Open(metric = { dive = Dive.OfMetric(it) }, insight = { dive = Dive.OfInsight(it) })
                val askFromDive: (String) -> Unit = { q -> dive = null; tab = 2; vm.ask(q) }
                val tabs = listOf(
                    "Overview" to Icons.Rounded.MonitorHeart, "Trends" to Icons.Rounded.Insights,
                    "Coach" to Icons.Rounded.AutoAwesome, "Sources" to Icons.Rounded.Tune,
                )
                Row(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
                    NavigationRail(containerColor = MaterialTheme.colorScheme.surfaceContainerLowest) {
                        Spacer(Modifier.height(12.dp))
                        tabs.forEachIndexed { i, (label, icon) ->
                            NavigationRailItem(tab == i, { tab = i; dive = null }, { Icon(icon, label) }, label = { Text(label) })
                        }
                    }
                    Column(Modifier.fillMaxSize()) {
                        Header(s)
                        PullToRefreshBox(isRefreshing = s.loading, onRefresh = { vm.sync(fresh = true) }, modifier = Modifier.weight(1f)) {
                            AnimatedContent(
                                dive to tab,
                                transitionSpec = {
                                    when {
                                        targetState.first != null && initialState.first == null -> slideInHorizontally { it / 3 } + fadeIn() togetherWith fadeOut()
                                        targetState.first == null && initialState.first != null -> fadeIn() togetherWith slideOutHorizontally { it / 3 } + fadeOut()
                                        else -> fadeIn(tween(250)) togetherWith fadeOut(tween(200))
                                    }
                                },
                                label = "screen",
                            ) { (dv, t) ->
                                when {
                                    s.days.isEmpty() && t != 3 -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                        if (s.loading) CircularProgressIndicator() else Text("No data yet. Pair with your phone in Sources.")
                                    }
                                    dv is Dive.OfMetric -> MetricDeepDive(dv.metric, s.days, s.selected, dv.range, true, { dive = null }, askFromDive)
                                    dv is Dive.OfInsight -> InsightDeepDive(dv.insight, s.days, s.selected, true, { dive = null },
                                        { dive = Dive.OfMetric(it) }, askFromDive)
                                    t == 0 -> TabletOverview(s.days, s.selected, s.age, open) { vm.select(it) }
                                    t == 1 -> TrendsScreen(s.days, s.selected, true) { m, r -> dive = Dive.OfMetric(m, r) }
                                    t == 2 -> ChatPane(
                                        s.chat, s.thinking,
                                        insights = s.days.getOrNull(s.selected)?.let { Insights.forDay(it, s.days.subList(0, s.selected + 1)) }.orEmpty(),
                                        emptyTitle = "Ask Claude about your data",
                                        emptyBody = "Questions go to Claude Code on your laptop over Tailscale, with your last 30 days as context. " +
                                            "Tap a note above for its deep dive.",
                                        onAsk = vm::ask, onInsight = { dive = Dive.OfInsight(it) },
                                        header = {
                                            Row(Modifier.padding(16.dp, 8.dp)) {
                                                AssistChip({ vm.checkLaptop() }, { Text("Claude · laptop  —  ${s.laptop}") })
                                            }
                                        },
                                    )
                                    else -> SourcesPane(s, vm)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Header(s: TabState) {
    Row(Modifier.padding(start = 20.dp, top = 12.dp, end = 20.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("PULSE", style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.weight(1f))
        Text(
            if (s.updated > 0) "Synced " + android.text.format.DateUtils.getRelativeTimeSpanString(s.updated) else "Not synced",
            style = MaterialTheme.typography.labelSmall,
        )
    }
}

@Composable
private fun SourcesPane(s: TabState, vm: TabletViewModel) {
    val peers by vm.link.peers.collectAsStateWithLifecycle()
    var url by remember(s.companionUrl) { mutableStateOf(s.companionUrl) }
    var pairHost by remember { mutableStateOf("") }
    var pairPort by remember { mutableIntStateOf(PairLink.TCP_PORT) }
    var pairName by remember { mutableStateOf<String?>(null) }
    var code by remember { mutableStateOf("") }
    val phone = peers.firstOrNull()
    var addr by remember(phone?.host) { mutableStateOf(phone?.host.orEmpty()) }
    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        item {
            SectionCard("Phone", Stat.Resp, trailing = if (phone == null) "NOT PAIRED" else "PAIRED") {
                Text(s.phone, color = Color.White)
                if (phone != null) {
                    Text("Everything here comes from Pulse on ${phone.name}. Pull down anywhere to have the phone re-read its sources.",
                        fontSize = 12.sp, color = Dim)
                    OutlinedTextField(addr, { addr = it }, Modifier.fillMaxWidth().padding(top = 8.dp), singleLine = true,
                        label = { Text("Phone address (Wi-Fi or Tailscale 100.x)") })
                    Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button({ vm.setPhoneAddress(addr) }) { Text("Save & sync") }
                        OutlinedButton({ vm.sync(fresh = true) }) { Text("Fresh sync") }
                        TextButton(vm::forgetPhone) { Text("Forget phone") }
                    }
                }
            }
        }
        if (phone == null) item {
            SectionCard("Pair with phone", Stat.Resp) {
                Text("1. On the phone: Pulse › Sources › Pair a tablet. It shows a 6-digit code and its addresses.", color = Color.White.copy(alpha = 0.85f))
                Text("2. Here: pick the phone (same Wi-Fi), or type its address (Tailscale works anywhere), then enter the code.",
                    color = Color.White.copy(alpha = 0.85f), modifier = Modifier.padding(top = 4.dp))
                Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedButton(vm::discover, enabled = !s.searching) { Icon(Icons.Rounded.PhoneAndroid, null); Spacer(Modifier.width(6.dp)); Text("Find phones on Wi-Fi") }
                    if (s.searching) CircularProgressIndicator(Modifier.padding(start = 12.dp).height(24.dp).width(24.dp))
                }
                s.found.forEach { f ->
                    Row(
                        Modifier.fillMaxWidth().clickable { pairHost = f.host; pairPort = f.port; pairName = f.name }.padding(vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Rounded.PhoneAndroid, null, tint = Stat.Resp)
                        Spacer(Modifier.width(10.dp))
                        Text(f.name, color = Color.White, fontWeight = if (pairName == f.name) FontWeight.Bold else FontWeight.Normal, modifier = Modifier.weight(1f))
                        Text(f.host, color = Dim)
                    }
                }
                if (!s.searching && s.found.isEmpty()) Text("No phones found yet. Different networks? Type the phone's address instead.",
                    fontSize = 12.sp, color = Dim, modifier = Modifier.padding(top = 6.dp))
                OutlinedTextField(pairHost, { pairHost = it; pairName = null; pairPort = PairLink.TCP_PORT }, Modifier.fillMaxWidth().padding(top = 8.dp),
                    singleLine = true, label = { Text("Phone address") })
                OutlinedTextField(code, { code = it.filter(Char::isDigit).take(6) }, Modifier.fillMaxWidth().padding(top = 8.dp), singleLine = true,
                    label = { Text("6-digit code") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword))
                s.pairError?.let { Text(it, color = Stat.RecRed, modifier = Modifier.padding(top = 6.dp)) }
                Button({ vm.pair(pairHost, pairPort, code) { code = "" } }, Modifier.padding(top = 10.dp), enabled = pairHost.isNotBlank() && code.length == 6) {
                    Text("Pair")
                }
            }
        }
        item {
            SectionCard("Laptop · Claude", Stat.Strain, trailing = "TAILSCALE") {
                Text(s.laptop, color = Color.White)
                Text("The coach on this tablet is Claude Code on your laptop. Turn Tailscale on here and keep the companion running.",
                    fontSize = 12.sp, color = Dim)
                OutlinedTextField(url, { url = it }, Modifier.fillMaxWidth().padding(top = 8.dp), singleLine = true, label = { Text("Companion URL") })
                OutlinedButton({ vm.setCompanion(url) }, Modifier.padding(top = 8.dp)) { Text("Save & check") }
            }
        }
    }
}
