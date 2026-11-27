package app.vitals.pulse.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.vitals.pulse.UiState
import app.vitals.pulse.ai.Coach
import app.vitals.pulse.engine.Insight
import app.vitals.pulse.engine.Insights
import app.vitals.pulse.sync.PairLink
import java.net.Inet4Address
import java.net.NetworkInterface

@Composable
fun CoachScreen(s: UiState, onAsk: (String) -> Unit, onToggleClaude: (Boolean) -> Unit, onInsight: (Insight) -> Unit) {
    val d = s.days.getOrNull(s.selected)
    ChatPane(
        s.chat, s.thinking,
        insights = d?.let { Insights.forDay(it, s.days.subList(0, s.selected + 1)) }.orEmpty(),
        emptyTitle = "Ask about your data",
        emptyBody = if (s.useClaude) "Answers come from Claude Code on your laptop over Tailscale. Slower, deeper analysis."
        else "Answers run on this phone with Qwen2.5 1.5B. Private and offline; best for quick questions. Tap a note above for its deep dive.",
        onAsk = onAsk, onInsight = onInsight,
        header = {
            Row(Modifier.padding(16.dp, 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(!s.useClaude, { onToggleClaude(false) }, { Text("Qwen · on-device") })
                FilterChip(s.useClaude, { onToggleClaude(true) }, { Text("Claude · laptop") })
            }
        },
    )
}

/** This phone's IPv4 addresses a tablet can reach: Wi-Fi first, then Tailscale (100.x). */
private fun myAddresses(): List<String> = runCatching {
    NetworkInterface.getNetworkInterfaces().toList().filter { it.isUp && !it.isLoopback }
        .flatMap { i -> i.inetAddresses.toList().filterIsInstance<Inet4Address>().map { i.name to it.hostAddress!! } }
        .sortedBy { (name, ip) -> if (ip.startsWith("100.")) 1 else if (name.startsWith("wlan")) 0 else 2 }
        .map { (name, ip) -> if (ip.startsWith("100.")) "$ip (Tailscale)" else "$ip ($name)" }
}.getOrDefault(emptyList())

@Composable
fun SourcesScreen(
    s: UiState, coach: Coach, link: PairLink, onGrantHc: () -> Unit, onMobvoi: () -> Unit, onRefresh: () -> Unit,
    onCompanion: (String) -> Unit, onAge: (Int) -> Unit,
    onFitbit: (String) -> Unit, onFitbitDisconnect: () -> Unit, fitbitClientId: String, fitbitConnected: Boolean,
) {
    var url by remember(s.companionUrl) { mutableStateOf(s.companionUrl) }
    var age by remember(s.age) { mutableStateOf(s.age.toString()) }
    var pairing by remember { mutableStateOf(false) }
    val peers by link.peers.collectAsStateWithLifecycle()
    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        item {
            SectionCard("Health Connect", Stat.RecGreen, trailing = "ON PHONE") {
                Text(s.sources.healthConnect, color = Color.White)
                Text("Heart rate, sleep stages, SpO2, steps and workouts that the Mobvoi app writes.", fontSize = 12.sp, color = Dim)
                if (s.hcNeedsPermission) Button(onGrantHc, Modifier.padding(top = 8.dp)) { Text("Grant access") }
                else OutlinedButton(onGrantHc, Modifier.padding(top = 8.dp)) { Text("Review access (incl. background)") }
            }
        }
        item {
            SectionCard("Mobvoi cloud", Stat.Stress, trailing = "OPTIONAL") {
                Text(s.sources.mobvoi, color = Color.White)
                Text("Adds stress (HRV-based), skin temperature and breathing rate. Uses Mobvoi email + password (Google-only accounts: set one via Forgot password).", fontSize = 12.sp, color = Dim)
                OutlinedButton(onMobvoi, Modifier.padding(top = 8.dp)) { Text("Connect Mobvoi account") }
            }
        }
        item {
            var clientId by remember(fitbitClientId) { mutableStateOf(fitbitClientId) }
            SectionCard("Fitbit Air", Stat.Hrv, trailing = if (fitbitConnected) "CONNECTED" else "CONNECT") {
                Text(s.sources.fitbit, color = Color.White)
                Text("Sleep, HRV, SpO2, breathing rate, steps and workouts (including Fitbit GPS runs) straight from the Fitbit Web API — no Google Health app.", fontSize = 12.sp, color = Dim)
                Text("Register a free Personal app at dev.fitbit.com (redirect URL pulse://fitbit/callback), then paste its OAuth 2.0 Client ID here and tap Connect.", fontSize = 12.sp, color = Dim, modifier = Modifier.padding(top = 6.dp))
                OutlinedTextField(clientId, { clientId = it.trim() }, Modifier.fillMaxWidth().padding(top = 8.dp), singleLine = true, label = { Text("Fitbit OAuth Client ID") })
                Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button({ if (clientId.isNotBlank()) onFitbit(clientId) }) { Text(if (fitbitConnected) "Reconnect" else "Connect Fitbit") }
                    if (fitbitConnected) OutlinedButton(onFitbitDisconnect) { Text("Disconnect") }
                }
            }
        }
        item {
            SectionCard("Tablet", Stat.Resp, trailing = if (peers.isEmpty()) "NOT PAIRED" else "${peers.size} PAIRED") {
                peers.forEach { p ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column2(p.name, if (p.seen > 0) "Last pulled " + android.text.format.DateUtils.getRelativeTimeSpanString(p.seen) else "Never pulled")
                        TextButton({ link.forget(p.id) }) { Text("Forget") }
                    }
                }
                Text("The tablet pulls everything from this phone with a pair code, on the same Wi-Fi or over Tailscale.", fontSize = 12.sp, color = Dim)
                Button({ pairing = true }, Modifier.padding(top = 8.dp)) { Text("Pair a tablet") }
            }
        }
        item {
            SectionCard("Laptop companion", Stat.Strain, trailing = "TAILSCALE") {
                Text(s.sources.companion, color = Color.White)
                Text("Serves the Mobvoi dashboard export and answers with Claude.", fontSize = 12.sp, color = Dim)
                OutlinedTextField(url, { url = it }, Modifier.fillMaxWidth().padding(top = 8.dp), singleLine = true, label = { Text("Companion URL") })
                OutlinedButton({ onCompanion(url); onRefresh() }, Modifier.padding(top = 8.dp)) { Text("Save & reconnect") }
            }
        }
        item {
            SectionCard("On-device coach", Stat.Hrv, trailing = "QWEN 2.5") {
                Text(s.sources.model, color = Color.White)
                Text("Model file: ${coach.modelFile.absolutePath}", fontSize = 12.sp, color = Dim)
            }
        }
        item {
            SectionCard("Profile", Stat.Rhr) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(age, { age = it.filter(Char::isDigit).take(2) }, Modifier.weight(1f), singleLine = true,
                        label = { Text("Age (sets max heart rate)") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                    Spacer(Modifier.padding(4.dp))
                    OutlinedButton({ age.toIntOrNull()?.let(onAge) }) { Text("Save") }
                }
            }
        }
        item {
            SectionCard("How scores work", MaterialTheme.colorScheme.primary) {
                Text(
                    "Recovery: overnight HRV (or Mobvoi's HRV-based stress), resting HR, breathing rate, skin temperature and sleep " +
                        "performance, each compared with your own 30-day baseline.\n\nStrain: heart-rate training load (Banister TRIMP) " +
                        "on a 0–21 scale, plus a walking term because the watch samples HR every ~10 min.\n\nSleep need: 8h + " +
                        "yesterday's strain + carried sleep debt − naps.",
                    fontSize = 13.sp, color = Color.White.copy(alpha = 0.75f), lineHeight = 19.sp,
                )
            }
        }
        item { Button(onRefresh, Modifier.fillMaxWidth().height(52.dp)) { Text("Sync now", fontWeight = FontWeight.Bold) } }
    }
    if (pairing) PairDialog(link) { pairing = false }
}

