package app.vitals.pulse

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Insights
import androidx.compose.material.icons.rounded.MonitorHeart
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.dp
import androidx.health.connect.client.PermissionController
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.vitals.pulse.data.Fitbit
import app.vitals.pulse.data.MobvoiLoginActivity
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import app.vitals.pulse.ui.CoachScreen
import app.vitals.pulse.ui.Dive
import app.vitals.pulse.ui.InsightDeepDive
import app.vitals.pulse.ui.MetricDeepDive
import app.vitals.pulse.ui.Open
import app.vitals.pulse.ui.PulseTheme
import app.vitals.pulse.ui.SourcesScreen
import app.vitals.pulse.ui.TabletOverview
import app.vitals.pulse.ui.TodayScreen
import app.vitals.pulse.ui.TrendsScreen

class MainActivity : ComponentActivity() {
    private val vm: PulseViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent {
            PulseTheme {
                val s by vm.state.collectAsStateWithLifecycle()
                var tab by rememberSaveable { mutableIntStateOf(0) }
                val hcLauncher = rememberLauncherForActivityResult(PermissionController.createRequestPermissionResultContract()) { vm.refresh() }
                val mobvoiLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { vm.refresh() }
                val wide = LocalConfiguration.current.screenWidthDp >= 700
                val tabs = listOf(
                    "Overview" to Icons.Rounded.MonitorHeart, "Trends" to Icons.Rounded.Insights,
                    "Coach" to Icons.Rounded.AutoAwesome, "Sources" to Icons.Rounded.Tune,
                )

                // Deep dive over the current tab (back returns to it).
                var dive by remember { mutableStateOf<Dive?>(null) }
                val open = Open(metric = { dive = Dive.OfMetric(it) }, insight = { dive = Dive.OfInsight(it) })
                val askFromDive: (String) -> Unit = { q -> dive = null; tab = 2; vm.ask(q) }

                val body: @androidx.compose.runtime.Composable (Modifier) -> Unit = { m ->
                    PullToRefreshBox(isRefreshing = s.loading && s.days.isNotEmpty(), onRefresh = { vm.refresh() }, modifier = m) {
                        AnimatedContent(
                            dive to tab,
                            transitionSpec = {
                                val into = targetState.first != null && initialState.first == null
                                val out = targetState.first == null && initialState.first != null
                                when {
                                    into -> slideInHorizontally { it / 3 } + fadeIn() togetherWith fadeOut()
                                    out -> fadeIn() togetherWith slideOutHorizontally { it / 3 } + fadeOut()
                                    else -> fadeIn(tween(250)) togetherWith fadeOut(tween(200))
                                }
                            },
                            label = "screen",
                        ) { (dv, t) ->
                            when {
                                s.days.isEmpty() && t != 3 -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                    if (s.loading) CircularProgressIndicator() else Text("No data yet. Open Sources to connect.")
                                }
                                dv is Dive.OfMetric -> MetricDeepDive(dv.metric, s.days, s.selected, dv.range, wide, { dive = null }, askFromDive)
                                dv is Dive.OfInsight -> InsightDeepDive(dv.insight, s.days, s.selected, wide, { dive = null },
                                    { dive = Dive.OfMetric(it) }, askFromDive)
                                t == 0 -> if (wide) TabletOverview(s.days, s.selected, s.age, open) { vm.select(it) }
                                    else TodayScreen(s.days, s.selected, wide, s.age, open) { vm.select(it) }
                                t == 1 -> TrendsScreen(s.days, s.selected, wide) { mt, r -> dive = Dive.OfMetric(mt, r) }
                                t == 2 -> CoachScreen(s, vm::ask, vm::setUseClaude) { dive = Dive.OfInsight(it) }
                                else -> SourcesScreen(
                                    s, vm.coach, vm.link,
                                    onGrantHc = { hcLauncher.launch(vm.hc.permissions) },
                                    onMobvoi = { mobvoiLauncher.launch(Intent(this@MainActivity, MobvoiLoginActivity::class.java)) },
                                    onRefresh = { vm.refresh() }, onCompanion = vm::setCompanion, onAge = vm::setAge,
                                    onFitbit = { id ->
                                        runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(Fitbit.authUrl(this@MainActivity, id)))) }
                                    },
                                    onFitbitDisconnect = { Fitbit.signOut(this@MainActivity); vm.refresh() },
                                    fitbitClientId = Fitbit.clientId(this@MainActivity),
                                    fitbitConnected = Fitbit.connected(this@MainActivity),
                                )
                            }
                        }
                    }
                }

                if (wide) {
                    Row(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
                        NavigationRail(containerColor = MaterialTheme.colorScheme.surfaceContainerLowest) {
                            Spacer(Modifier.height(12.dp))
                            tabs.forEachIndexed { i, (label, icon) ->
                                NavigationRailItem(tab == i, { tab = i; dive = null }, { Icon(icon, label) }, label = { Text(label) })
                            }
                        }
                        Column(Modifier.fillMaxSize()) { Header(); body(Modifier.weight(1f)) }
                    }
                } else {
                    Scaffold(
                        topBar = { Header(Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top))) },
                        bottomBar = {
                            NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainerLowest) {
                                tabs.forEachIndexed { i, (label, icon) ->
                                    NavigationBarItem(tab == i, { tab = i; dive = null }, { Icon(icon, label) }, label = { Text(label) })
                                }
                            }
                        },
                    ) { pad -> body(Modifier.padding(pad)) }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        // Pick up anything the Mobvoi app synced while we were in the background.
        if (vm.state.value.days.isNotEmpty()) vm.refresh()
    }
}

@androidx.compose.runtime.Composable
private fun Header(modifier: Modifier = Modifier) {
    Row(modifier.padding(start = 20.dp, top = 12.dp, end = 20.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("PULSE", style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.weight(1f))
        Text("Fitbit Air", style = MaterialTheme.typography.labelSmall)
    }
}
