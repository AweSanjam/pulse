package app.vitals.pulse.wear

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.wear.compose.foundation.lazy.TransformingLazyColumn
import androidx.wear.compose.foundation.lazy.rememberTransformingLazyColumnState
import androidx.wear.compose.foundation.pager.HorizontalPager
import androidx.wear.compose.foundation.pager.rememberPagerState
import androidx.wear.compose.material3.AppScaffold
import androidx.wear.compose.material3.ColorScheme
import androidx.wear.compose.material3.HorizontalPageIndicator
import androidx.wear.compose.material3.HorizontalPagerScaffold
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.MotionScheme
import androidx.wear.compose.material3.ScreenScaffold
import androidx.wear.compose.material3.Text
import androidx.wear.compose.material3.TimeText
import androidx.wear.compose.material3.dynamicColorScheme
import app.vitals.pulse.data.DayScore
import app.vitals.pulse.engine.Insights
import app.vitals.pulse.engine.Metric
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

/** Same per-stat colours as the phone and tablet. */
private object C {
    val Sleep = Color(0xFF8E9BFF)
    val Strain = Color(0xFF2FA8FF)
    val Green = Color(0xFF16EC06)
    val Yellow = Color(0xFFFFDE00)
    val Red = Color(0xFFFF2D3B)
    val Hrv = Color(0xFFB57BFF)
    val Rhr = Color(0xFFFF5C7A)
    val Resp = Color(0xFF3FE0C5)
    val Spo2 = Color(0xFF5BC8FF)
    val Temp = Color(0xFFFFA14A)
    val Steps = Color(0xFFB8F25C)
    val Kcal = Color(0xFFFFC145)
    val Deep = Color(0xFF5D4FE0)
    val Rem = Color(0xFF9C8CFF)
    val Light = Color(0xFFBFC6FF)
    val Awake = Color(0xFFFFB4A6)
    val Dim = Color.White.copy(alpha = 0.6f)
    val Card = Color(0xFF15191E)
    fun recovery(r: Int?) = when { r == null -> Color.Gray; r >= 67 -> Green; r >= 34 -> Yellow; else -> Red }
    fun of(m: Metric, v: Double? = null) = when (m) {
        Metric.RECOVERY -> recovery(v?.toInt()); Metric.STRAIN -> Strain; Metric.SLEEP -> Sleep; Metric.HRV -> Hrv
        Metric.RHR -> Rhr; Metric.RESP -> Resp; Metric.SPO2 -> Spo2; Metric.SKIN -> Temp; Metric.STEPS -> Steps
        Metric.ACTIVE -> Kcal; Metric.STRESS -> Temp
    }
}

private fun f1(v: Double) = String.format(Locale.US, "%.1f", v)
private fun hm(h: Double) = "${h.toInt()}h ${String.format(Locale.US, "%02d", ((h % 1) * 60).roundToInt().coerceAtMost(59))}m"

class WearActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WearStore.load(this)
        setContent { PulseWearTheme { WearApp() } }
    }

    override fun onStart() {
        super.onStart()
        WearStore.pull(this)
    }
}

@Composable
private fun PulseWearTheme(content: @Composable () -> Unit) {
    val scheme = dynamicColorScheme(LocalContext.current) ?: ColorScheme(primary = C.Strain, background = Color.Black, onBackground = Color.White)
    MaterialTheme(colorScheme = scheme, motionScheme = MotionScheme.expressive(), content = content)
}

