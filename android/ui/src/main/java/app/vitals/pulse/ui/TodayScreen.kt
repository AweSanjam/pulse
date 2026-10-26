package app.vitals.pulse.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.vitals.pulse.data.DayScore
import app.vitals.pulse.engine.Insight
import app.vitals.pulse.engine.Insights
import app.vitals.pulse.engine.Metric
import app.vitals.pulse.engine.Tone
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

internal fun f1(v: Double) = String.format(Locale.US, "%.1f", v)
internal fun hm(h: Double) = "${h.toInt()}:${String.format(Locale.US, "%02d", ((h % 1) * 60).roundToInt().coerceAtMost(59))}"

/** Taps on tiles, cards and coach notes open deep dives. */
class Open(val metric: (Metric) -> Unit = {}, val insight: (Insight) -> Unit = {})

/** Phone overview: date bar, then one scrolling column of everything for the selected day. */
@Composable
fun TodayScreen(days: List<DayScore>, selected: Int, wide: Boolean, age: Int, open: Open, onSelect: (Int) -> Unit) {
    val d = days.getOrNull(selected) ?: return
    Column(Modifier.fillMaxSize()) {
        DateBar(d.date, selected > 0, selected < days.lastIndex, { onSelect(selected - 1) }, { onSelect(selected + 1) })
        AnimatedContent(
            targetState = selected,
            transitionSpec = {
                val dir = if (targetState > initialState) 1 else -1
                (slideInHorizontally(tween(320)) { it / 5 * dir } + fadeIn(tween(320))) togetherWith
                    (slideOutHorizontally(tween(220)) { -it / 5 * dir } + fadeOut(tween(220)))
            },
            label = "day",
        ) { idx ->
            DayContent(days[idx], days.subList(0, idx + 1), wide, age, open)
        }
    }
}

@Composable
fun DateBar(date: LocalDate, canBack: Boolean, canFwd: Boolean, back: () -> Unit, fwd: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        FilledTonalIconButton(onClick = back, enabled = canBack) { Icon(Icons.AutoMirrored.Rounded.KeyboardArrowLeft, "Previous day") }
        Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
            val today = LocalDate.now()
            Text(
                when (date) { today -> "TODAY"; today.minusDays(1) -> "YESTERDAY"; else -> date.format(DateTimeFormatter.ofPattern("EEE, MMM d")).uppercase() },
                style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Black,
            )
        }
        FilledTonalIconButton(onClick = fwd, enabled = canFwd) { Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, "Next day") }
    }
}