@Composable
private fun androidx.compose.foundation.layout.RowScope.Column2(title: String, sub: String) {
    androidx.compose.foundation.layout.Column(Modifier.weight(1f)) {
        Text(title, color = Color.White, fontWeight = FontWeight.SemiBold)
        Text(sub, fontSize = 12.sp, color = Dim)
    }
}

/** Shows a 6-digit code for the tablet to enter, plus the addresses it can use to reach this phone. */
@Composable
private fun PairDialog(link: PairLink, onDone: () -> Unit) {
    val code by link.code.collectAsStateWithLifecycle()
    val start = remember { link.peers.value.size }
    val peers by link.peers.collectAsStateWithLifecycle()
    DisposableEffect(Unit) {
        link.startShowingCode()
        onDispose { link.stopShowingCode() }
    }
    val paired = peers.size > start
    AlertDialog(
        onDismissRequest = onDone,
        confirmButton = { TextButton(onDone) { Text(if (paired) "Done" else "Cancel") } },
        title = { Text(if (paired) "Paired with ${peers.last().name}" else "Pair a tablet") },
        text = {
            androidx.compose.foundation.layout.Column {
                if (!paired) {
                    Text("On the tablet, open Pulse › Sources › Pair with phone, pick this phone (or type an address below) and enter:", color = Dim)
                    Text(code?.chunked(3)?.joinToString(" ") ?: "------", fontSize = 44.sp, fontWeight = FontWeight.Black,
                        color = Stat.Resp, modifier = Modifier.padding(vertical = 12.dp))
                    Text("THIS PHONE'S ADDRESSES", style = MaterialTheme.typography.labelSmall, color = Dim)
                    myAddresses().forEach { Text(it, color = Color.White) }
                } else Text("The tablet will pull your data from now on. Keep Pulse installed on this phone; it serves in the background.", color = Dim)
            }
        },
    )
}