@Composable
private fun WearApp() {
    val snap by WearStore.snap.collectAsStateWithLifecycle()
    val phone by WearStore.phone.collectAsStateWithLifecycle()
    val days = snap?.days.orEmpty()
    // The newest day with something scored; today often has no sleep yet in the early morning.
    val d = days.lastOrNull { it.recovery != null || it.asleepH != null } ?: days.lastOrNull()
    AppScaffold {
        if (d == null) {
            Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                Text("Open Pulse on your phone to send your data here.", textAlign = TextAlign.Center, color = C.Dim)
            }
            return@AppScaffold
        }
        val pager = rememberPagerState { 3 }
        HorizontalPagerScaffold(pager, pageIndicator = { HorizontalPageIndicator(pager) }) {
            HorizontalPager(pager) { page ->
                when (page) {
                    0 -> RingsPage(d, snap?.updated ?: 0, phone)
                    1 -> TodayPage(d)
                    else -> TrendsPage(days.takeLast(7))
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------- rings

/**
 * Apple-Watch-style activity rings hugging the round display: recovery outside, sleep in the
 * middle, strain inside. Each sweeps in with a spring, one after another.
 */
@Composable
private fun RingsPage(d: DayScore, updated: Long, phone: String?) {
    val rings = listOf(
        Triple((d.recovery ?: 0) / 100f, C.recovery(d.recovery), 0),
        Triple((d.sleepPerf ?: 0) / 100f, C.Sleep, 120),
        Triple((d.strain / 21).toFloat(), C.Strain, 240),
    )
    val sweeps = rings.map { remember { Animatable(0f) } }
    rings.forEachIndexed { i, (target, _, delayMs) ->
        LaunchedEffect(d.date, target) {
            sweeps[i].snapTo(0f)
            kotlinx.coroutines.delay(delayMs.toLong())
            sweeps[i].animateTo(target.coerceIn(0f, 1f), spring(dampingRatio = 0.7f, stiffness = Spring.StiffnessVeryLow))
        }
    }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val stroke = size.minDimension * 0.085f
            val gap = size.minDimension * 0.018f
            rings.forEachIndexed { i, (_, color, _) ->
                val inset = 3.dp.toPx() + stroke / 2 + i * (stroke + gap)
                val tl = Offset(inset, inset)
                val sz = Size(size.width - 2 * inset, size.height - 2 * inset)
                drawArc(color.copy(alpha = 0.18f), 0f, 360f, false, tl, sz, style = Stroke(stroke))
                rotate(-90f) {
                    drawArc(
                        Brush.sweepGradient(listOf(color.copy(alpha = 0.6f), color, color)),
                        0f, 360f * sweeps[i].value, false, tl, sz, style = Stroke(stroke, cap = StrokeCap.Round),
                    )
                }
            }
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(d.recovery?.let { "$it%" } ?: "--", fontSize = 30.sp, fontWeight = FontWeight.Black, color = C.recovery(d.recovery))
            Text("RECOVERY", fontSize = 9.sp, letterSpacing = 1.sp, color = C.Dim)
            Spacer(Modifier.height(4.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(d.sleepPerf?.let { "$it%" } ?: "--", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = C.Sleep)
                    Text("SLEEP", fontSize = 8.sp, color = C.Dim)
                }
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(f1(d.strain), fontSize = 13.sp, fontWeight = FontWeight.Bold, color = C.Strain)
                    Text("STRAIN", fontSize = 8.sp, color = C.Dim)
                }
            }
            Spacer(Modifier.height(3.dp))
            Text(
                (if (d.date == LocalDate.now()) "Today" else d.date.format(DateTimeFormatter.ofPattern("EEE d"))) +
                    if (phone == null && updated > 0) " · offline" else "",
                fontSize = 9.sp, color = C.Dim,
            )
        }
    }
}

// ---------------------------------------------------------------------------------------------- today

@Composable
private fun TodayPage(d: DayScore) {
    val state = rememberTransformingLazyColumnState()
    val target = Insights.strainTarget(d.recovery)
    ScreenScaffold(scrollState = state, contentPadding = PaddingValues(top = 28.dp, start = 10.dp, end = 10.dp, bottom = 36.dp), timeText = { TimeText() }) { pad ->
        TransformingLazyColumn(state = state, contentPadding = pad, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            item { Text("TODAY", fontSize = 11.sp, letterSpacing = 1.5.sp, color = C.Dim, modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center) }
            item {
                StatCard("Sleep", C.Sleep, d.asleepH?.let { hm(it + d.napH) } ?: "--", "of ${hm(d.sleepNeedH)} need · ${d.sleepPerf ?: "--"}%") {
                    d.sleep?.let { s ->
                        val tot = listOf(s.deepS to C.Deep, s.remS to C.Rem, s.lightS to C.Light, s.awakeS to C.Awake)
                        val sum = tot.sumOf { it.first }.coerceAtLeast(1).toFloat()
                        Canvas(Modifier.fillMaxWidth().height(8.dp).padding(top = 2.dp)) {
                            var x = 0f
                            tot.forEach { (secs, c) ->
                                val w = secs / sum * size.width
                                if (w > 1f) drawRoundRect(c, Offset(x, 0f), Size((w - 2f).coerceAtLeast(1f), size.height), CornerRadius(4f, 4f))
                                x += w
                            }
                        }
                        Text("Deep ${s.deepS / 60}m · REM ${s.remS / 60}m", fontSize = 10.sp, color = C.Dim)
                    }
                }
            }
            item {
                StatCard("Strain", C.Strain, f1(d.strain), "target ${target.start.toInt()}–${target.endInclusive.toInt()} · ${d.trimp.roundToInt()} load") {
                    Canvas(Modifier.fillMaxWidth().height(6.dp).padding(top = 2.dp)) {
                        drawRoundRect(C.Strain.copy(alpha = 0.18f), cornerRadius = CornerRadius(6f, 6f))
                        drawRoundRect(C.Strain, size = Size(size.width * (d.strain / 21).toFloat(), size.height), cornerRadius = CornerRadius(6f, 6f))
                    }
                }
            }
            item { Vital(Metric.HRV, d, "HRV index", d.baselines["hrv"]) }
            item { Vital(Metric.RHR, d, "Resting HR", d.baselines["rhr"]) }
            item { Vital(Metric.RESP, d, "Respiratory", d.baselines["resp"]) }
            item { Vital(Metric.SPO2, d, "Blood oxygen", null) }
            item { Vital(Metric.SKIN, d, "Skin temp", null) }
            item { Vital(Metric.STEPS, d, "Steps", null) }
            item { StatCard("Activity", C.Kcal, "${d.activeKcal}", "active kcal · max HR ${d.maxHr ?: "--"}") }
        }
    }
}

@Composable
private fun Vital(m: Metric, d: DayScore, title: String, base: Double?) {
    val v = m.of(d)
    val sub = when {
        v != null && base != null -> {
            val x = v - base
            "${if (x >= 0) "▲" else "▼"} ${f1(kotlin.math.abs(x))} vs baseline ${m.format(base)}"
        }
        m == Metric.SKIN -> "vs your baseline"
        else -> m.unit
    }
    StatCard(title, C.of(m), m.format(v) + if (m == Metric.HRV || m == Metric.STEPS || m == Metric.SKIN) "" else " ${m.unit}", sub)
}

@Composable
private fun StatCard(title: String, color: Color, value: String, sub: String, extra: @Composable () -> Unit = {}) {
    Column(Modifier.fillMaxWidth().background(C.Card, RoundedCornerShape(22.dp)).padding(horizontal = 14.dp, vertical = 9.dp)) {
        Text(title.uppercase(), fontSize = 10.sp, letterSpacing = 1.sp, color = color, fontWeight = FontWeight.SemiBold)
        Text(value, fontSize = 22.sp, fontWeight = FontWeight.Bold, color = Color.White)
        Text(sub, fontSize = 10.sp, color = C.Dim, maxLines = 2)
        extra()
    }
}

// ---------------------------------------------------------------------------------------------- trends

@Composable
private fun TrendsPage(week: List<DayScore>) {
    val state = rememberTransformingLazyColumnState()
    val metrics = listOf(Metric.RECOVERY, Metric.STRAIN, Metric.SLEEP, Metric.HRV, Metric.RHR, Metric.RESP, Metric.SKIN)
    ScreenScaffold(scrollState = state, contentPadding = PaddingValues(top = 28.dp, start = 10.dp, end = 10.dp, bottom = 36.dp), timeText = { TimeText() }) { pad ->
        TransformingLazyColumn(state = state, contentPadding = pad, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            item { Text("LAST 7 DAYS", fontSize = 11.sp, letterSpacing = 1.5.sp, color = C.Dim, modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center) }
            metrics.forEach { m -> item { TrendCard(m, week) } }
        }
    }
}

@Composable
private fun TrendCard(m: Metric, week: List<DayScore>) {
    val vals = week.map { m.of(it) }
    val nn = vals.filterNotNull()
    val avg = nn.takeIf { it.isNotEmpty() }?.average()
    val color = C.of(m, avg)
    val grow = remember { Animatable(0f) }
    LaunchedEffect(vals) { grow.snapTo(0f); grow.animateTo(1f, spring(dampingRatio = 0.75f, stiffness = Spring.StiffnessLow)) }
    Column(Modifier.fillMaxWidth().background(C.Card, RoundedCornerShape(22.dp)).padding(horizontal = 14.dp, vertical = 9.dp)) {
        Row(verticalAlignment = Alignment.Bottom) {
            Text(m.title.uppercase(), fontSize = 10.sp, letterSpacing = 1.sp, color = color, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            Text("avg ${m.format(avg)}", fontSize = 11.sp, color = Color.White, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.height(4.dp))
        Canvas(Modifier.fillMaxWidth().height(52.dp)) {
            if (nn.isEmpty()) return@Canvas
            // Skin temp is a ± deviation, so bars grow from a centre line.
            val signed = m == Metric.SKIN
            val lo = if (signed) -maxOf(0.5, nn.maxOf { kotlin.math.abs(it) }) else when (m) {
                Metric.RECOVERY -> 0.0; Metric.STRAIN -> 0.0; Metric.SLEEP -> 0.0
                else -> nn.min() - (nn.max() - nn.min()).coerceAtLeast(1.0) * 0.6
            }
            val hi = if (signed) -lo else when (m) { Metric.RECOVERY -> 100.0; Metric.STRAIN -> 21.0; Metric.SLEEP -> maxOf(10.0, nn.max()); else -> nn.max() }
            val slot = size.width / 7
            val w = slot * 0.4f
            val zeroY = if (signed) size.height / 2 else size.height
            vals.takeLast(7).forEachIndexed { i, v ->
                if (v == null) return@forEachIndexed
                val c = if (m == Metric.RECOVERY) C.recovery(v.toInt()) else color
                val x = i * slot + (slot - w) / 2
                if (signed) {
                    val h = (v / hi * size.height / 2 * grow.value).toFloat()
                    drawRoundRect(c, Offset(x, if (h >= 0) zeroY - h else zeroY), Size(w, kotlin.math.abs(h).coerceAtLeast(2f)), CornerRadius(w / 2, w / 2))
                } else {
                    val h = (((v - lo) / (hi - lo)).coerceIn(0.04, 1.0) * size.height * grow.value).toFloat()
                    drawRoundRect(c, Offset(x, size.height - h), Size(w, h), CornerRadius(w / 2, w / 2))
                }
            }
            if (signed) drawLine(Color.White.copy(alpha = 0.25f), Offset(0f, zeroY), Offset(size.width, zeroY), 1f)
        }
        Row(Modifier.fillMaxWidth().padding(top = 2.dp)) {
            week.takeLast(7).forEach { day ->
                Text(day.date.dayOfWeek.name.take(1), fontSize = 8.sp, color = C.Dim, modifier = Modifier.weight(1f), textAlign = TextAlign.Center)
            }
        }
    }
}
