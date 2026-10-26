package app.vitals.pulse.ui

import android.os.Build
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/** Each stat keeps its own colour across every screen, like WHOOP's sleep-blue / strain-blue / recovery traffic light. */
object Stat {
    val Sleep = Color(0xFF8E9BFF)
    val Strain = Color(0xFF2FA8FF)
    val RecGreen = Color(0xFF16EC06)
    val RecYellow = Color(0xFFFFDE00)
    val RecRed = Color(0xFFFF2D3B)
    val Hrv = Color(0xFFB57BFF)
    val Rhr = Color(0xFFFF5C7A)
    val Resp = Color(0xFF3FE0C5)
    val Spo2 = Color(0xFF5BC8FF)
    val Temp = Color(0xFFFFA14A)
    val Steps = Color(0xFFB8F25C)
    val Kcal = Color(0xFFFFC145)
    val Stress = Color(0xFFFF8A3D)
    val Deep = Color(0xFF5D4FE0)
    val Rem = Color(0xFF9C8CFF)
    val Light = Color(0xFFBFC6FF)
    val Awake = Color(0xFFFFB4A6)
    val Zones = listOf(Color(0xFF7CC8FF), Color(0xFF3FE07A), Color(0xFFFFDE00), Color(0xFFFF8A3D), Color(0xFFFF2D3B))

    /** The colour a metric keeps on every screen (recovery follows its zone). */
    fun of(m: app.vitals.pulse.engine.Metric, latest: Double? = null): Color = when (m) {
        app.vitals.pulse.engine.Metric.RECOVERY -> recovery(latest?.toInt() ?: 67)
        app.vitals.pulse.engine.Metric.STRAIN -> Strain
        app.vitals.pulse.engine.Metric.SLEEP -> Sleep
        app.vitals.pulse.engine.Metric.HRV -> Hrv
        app.vitals.pulse.engine.Metric.RHR -> Rhr
        app.vitals.pulse.engine.Metric.RESP -> Resp
        app.vitals.pulse.engine.Metric.SPO2 -> Spo2
        app.vitals.pulse.engine.Metric.SKIN -> Temp
        app.vitals.pulse.engine.Metric.STEPS -> Steps
        app.vitals.pulse.engine.Metric.ACTIVE -> Kcal
        app.vitals.pulse.engine.Metric.STRESS -> Stress
    }

    fun recovery(r: Int?) = when {
        r == null -> Color.Gray
        r >= 67 -> RecGreen
        r >= 34 -> RecYellow
        else -> RecRed
    }
}

private val Num = FontFamily.SansSerif

val PulseType = Typography(
    displayLarge = TextStyle(fontFamily = Num, fontWeight = FontWeight.Black, fontSize = 48.sp, letterSpacing = (-1).sp),
    displaySmall = TextStyle(fontFamily = Num, fontWeight = FontWeight.Bold, fontSize = 30.sp),
    headlineSmall = TextStyle(fontWeight = FontWeight.Bold, fontSize = 22.sp),
    titleMedium = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 16.sp, letterSpacing = 0.2.sp),
    labelSmall = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 11.sp, letterSpacing = 1.2.sp),
)

@Composable
fun PulseTheme(content: @Composable () -> Unit) {
    val ctx = LocalContext.current
    // Material You surfaces from the wallpaper, pushed darker so the stat colours pop like WHOOP's black UI.
    val base = if (Build.VERSION.SDK_INT >= 31) dynamicDarkColorScheme(ctx) else darkColorScheme()
    val scheme = base.copy(
        background = Color(0xFF07090B),
        surface = Color(0xFF07090B),
        surfaceContainerLowest = Color(0xFF0B0E11),
        surfaceContainerLow = Color(0xFF101418),
        surfaceContainer = Color(0xFF141A1F),
        surfaceContainerHigh = Color(0xFF1A2128),
    )
    MaterialTheme(colorScheme = scheme, typography = PulseType) {
        // Screens sit straight on the black window (no Surface), so text defaults to white here.
        androidx.compose.runtime.CompositionLocalProvider(androidx.compose.material3.LocalContentColor provides Color.White, content = content)
    }
}
