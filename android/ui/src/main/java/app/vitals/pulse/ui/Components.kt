package app.vitals.pulse.ui

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.ui.draw.clip
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.vitals.pulse.data.Sample
import app.vitals.pulse.data.SleepSession
import app.vitals.pulse.data.Stage

/** Animated score dial: sweeps in with a spring every time [key] (e.g. the selected day) changes. */
@Composable
fun ScoreRing(
    fraction: Float, color: Color, label: String, value: String, key: Any?,
    size: Dp = 108.dp, stroke: Dp = 10.dp, sub: String? = null,
) {
    val sweep = remember { Animatable(0f) }
    LaunchedEffect(key, fraction) {
        sweep.snapTo(0f)
        sweep.animateTo(fraction.coerceIn(0f, 1f), spring(dampingRatio = 0.75f, stiffness = Spring.StiffnessVeryLow))
    }
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(size), contentAlignment = Alignment.Center) {
            Canvas(Modifier.size(size)) {
                val sw = stroke.toPx()
                val inset = sw / 2
                val arc = Size(this.size.width - sw, this.size.height - sw)
                drawArc(color.copy(alpha = 0.14f), 0f, 360f, false, Offset(inset, inset), arc, style = Stroke(sw))
                // Rotate so the gradient's seam sits at 12 o'clock, where the arc starts.
                rotate(-90f) {
                    drawArc(
                        Brush.sweepGradient(listOf(color.copy(alpha = 0.55f), color, color)),
                        0f, 360f * sweep.value, false, Offset(inset, inset), arc, style = Stroke(sw, cap = StrokeCap.Round),
                    )
                }
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(value, fontSize = (size.value / 4.2).sp, fontWeight = FontWeight.Black, color = Color.White)
                sub?.let { Text(it, fontSize = 10.sp, color = Color.White.copy(alpha = 0.6f)) }
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(label, style = MaterialTheme.typography.labelSmall, color = color)
    }
}

@Composable
fun SectionCard(
    title: String, accent: Color, modifier: Modifier = Modifier, trailing: String? = null,
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Card(
        modifier.fillMaxWidth().animateContentSize(tween(350, easing = FastOutSlowInEasing))
            .then(if (onClick != null) Modifier.clip(RoundedCornerShape(24.dp)).clickable(onClick = onClick) else Modifier),
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
    ) {
        Column(Modifier.padding(18.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Canvas(Modifier.size(8.dp)) { drawCircle(accent) }
                Spacer(Modifier.width(8.dp))
                Text(title.uppercase(), style = MaterialTheme.typography.labelSmall, color = Color.White.copy(alpha = 0.75f))
                Spacer(Modifier.weight(1f))
                trailing?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = accent) }
                if (onClick != null) Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, Modifier.size(18.dp), tint = Color.White.copy(alpha = 0.4f))
            }
            Spacer(Modifier.height(12.dp))
            content()
        }
    }
}

/** Small metric tile with value, change vs baseline and a 14-day sparkline. */
@Composable
fun MetricTile(
    title: String, value: String, unit: String, color: Color, modifier: Modifier = Modifier,
    delta: String? = null, deltaGood: Boolean? = null, history: List<Double?> = emptyList(),
    onClick: (() -> Unit)? = null,
) {
    Card(
        modifier.then(if (onClick != null) Modifier.clip(RoundedCornerShape(20.dp)).clickable(onClick = onClick) else Modifier),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
    ) {
        Column(Modifier.padding(14.dp)) {
            Text(title.uppercase(), style = MaterialTheme.typography.labelSmall, color = color)
            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.Bottom) {
                Text(value, fontSize = 26.sp, fontWeight = FontWeight.Bold, color = Color.White)
                Spacer(Modifier.width(4.dp))
                Text(unit, fontSize = 12.sp, color = Color.White.copy(alpha = 0.55f), modifier = Modifier.padding(bottom = 4.dp))
            }
            delta?.let {
                val c = when (deltaGood) { true -> Stat.RecGreen; false -> Stat.RecRed; null -> Color.White.copy(alpha = 0.55f) }
                Text(it, fontSize = 11.sp, color = c)
            }
            if (history.count { it != null } >= 2) {
                Spacer(Modifier.height(8.dp))
                Sparkline(history, color, Modifier.fillMaxWidth().height(28.dp))
            }
        }
    }
}

@Composable
fun Sparkline(values: List<Double?>, color: Color, modifier: Modifier) {
    val reveal = remember { Animatable(0f) }
    LaunchedEffect(values) { reveal.snapTo(0f); reveal.animateTo(1f, tween(700, easing = FastOutSlowInEasing)) }
    Canvas(modifier) {
        val pts = values.withIndex().filter { it.value != null }
        if (pts.size < 2) return@Canvas
        val lo = pts.minOf { it.value!! }
        val hi = pts.maxOf { it.value!! }.let { if (it - lo < 1e-6) lo + 1 else it }
        val stepX = size.width / (values.size - 1).coerceAtLeast(1)
        fun p(i: Int, v: Double) = Offset(i * stepX, size.height - ((v - lo) / (hi - lo) * size.height * 0.9f + size.height * 0.05f).toFloat())
        val path = Path()
        pts.forEachIndexed { k, iv -> val o = p(iv.index, iv.value!!); if (k == 0) path.moveTo(o.x, o.y) else path.lineTo(o.x, o.y) }
        clipRect(right = size.width * reveal.value) {
            drawPath(path, color, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round))
            val last = pts.last()
            drawCircle(color, 3.dp.toPx(), p(last.index, last.value!!))
        }
    }
}

