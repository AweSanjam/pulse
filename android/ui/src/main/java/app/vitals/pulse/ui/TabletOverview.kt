package app.vitals.pulse.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.vitals.pulse.data.DayScore
import app.vitals.pulse.engine.Metric
import kotlinx.coroutines.launch

private val PAGES = listOf("Coach", "Vitals", "Sleep", "Strain", "Stress")

/**
 * Tablet overview: the three rings stacked on the left, and on the right a swipeable area
 * (coach, vitals, sleep, strain, stress) for the selected day.
 */
@Composable
fun TabletOverview(days: List<DayScore>, selected: Int, age: Int, open: Open, onSelect: (Int) -> Unit) {
    val d = days.getOrNull(selected) ?: return
    val hist = days.subList(0, selected + 1)
    val pager = rememberPagerState { PAGES.size }
    val scope = rememberCoroutineScope()
    Row(Modifier.fillMaxSize()) {
        Column(
            Modifier.weight(0.4f).fillMaxHeight().verticalScroll(rememberScrollState()).padding(bottom = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            DateBar(d.date, selected > 0, selected < days.lastIndex, { onSelect(selected - 1) }, { onSelect(selected + 1) })
            AnimatedContent(selected, transitionSpec = { fadeIn(tween(300)) togetherWith fadeOut(tween(200)) }, label = "rings") { idx ->
                val day = days[idx]
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(18.dp)) {
                    RecoveryRing(day, 190.dp, open)
                    Row(horizontalArrangement = Arrangement.spacedBy(28.dp)) {
                        SleepRing(day, 128.dp, open)
                        StrainRing(day, 128.dp, open)
                    }
                    Column(Modifier.padding(horizontal = 16.dp)) { StrainTarget(day) }
                }
            }
        }
        Column(Modifier.weight(0.6f).fillMaxHeight()) {
            PrimaryScrollableTabRow(selectedTabIndex = pager.currentPage, containerColor = Color.Transparent, edgePadding = 8.dp) {
                PAGES.forEachIndexed { i, t ->
                    Tab(pager.currentPage == i, { scope.launch { pager.animateScrollToPage(i) } }, text = {
                        Text(t, fontWeight = if (pager.currentPage == i) FontWeight.Bold else FontWeight.Normal)
                    })
                }
            }
            HorizontalPager(pager, Modifier.weight(1f), beyondViewportPageCount = 1) { page ->
                val last14 = hist.takeLast(14)
                LazyColumn(contentPadding = PaddingValues(16.dp, 12.dp, 16.dp, 32.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    when (page) {
                        0 -> {
                            item { CoachCard(d, hist, open) }
                            item {
                                Text("Tap a note or ring for the deep dive. Swipe for vitals, sleep, strain and stress.",
                                    fontSize = 12.sp, color = Dim, modifier = Modifier.padding(horizontal = 4.dp))
                            }
                        }
                        1 -> item { MetricGrid(d, last14, 2, open) }
                        2 -> item { SleepCard(d, last14) { open.metric(Metric.SLEEP) } }
                        3 -> item { StrainCard(d, age) { open.metric(Metric.STRAIN) } }
                        else -> item {
                            if (d.stressDay.isNotEmpty()) StressCard(d) { open.metric(Metric.STRESS) }
                            else Text("No stress readings for this day.", color = Dim, modifier = Modifier.fillMaxWidth().padding(24.dp),
                                style = MaterialTheme.typography.bodyLarge)
                        }
                    }
                }
            }
        }
    }
}
