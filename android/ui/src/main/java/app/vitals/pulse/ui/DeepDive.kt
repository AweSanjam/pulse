package app.vitals.pulse.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.vitals.pulse.data.DayScore
import app.vitals.pulse.engine.Analysis
import app.vitals.pulse.engine.Insight
import app.vitals.pulse.engine.Insights
import app.vitals.pulse.engine.Metric
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs

/** What a deep dive is showing; null = none open. */
sealed interface Dive {
    data class OfMetric(val metric: Metric, val range: Int = 30) : Dive
    data class OfInsight(val insight: Insight) : Dive
}

private val DAY = DateTimeFormatter.ofPattern("EEE MMM d")
private val SHORT = DateTimeFormatter.ofPattern("MMM d")

private val ABOUT = mapOf(
    Metric.RECOVERY to "How ready your body is to take on strain, from overnight HRV, resting HR, breathing rate, skin temperature and " +
        "sleep, each against your own 30-day baseline. 67%+ is green, 34–66% yellow, under 34% red.",
    Metric.STRAIN to "Cardiovascular load for the day on WHOOP's 0–21 scale: heart-rate training load (Banister TRIMP) above 30% of " +
        "heart-rate reserve, plus a walking term because the watch samples HR about every 10 minutes outside workouts.",
    Metric.SLEEP to "Time asleep including naps, against a need of 8h plus extra for yesterday's strain and carried sleep debt.",
    Metric.HRV to "The TicWatch doesn't expose raw HRV, so this is 100 minus Mobvoi's overnight stress score, which the watch derives " +
        "from HRV. Higher means a calmer nervous system. Compare it only with your own baseline.",
    Metric.RHR to "Lowest 30-minute average heart rate while asleep. A rise of 3–5 bpm over baseline often comes before illness, " +
        "or follows alcohol, late meals, heat or a hard day.",
    Metric.RESP to "Average breaths per minute overnight. Very stable night to night; a sustained rise of 1+ is an early illness sign.",
    Metric.SPO2 to "Blood oxygen saturation from the watch's overnight spot checks. 95–100% is typical; wrist readings are noisy.",
    Metric.SKIN to "Overnight wrist temperature against your baseline. Swings over about 0.7°C often track illness, cycle phase, " +
        "alcohol or room temperature.",
    Metric.STEPS to "Steps counted by the watch over the day. Steps above 3,000 also feed a small amount of strain.",
    Metric.ACTIVE to "Active calories the watch estimated beyond your resting burn.",
    Metric.STRESS to "Mobvoi's 0–100 daytime stress from HRV. Under 26 is rest, 26–39 low, 40–59 medium, 60+ high.",
)

/**
 * Full-screen deep dive on one stat: range chips, a large chart against baseline, summary stats,
 * what the numbers say (trend, link to recovery, load ratio...), and the day-by-day list.
 */