@Composable
private fun DayContent(d: DayScore, hist: List<DayScore>, wide: Boolean, age: Int, open: Open) {
    val last14 = hist.takeLast(14)
    LazyColumn(
        contentPadding = PaddingValues(16.dp, 4.dp, 16.dp, 32.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item { Rings(d, open) }
        item { StrainTarget(d) }
        item { CoachCard(d, hist, open) }
        item { MetricGrid(d, last14, if (wide) 4 else 2, open) }
        item { SleepCard(d, last14) { open.metric(Metric.SLEEP) } }
        item { StrainCard(d, age) { open.metric(Metric.STRAIN) } }
        if (d.stressDay.isNotEmpty()) item { StressCard(d) { open.metric(Metric.STRESS) } }
    }
}

/** Today's rule-based coaching notes; each opens a deep dive on the stat behind it. */
@Composable
fun CoachCard(d: DayScore, hist: List<DayScore>, open: Open) {
    val insights = Insights.forDay(d, hist)
    if (insights.isEmpty()) return
    SectionCard("Coach", MaterialTheme.colorScheme.primary) {
        insights.forEach { InsightRow(it) { open.insight(it) } }
    }
}

@Composable
fun MetricGrid(d: DayScore, last14: List<DayScore>, cols: Int, open: Open) {
    val rows = metricTiles(d, last14, open).chunked(cols)
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        rows.forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                row.forEach { it(Modifier.weight(1f)) }
                repeat(cols - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun Rings(d: DayScore, open: Open) {
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.Bottom) {
        SleepRing(d, 100.dp, open)
        RecoveryRing(d, 132.dp, open)
        StrainRing(d, 100.dp, open)
    }
}

@Composable
fun SleepRing(d: DayScore, size: androidx.compose.ui.unit.Dp, open: Open) = Box(Modifier.clickable { open.metric(Metric.SLEEP) }) {
    ScoreRing((d.sleepPerf ?: 0) / 100f, Stat.Sleep, "SLEEP", d.sleepPerf?.let { "$it%" } ?: "--", d.date, size = size,
        stroke = size / 10, sub = d.asleepH?.let { hm(it + d.napH) })
}

@Composable
fun RecoveryRing(d: DayScore, size: androidx.compose.ui.unit.Dp, open: Open) = Box(Modifier.clickable { open.metric(Metric.RECOVERY) }) {
    ScoreRing((d.recovery ?: 0) / 100f, Stat.recovery(d.recovery), "RECOVERY", d.recovery?.let { "$it%" } ?: "--", d.date,
        size = size, stroke = size / 10)
}

@Composable
fun StrainRing(d: DayScore, size: androidx.compose.ui.unit.Dp, open: Open) = Box(Modifier.clickable { open.metric(Metric.STRAIN) }) {
    ScoreRing((d.strain / 21).toFloat(), Stat.Strain, "STRAIN", f1(d.strain), d.date, size = size, stroke = size / 10, sub = "of 21")
}

@Composable
fun StrainTarget(d: DayScore) {
    val t = Insights.strainTarget(d.recovery)
    Card(shape = RoundedCornerShape(20.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
        Column(Modifier.padding(16.dp)) {
            Row {
                Text("Strain target", color = Stat.Strain, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.weight(1f))
                Text("${t.start.toInt()} – ${t.endInclusive.toInt()}", color = Color.White, fontWeight = FontWeight.Bold)
            }
            Spacer(Modifier.height(10.dp))
            Box {
                LinearProgressIndicator(
                    progress = { (d.strain / 21).toFloat() }, modifier = Modifier.fillMaxWidth().height(8.dp),
                    color = Stat.Strain, trackColor = Stat.Strain.copy(alpha = 0.15f), drawStopIndicator = {},
                )
            }
            Text(Insights.recoveryZone(d.recovery), fontSize = 12.sp, color = Stat.recovery(d.recovery), modifier = Modifier.padding(top = 8.dp))
        }
    }
}

fun toneColor(tone: Tone) = when (tone) { Tone.GOOD -> Stat.RecGreen; Tone.WARN -> Stat.RecRed; Tone.NEUTRAL -> Stat.RecYellow }

@Composable
fun InsightRow(i: Insight, onClick: (() -> Unit)? = null) {
    val title = i.title
    val body = i.body
    val c = toneColor(i.tone)
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).padding(vertical = 6.dp),
    ) {
        Box(Modifier.width(3.dp).height(38.dp).padding(top = 2.dp)) { androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) { drawRect(c) } }
        Spacer(Modifier.width(10.dp))
        Column {
            Text(title, fontWeight = FontWeight.SemiBold, color = Color.White)
            Text(body, fontSize = 13.sp, color = Color.White.copy(alpha = 0.7f), lineHeight = 18.sp)
        }
    }
}