/** Sleep stages over the night, WHOOP/Garmin style: deep at the bottom, awake at the top. */
@Composable
fun Hypnogram(s: SleepSession, modifier: Modifier) {
    Canvas(modifier) {
        val total = (s.end - s.start).toFloat().coerceAtLeast(1f)
        val rowH = size.height / 4
        val row = mapOf(Stage.AWAKE to 0, Stage.REM to 1, Stage.LIGHT to 2, Stage.DEEP to 3)
        val col = mapOf(Stage.AWAKE to Stat.Awake, Stage.REM to Stat.Rem, Stage.LIGHT to Stat.Light, Stage.DEEP to Stat.Deep)
        val totals = s.totals
        if (s.stages.isEmpty() && totals != null) {
            // Totals only (no timeline from this source): one proportional stacked bar instead of a fake hypnogram.
            var x = 0f
            val sum = totals.sum().toFloat().coerceAtLeast(1f)
            for (st in listOf(Stage.DEEP, Stage.REM, Stage.LIGHT, Stage.AWAKE)) {
                val w = totals[st.totalIndex] / sum * size.width
                drawRoundRect(col.getValue(st), Offset(x, size.height * 0.3f), Size((w - 3f).coerceAtLeast(0f), size.height * 0.4f), CornerRadius(8f, 8f))
                x += w
            }
            return@Canvas
        }
        val spans = s.stages.ifEmpty { listOf(app.vitals.pulse.data.StageSpan(s.start, s.end, Stage.LIGHT)) }
        for (sp in spans) {
            val x = (sp.start - s.start) / total * size.width
            val w = ((sp.end - sp.start) / total * size.width).coerceAtLeast(1.5f)
            val r = row.getValue(sp.stage)
            drawRoundRect(col.getValue(sp.stage), Offset(x, r * rowH + rowH * 0.15f), Size(w, rowH * 0.7f), CornerRadius(4f, 4f))
        }
    }
}

/** Day heart-rate trace coloured by zone. */
@Composable
fun HrChart(hr: List<Sample>, hrMax: Double, dayStart: Long, modifier: Modifier) {
    val reveal = remember { Animatable(0f) }
    LaunchedEffect(hr) { reveal.snapTo(0f); reveal.animateTo(1f, tween(900, easing = FastOutSlowInEasing)) }
    Canvas(modifier) {
        if (hr.size < 2) return@Canvas
        val lo = 40.0
        val hi = maxOf(hr.maxOf { it.v }, 120.0)
        fun x(t: Long) = ((t - dayStart) / 86400f) * size.width
        fun y(v: Double) = size.height - ((v - lo) / (hi - lo) * size.height).toFloat()
        clipRect(right = size.width * reveal.value) {
            for (k in 1 until hr.size) {
                val a = hr[k - 1]
                val b = hr[k]
                if (b.t - a.t > 3600) continue
                val pct = b.v / hrMax
                val c = when { pct >= 0.9 -> Stat.Zones[4]; pct >= 0.8 -> Stat.Zones[3]; pct >= 0.7 -> Stat.Zones[2]; pct >= 0.6 -> Stat.Zones[1]; else -> Stat.Strain.copy(alpha = 0.7f) }
                drawLine(c, Offset(x(a.t), y(a.v)), Offset(x(b.t), y(b.v)), 2.dp.toPx(), cap = StrokeCap.Round)
            }
        }
    }
}

/** Vertical bars, e.g. stress through the day or recovery over 30 days. */
@Composable
fun Bars(values: List<Double?>, colorFor: (Double) -> Color, modifier: Modifier, max: Double? = null, guide: Double? = null) {
    val grow = remember { Animatable(0f) }
    LaunchedEffect(values) { grow.snapTo(0f); grow.animateTo(1f, spring(dampingRatio = 0.8f, stiffness = Spring.StiffnessLow)) }
    Canvas(modifier) {
        if (values.isEmpty()) return@Canvas
        val top = max ?: (values.filterNotNull().maxOrNull() ?: 1.0).coerceAtLeast(1e-6)
        val slot = size.width / values.size
        val w = (slot * 0.62f).coerceAtLeast(1.5f)
        values.forEachIndexed { i, v ->
            if (v == null) return@forEachIndexed
            val h = (v / top * size.height * grow.value).toFloat().coerceAtLeast(2f)
            drawRoundRect(colorFor(v), Offset(i * slot + (slot - w) / 2, size.height - h), Size(w, h), CornerRadius(w / 2, w / 2))
        }
        guide?.let {
            val y = size.height - (it / top * size.height).toFloat()
            drawLine(Color.White.copy(alpha = 0.3f), Offset(0f, y), Offset(size.width, y), 1.dp.toPx())
        }
    }
}