@Composable
fun MetricDeepDive(
    metric: Metric, all: List<DayScore>, selected: Int, initialRange: Int, wide: Boolean,
    onBack: () -> Unit, onAsk: ((String) -> Unit)? = null,
) {
    BackHandler(onBack = onBack)
    var range by remember { mutableIntStateOf(initialRange) }
    val days = all.subList(0, (selected + 1).coerceIn(1, all.size)).takeLast(range)
    val st = Analysis.stats(metric, days)
    val color = Stat.of(metric, st.latest)
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp, 4.dp, 16.dp, 32.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        item { DiveBar(metric.title, color, onBack) }
        item {
            Row(verticalAlignment = Alignment.Bottom) {
                Text(metric.format(st.latest), fontSize = 52.sp, fontWeight = FontWeight.Black, color = Color.White)
                Text(" ${metric.unit}", fontSize = 16.sp, color = Dim, modifier = Modifier.padding(bottom = 10.dp))
                Spacer(Modifier.weight(1f))
                st.baseline?.let {
                    Column(horizontalAlignment = Alignment.End, modifier = Modifier.padding(bottom = 8.dp)) {
                        Text("BASELINE", style = MaterialTheme.typography.labelSmall, color = Dim)
                        Text(metric.format(it), fontSize = 18.sp, fontWeight = FontWeight.Bold, color = color)
                    }
                }
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(7, 30, 60).forEach { r -> FilterChip(range == r, { range = r }, { Text("${r}D") }) }
            }
        }
        item {
            SectionCard("${range}-day trend", color, trailing = "${st.n} DAYS WITH DATA") {
                TrendChart(
                    days.map { metric.of(it) }, color, Modifier.fillMaxWidth().height(if (wide) 260.dp else 200.dp),
                    baseline = st.baseline, lo = if (metric == Metric.RECOVERY) 0.0 else null, hi = if (metric == Metric.RECOVERY) 100.0 else null,
                )
                Row(Modifier.fillMaxWidth().padding(top = 6.dp)) {
                    days.firstOrNull()?.let { Text(it.date.format(SHORT), fontSize = 11.sp, color = Dim) }
                    Spacer(Modifier.weight(1f))
                    Text("- - baseline   ○ high / low", fontSize = 11.sp, color = Dim)
                    Spacer(Modifier.weight(1f))
                    days.lastOrNull()?.let { Text(it.date.format(SHORT), fontSize = 11.sp, color = Dim) }
                }
            }
        }
        item {
            val cells: List<@Composable RowScope.() -> Unit> = listOf(
                { Stat2("Average", metric.format(st.avg), color) },
                { Stat2("Low", st.min?.let { "${metric.format(it.second)}\n${it.first.format(SHORT)}" } ?: "--", Color.White) },
                { Stat2("High", st.max?.let { "${metric.format(it.second)}\n${it.first.format(SHORT)}" } ?: "--", Color.White) },
                { Stat2("Per week", st.perWeek?.let { (if (it >= 0) "+" else "−") + String.format(Locale.US, "%.1f", abs(it)) } ?: "--", trendColor(metric, st.perWeek)) },
                { Stat2("Vs recovery", st.vsRecovery?.let { "r " + String.format(Locale.US, "%.2f", it) } ?: "--", Stat.RecGreen) },
            )
            SectionCard("Summary", color) {
                if (wide) Row { cells.forEach { it() } }
                else Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row { cells[0](); cells[1](); cells[2]() }
                    Row { cells[3](); cells[4](); Spacer(Modifier.weight(1f)) }
                }
            }
        }
        if (st.notes.isNotEmpty()) item {
            SectionCard("What it says", MaterialTheme.colorScheme.primary) {
                st.notes.forEach { n ->
                    Row(Modifier.padding(vertical = 4.dp)) {
                        Text("•", color = color, modifier = Modifier.width(16.dp))
                        Text(n, fontSize = 14.sp, color = Color.White, lineHeight = 20.sp)
                    }
                }
            }
        }
        if (metric == Metric.RECOVERY) days.lastOrNull()?.takeIf { it.contributors.isNotEmpty() }?.let { d ->
            item { SectionCard("Drivers on ${d.date.format(SHORT)}", color) { Analysis.drivers(d).forEach { (k, z) -> ZBar(k, z) } } }
        }
        ABOUT[metric]?.let { text ->
            item { SectionCard("About this stat", Color.White) { Text(text, fontSize = 13.sp, color = Color.White.copy(alpha = 0.75f), lineHeight = 19.sp) } }
        }
        if (onAsk != null) item {
            FilledTonalButton(
                { onAsk("Look at my ${metric.title.lowercase()} over the last $range days. What's driving it and what should I change?") },
                Modifier.fillMaxWidth().height(52.dp),
            ) { Icon(Icons.Rounded.AutoAwesome, null); Spacer(Modifier.width(8.dp)); Text("Ask the coach about this") }
        }
        item { Text("DAY BY DAY", style = MaterialTheme.typography.labelSmall, color = Dim, modifier = Modifier.padding(top = 4.dp)) }
        items(days.reversed()) { d ->
            val v = metric.of(d)
            Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(d.date.format(DAY), color = Color.White.copy(alpha = 0.8f), modifier = Modifier.weight(1f))
                val avg = st.avg
                if (v != null && avg != null) {
                    val dv = v - avg
                    Text(
                        (if (dv >= 0) "▲ " else "▼ ") + metric.format(abs(dv)).removePrefix("+"), fontSize = 12.sp,
                        color = metric.higherIsBetter?.let { if ((dv >= 0) == it) Stat.RecGreen else Stat.RecRed } ?: Dim,
                        modifier = Modifier.padding(end = 14.dp),
                    )
                }
                Text(metric.format(v), fontWeight = FontWeight.Bold, color = if (v == null) Dim else color, modifier = Modifier.width(64.dp))
            }
        }
    }
}

