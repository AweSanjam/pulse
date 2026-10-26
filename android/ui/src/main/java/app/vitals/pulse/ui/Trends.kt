package app.vitals.pulse.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import app.vitals.pulse.data.DayScore
import app.vitals.pulse.engine.Metric
import java.util.Locale
import kotlin.math.roundToInt

/** Recovery, strain and sleep bars plus vitals tiles over 7/30/60 days; every card opens a deep dive. */
@Composable
fun TrendsScreen(all: List<DayScore>, selected: Int, wide: Boolean, onOpen: (Metric, Int) -> Unit) {
    var range by rememberSaveable { mutableIntStateOf(30) }
    val days = all.subList(0, (selected + 1).coerceIn(1, all.size)).takeLast(range)
    val cols = if (wide) 3 else 2
    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(7, 30, 60).forEach { r -> FilterChip(range == r, { range = r }, { Text("${r}D") }) }
            }
        }
        item {
            val rec = days.mapNotNull { it.recovery }
            SectionCard(
                "Recovery", Stat.RecGreen, trailing = rec.takeIf { it.isNotEmpty() }?.let { "AVG ${it.average().roundToInt()}%" },
                onClick = { onOpen(Metric.RECOVERY, range) },
            ) {
                Bars(days.map { it.recovery?.toDouble() }, { Stat.recovery(it.roundToInt()) }, Modifier.fillMaxWidth().height(110.dp), max = 100.0)
                Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    LegendDot(Stat.RecGreen, "${rec.count { it >= 67 }} green")
                    LegendDot(Stat.RecYellow, "${rec.count { it in 34..66 }} yellow")
                    LegendDot(Stat.RecRed, "${rec.count { it < 34 }} red")
                }
            }
        }
        item {
            SectionCard(
                "Strain", Stat.Strain, trailing = "AVG ${String.format(Locale.US, "%.1f", days.map { it.strain }.average())}",
                onClick = { onOpen(Metric.STRAIN, range) },
            ) {
                Bars(days.map { it.strain }, { Stat.Strain }, Modifier.fillMaxWidth().height(100.dp), max = 21.0)
            }
        }
        item {
            val hrs = days.mapNotNull { d -> d.asleepH?.plus(d.napH) }
            SectionCard(
                "Sleep hours", Stat.Sleep, trailing = hrs.takeIf { it.isNotEmpty() }?.let { "AVG ${String.format(Locale.US, "%.1f", it.average())}h" },
                onClick = { onOpen(Metric.SLEEP, range) },
            ) {
                Bars(days.map { d -> d.asleepH?.plus(d.napH) }, { if (it >= 7) Stat.Sleep else Stat.Sleep.copy(alpha = 0.5f) },
                    Modifier.fillMaxWidth().height(100.dp), max = maxOf(11.0, hrs.maxOrNull() ?: 0.0), guide = 8.0)
            }
        }
        val tiles = listOf(Metric.HRV, Metric.RHR, Metric.RESP, Metric.SKIN, Metric.SPO2, Metric.STRESS, Metric.STEPS, Metric.ACTIVE)
        tiles.chunked(cols).forEach { row ->
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    row.forEach { m -> TrendTile(m, days, Modifier.weight(1f)) { onOpen(m, range) } }
                    repeat(cols - row.size) { androidx.compose.foundation.layout.Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

@Composable
private fun TrendTile(m: Metric, days: List<DayScore>, mod: Modifier, onClick: () -> Unit) {
    val v = days.map { m.of(it) }
    val nn = v.filterNotNull()
    MetricTile(
        m.title, m.format(nn.takeIf { it.isNotEmpty() }?.average()), "avg", Stat.of(m), mod,
        nn.takeIf { it.size > 1 }?.let { "range ${m.format(it.min())} – ${m.format(it.max())}" }, null, v, onClick,
    )
}

val Dim = Color.White.copy(alpha = 0.6f)