@Composable
fun LegendDot(color: Color, text: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Canvas(Modifier.size(8.dp)) { drawCircle(color) }
        Text(text, fontSize = 11.sp, color = Color.White.copy(alpha = 0.7f))
    }
}

/**
 * Line chart for a deep dive: one point per day, a dashed baseline, the range's high and low marked,
 * and the area under the line softly filled. Nulls leave gaps.
 */
@Composable
fun TrendChart(values: List<Double?>, color: Color, modifier: Modifier, baseline: Double? = null, lo: Double? = null, hi: Double? = null) {
    val reveal = remember { Animatable(0f) }
    LaunchedEffect(values) { reveal.snapTo(0f); reveal.animateTo(1f, tween(800, easing = FastOutSlowInEasing)) }
    Canvas(modifier) {
        val pts = values.withIndex().filter { it.value != null }.map { it.index to it.value!! }
        if (pts.isEmpty()) return@Canvas
        val all = pts.map { it.second } + listOfNotNull(baseline)
        val min = lo ?: all.min()
        val max = (hi ?: all.max()).let { if (it - min < 1e-6) min + 1 else it }
        val pad = 0.08f
        val stepX = if (values.size > 1) size.width / (values.size - 1) else size.width
        fun x(i: Int) = if (values.size > 1) i * stepX else size.width / 2
        fun y(v: Double) = size.height * (1 - pad) - ((v - min) / (max - min) * size.height * (1 - 2 * pad)).toFloat()
        // Gridlines.
        for (k in 0..3) {
            val gy = size.height * pad + k * size.height * (1 - 2 * pad) / 3
            drawLine(Color.White.copy(alpha = 0.06f), Offset(0f, gy), Offset(size.width, gy), 1.dp.toPx())
        }
        baseline?.let { b ->
            drawLine(
                Color.White.copy(alpha = 0.35f), Offset(0f, y(b)), Offset(size.width, y(b)), 1.dp.toPx(),
                pathEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(10f, 8f)),
            )
        }
        clipRect(right = size.width * reveal.value) {
            // Segments break across gaps of missing days.
            val runs = mutableListOf(mutableListOf<Pair<Int, Double>>())
            pts.forEachIndexed { k, p -> if (k > 0 && p.first - pts[k - 1].first > 1) runs += mutableListOf<Pair<Int, Double>>(); runs.last() += p }
            for (run in runs) {
                if (run.size >= 2) {
                    val line = Path()
                    run.forEachIndexed { k, (i, v) -> if (k == 0) line.moveTo(x(i), y(v)) else line.lineTo(x(i), y(v)) }
                    val fill = Path().apply {
                        addPath(line)
                        lineTo(x(run.last().first), size.height)
                        lineTo(x(run.first().first), size.height)
                        close()
                    }
                    drawPath(fill, Brush.verticalGradient(listOf(color.copy(alpha = 0.28f), Color.Transparent)))
                    drawPath(line, color, style = Stroke(2.5.dp.toPx(), cap = StrokeCap.Round))
                }
                run.forEach { (i, v) -> drawCircle(color, if (values.size > 40) 2.dp.toPx() else 3.5.dp.toPx(), Offset(x(i), y(v))) }
            }
            val top = pts.maxBy { it.second }
            val bottom = pts.minBy { it.second }
            drawCircle(Color.White, 5.dp.toPx(), Offset(x(top.first), y(top.second)), style = Stroke(2.dp.toPx()))
            drawCircle(Color.White.copy(alpha = 0.6f), 5.dp.toPx(), Offset(x(bottom.first), y(bottom.second)), style = Stroke(2.dp.toPx()))
        }
    }
}

/** Horizontal bar centred on zero, for recovery contributors (z-scores). */
@Composable
fun ZBar(label: String, z: Double, modifier: Modifier = Modifier) {
    val c = when { z >= 0.5 -> Stat.RecGreen; z <= -0.5 -> Stat.RecRed; else -> Stat.RecYellow }
    val grow = remember { Animatable(0f) }
    LaunchedEffect(z) { grow.snapTo(0f); grow.animateTo(1f, spring(dampingRatio = 0.7f, stiffness = Spring.StiffnessLow)) }
    Row(modifier.padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, fontSize = 13.sp, color = Color.White, modifier = Modifier.width(120.dp))
        Canvas(Modifier.weight(1f).height(12.dp)) {
            val mid = size.width / 2
            drawLine(Color.White.copy(alpha = 0.2f), Offset(mid, 0f), Offset(mid, size.height), 1.dp.toPx())
            val w = (z.coerceIn(-2.5, 2.5) / 2.5 * mid * grow.value).toFloat()
            val left = if (w >= 0) mid else mid + w
            drawRoundRect(c, Offset(left, 1f), Size(kotlin.math.abs(w).coerceAtLeast(3f), size.height - 2f), CornerRadius(6f, 6f))
        }
        Text(String.format(java.util.Locale.US, "%+.1f", z), fontSize = 12.sp, color = c, modifier = Modifier.width(44.dp).padding(start = 8.dp))
    }
}