/** Deep dive on a coach note: the note, the stat behind it in context, and today's recovery drivers. */
@Composable
fun InsightDeepDive(
    insight: Insight, all: List<DayScore>, selected: Int, wide: Boolean,
    onBack: () -> Unit, onMetric: (Metric) -> Unit, onAsk: ((String) -> Unit)? = null,
) {
    BackHandler(onBack = onBack)
    val hist = all.subList(0, (selected + 1).coerceIn(1, all.size))
    val d = hist.last()
    val c = toneColor(insight.tone)
    val m = insight.metric
    val days = hist.takeLast(14)
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp, 4.dp, 16.dp, 32.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        item { DiveBar("Coach", c, onBack) }
        item {
            Column {
                Text(insight.title, fontSize = 28.sp, fontWeight = FontWeight.Black, color = Color.White, lineHeight = 32.sp)
                Spacer(Modifier.height(8.dp))
                Text(insight.body, fontSize = 15.sp, color = Color.White.copy(alpha = 0.8f), lineHeight = 22.sp)
            }
        }
        if (m != null) item {
            val st = Analysis.stats(m, days)
            SectionCard("${m.title} · last 14 days", Stat.of(m, st.latest), trailing = "OPEN", onClick = { onMetric(m) }) {
                TrendChart(days.map { m.of(it) }, Stat.of(m, st.latest), Modifier.fillMaxWidth().height(if (wide) 220.dp else 160.dp), baseline = st.baseline)
                st.notes.take(2).forEach { Text(it, fontSize = 13.sp, color = Color.White.copy(alpha = 0.75f), modifier = Modifier.padding(top = 8.dp)) }
            }
        }
        if (d.contributors.isNotEmpty()) item {
            SectionCard("Recovery drivers today", Stat.recovery(d.recovery), trailing = d.recovery?.let { "$it%" }) {
                Analysis.drivers(d).forEach { (k, z) -> ZBar(k, z) }
                Text("Bars are how far each signal sat from your 30-day baseline, in standard deviations.",
                    fontSize = 11.sp, color = Dim, modifier = Modifier.padding(top = 6.dp))
            }
        }
        val others = Insights.forDay(d, hist).filter { it.title != insight.title }
        if (others.isNotEmpty()) item {
            SectionCard("Also today", MaterialTheme.colorScheme.primary) { others.forEach { InsightRow(it) } }
        }
        if (onAsk != null) item {
            FilledTonalButton({ onAsk("${insight.title}. ${insight.body} Explain why, using my data, and what to do today.") }, Modifier.fillMaxWidth().height(52.dp)) {
                Icon(Icons.Rounded.AutoAwesome, null); Spacer(Modifier.width(8.dp)); Text("Ask the coach about this")
            }
        }
    }
}

@Composable
private fun DiveBar(title: String, color: Color, onBack: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        IconButton(onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") }
        Text(title.uppercase(), style = MaterialTheme.typography.titleMedium, color = color, fontWeight = FontWeight.Black)
    }
}

private fun trendColor(m: Metric, slope: Double?): Color {
    if (slope == null || m.higherIsBetter == null) return Color.White
    return if ((slope >= 0) == m.higherIsBetter) Stat.RecGreen else Stat.RecRed
}