private fun metricTiles(d: DayScore, last: List<DayScore>, open: Open): List<@Composable (Modifier) -> Unit> {
    fun delta(v: Double?, base: Double?, unit: String, higherGood: Boolean): Pair<String?, Boolean?> {
        if (v == null || base == null) return null to null
        val x = v - base
        val sign = if (x >= 0) "▲" else "▼"
        return "$sign ${f1(kotlin.math.abs(x))}$unit vs baseline" to (if (kotlin.math.abs(x) < 0.05) null else (x > 0) == higherGood)
    }
    val out = mutableListOf<@Composable (Modifier) -> Unit>()
    out += { m ->
        val (t, g) = delta(d.hrvProxy, d.baselines["hrv"], "", true)
        MetricTile(if (d.hrvIsRmssd) "HRV" else "HRV index", d.hrvProxy?.roundToInt()?.toString() ?: "--", if (d.hrvIsRmssd) "ms" else "/100",
            Stat.Hrv, m, t, g, last.map { it.hrvProxy }, onClick = { open.metric(Metric.HRV) })
    }
    out += { m ->
        val (t, g) = delta(d.rhr, d.baselines["rhr"], "", false)
        MetricTile("Resting HR", d.rhr?.roundToInt()?.toString() ?: "--", "bpm", Stat.Rhr, m, t, g, last.map { it.rhr }, onClick = { open.metric(Metric.RHR) })
    }
    out += { m ->
        val (t, g) = delta(d.resp, d.baselines["resp"], "", false)
        MetricTile("Respiratory", d.resp?.let { f1(it) } ?: "--", "rpm", Stat.Resp, m, t, g, last.map { it.resp }, onClick = { open.metric(Metric.RESP) })
    }
    out += { m -> MetricTile("Blood oxygen", d.spo2?.roundToInt()?.toString() ?: "--", "%", Stat.Spo2, m, history = last.map { it.spo2 }, onClick = { open.metric(Metric.SPO2) }) }
    out += { m ->
        MetricTile("Skin temp", d.skinTempDev?.let { (if (it >= 0) "+" else "") + f1(it) } ?: "--", "°C", Stat.Temp, m,
            "vs your baseline", null, last.map { it.skinTempDev }, onClick = { open.metric(Metric.SKIN) })
    }
    out += { m -> MetricTile("Stress", d.stressAvg?.roundToInt()?.toString() ?: "--", "avg", Stat.Stress, m, "${d.stressHighMin} min high", null, last.map { it.stressAvg }, onClick = { open.metric(Metric.STRESS) }) }
    out += { m -> MetricTile("Steps", "%,d".format(d.steps), "", Stat.Steps, m, history = last.map { it.steps.toDouble() }, onClick = { open.metric(Metric.STEPS) }) }
    out += { m -> MetricTile("Active", d.activeKcal.toString(), "kcal", Stat.Kcal, m, history = last.map { it.activeKcal.toDouble() }, onClick = { open.metric(Metric.ACTIVE) }) }
    return out
}

@Composable
fun SleepCard(d: DayScore, last: List<DayScore>, onClick: (() -> Unit)? = null) {
    SectionCard("Sleep", Stat.Sleep, trailing = d.sleepPerf?.let { "$it% PERFORMANCE" }, onClick = onClick) {
        val s = d.sleep
        if (s == null) { Text("No sleep recorded for this day.", color = Color.White.copy(alpha = 0.6f)); return@SectionCard }
        val z = ZoneId.systemDefault()
        val fmt = DateTimeFormatter.ofPattern("h:mm a")
        Row {
            Stat2("Hours of sleep", hm(s.asleepH), Stat.Sleep)
            Stat2("Sleep need", hm(d.sleepNeedH), Color.White)
            Stat2("Bed → wake", java.time.Instant.ofEpochSecond(s.start).atZone(z).format(fmt) + "\n" +
                java.time.Instant.ofEpochSecond(s.end).atZone(z).format(fmt), Color.White)
        }
        Spacer(Modifier.height(14.dp))
        Hypnogram(s, Modifier.fillMaxWidth().height(90.dp))
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            LegendDot(Stat.Awake, "Awake ${(s.awakeS / 60)}m")
            LegendDot(Stat.Light, "Light ${(s.lightS / 60)}m")
            LegendDot(Stat.Rem, "REM ${(s.remS / 60)}m")
            LegendDot(Stat.Deep, "Deep ${(s.deepS / 60)}m")
        }
        Spacer(Modifier.height(14.dp))
        Row {
            Stat2("Efficiency", d.efficiency?.let { "${(it * 100).roundToInt()}%" } ?: "--", Stat.Sleep)
            Stat2("Restorative", d.restorativePct?.let { "${(it * 100).roundToInt()}%" } ?: "--", Stat.Rem)
            Stat2("Consistency", d.consistency?.let { "$it%" } ?: "--", Stat.Light)
        }
        if (d.napH > 0) Text("+ ${hm(d.napH)} of naps / split sleep", fontSize = 12.sp, color = Color.White.copy(alpha = 0.6f), modifier = Modifier.padding(top = 8.dp))
        Spacer(Modifier.height(14.dp))
        Text("LAST 14 NIGHTS vs NEED", style = MaterialTheme.typography.labelSmall, color = Color.White.copy(alpha = 0.5f))
        Spacer(Modifier.height(6.dp))
        Bars(last.map { it.asleepH?.plus(it.napH) }, { h -> if (h >= 7) Stat.Sleep else Stat.Sleep.copy(alpha = 0.5f) },
            Modifier.fillMaxWidth().height(64.dp), max = maxOf(11.0, last.maxOf { (it.asleepH ?: 0.0) + it.napH }), guide = d.sleepNeedH)
    }
}

@Composable
fun StrainCard(d: DayScore, age: Int, onClick: (() -> Unit)? = null) {
    val hrMax = 208 - 0.7 * age
    SectionCard("Strain", Stat.Strain, trailing = "${f1(d.strain)} / 21", onClick = onClick) {
        Row {
            Stat2("Max HR", d.maxHr?.toString() ?: "--", Stat.Rhr)
            Stat2("Training load", d.trimp.roundToInt().toString(), Stat.Strain)
            Stat2("Steps", "%,d".format(d.steps), Stat.Steps)
        }
        Spacer(Modifier.height(12.dp))
        val start = d.date.atStartOfDay(ZoneId.systemDefault()).toEpochSecond()
        HrChart(d.hrDay, hrMax, start, Modifier.fillMaxWidth().height(110.dp))
        Row(Modifier.fillMaxWidth()) {
            listOf("12a", "6a", "12p", "6p", "12a").forEachIndexed { i, l ->
                Text(l, fontSize = 10.sp, color = Color.White.copy(alpha = 0.4f))
                if (i < 4) Spacer(Modifier.weight(1f))
            }
        }
        Spacer(Modifier.height(12.dp))
        Text("HEART RATE ZONES", style = MaterialTheme.typography.labelSmall, color = Color.White.copy(alpha = 0.5f))
        val maxZ = (d.zoneMinutes.maxOrNull() ?: 1).coerceAtLeast(1)
        d.zoneMinutes.forEachIndexed { i, m ->
            Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Z${i + 1}", fontSize = 12.sp, color = Stat.Zones[i], modifier = Modifier.width(28.dp))
                LinearProgressIndicator(
                    progress = { m / maxZ.toFloat() }, modifier = Modifier.weight(1f).height(8.dp),
                    color = Stat.Zones[i], trackColor = Stat.Zones[i].copy(alpha = 0.12f), drawStopIndicator = {},
                )
                Text("${m}m", fontSize = 12.sp, color = Color.White.copy(alpha = 0.7f), modifier = Modifier.width(48.dp).padding(start = 8.dp))
            }
        }
        Text("Watch HR is sampled about every 10 min outside workouts, so zone times are estimates.",
            fontSize = 11.sp, color = Color.White.copy(alpha = 0.4f), modifier = Modifier.padding(top = 8.dp))
    }
}

@Composable
fun StressCard(d: DayScore, onClick: (() -> Unit)? = null) {
    SectionCard("Stress", Stat.Stress, trailing = d.stressAvg?.let { "AVG ${it.roundToInt()}" }, onClick = onClick) {
        Bars(d.stressDay.map { it.v }, { v ->
            when { v >= 60 -> Stat.RecRed; v >= 40 -> Stat.Stress; v >= 26 -> Stat.RecYellow; else -> Stat.Spo2 }
        }, Modifier.fillMaxWidth().height(80.dp), max = 100.0)
        Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            LegendDot(Stat.Spo2, "Rest"); LegendDot(Stat.RecYellow, "Low"); LegendDot(Stat.Stress, "Medium"); LegendDot(Stat.RecRed, "High")
        }
    }
}

@Composable
fun androidx.compose.foundation.layout.RowScope.Stat2(label: String, value: String, color: Color) {
    Column(Modifier.weight(1f)) {
        Text(label.uppercase(), style = MaterialTheme.typography.labelSmall, color = Color.White.copy(alpha = 0.5f))
        Text(value, fontSize = 18.sp, fontWeight = FontWeight.Bold, color = color, lineHeight = 20.sp)
    }
}
