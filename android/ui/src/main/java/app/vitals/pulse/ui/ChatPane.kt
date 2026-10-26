package app.vitals.pulse.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material3.AssistChip
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.vitals.pulse.engine.Insight

data class ChatMsg(val fromUser: Boolean, val text: String, val via: String = "")

private val SUGGESTIONS = listOf(
    "Why is my recovery what it is today?",
    "How can I sleep better this week?",
    "Should I train hard today?",
    "What trends do you see in the last 2 weeks?",
)

/**
 * The coach tab: today's notes as tappable cards (each opens a deep dive), then the conversation.
 * [header] holds the model switch on the phone, the laptop status on the tablet.
 */
@Composable
fun ChatPane(
    chat: List<ChatMsg>, thinking: Boolean, insights: List<Insight>, emptyTitle: String, emptyBody: String,
    onAsk: (String) -> Unit, onInsight: (Insight) -> Unit, header: @Composable () -> Unit = {},
) {
    var input by remember { mutableStateOf("") }
    val list = rememberLazyListState()
    LaunchedEffect(chat.size, chat.lastOrNull()?.text?.length) { if (chat.isNotEmpty()) list.animateScrollToItem(chat.lastIndex) }
    Column(Modifier.fillMaxSize().imePadding()) {
        header()
        if (insights.isNotEmpty()) LazyRow(contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            items(insights) { InsightChip(it) { onInsight(it) } }
        }
        if (chat.isEmpty()) Column(Modifier.weight(1f).padding(24.dp), verticalArrangement = Arrangement.Center) {
            Text(emptyTitle, style = MaterialTheme.typography.headlineSmall)
            Text(emptyBody, color = Dim, modifier = Modifier.padding(top = 8.dp))
        } else LazyColumn(Modifier.weight(1f), state = list, contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            items(chat) { m ->
                AnimatedVisibility(true, enter = fadeIn() + slideInVertically { it / 3 }) {
                    Box(Modifier.fillMaxWidth(), contentAlignment = if (m.fromUser) Alignment.CenterEnd else Alignment.CenterStart) {
                        Column(
                            Modifier.widthIn(max = 640.dp)
                                .background(
                                    if (m.fromUser) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
                                    RoundedCornerShape(20.dp),
                                ).padding(14.dp),
                        ) {
                            if (!m.fromUser) Text(m.via.uppercase(), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                            Text(m.text.replace("**", "").ifEmpty { "…" }, color = Color.White, lineHeight = 20.sp)
                        }
                    }
                }
            }
        }
        if (thinking) LinearProgressIndicator(Modifier.fillMaxWidth())
        LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(SUGGESTIONS) { q -> AssistChip(onClick = { onAsk(q) }, label = { Text(q) }) }
        }
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                input, { input = it }, Modifier.weight(1f), placeholder = { Text("Ask your coach…") },
                shape = RoundedCornerShape(24.dp), maxLines = 4,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = { onAsk(input); input = "" }),
            )
            Spacer(Modifier.padding(4.dp))
            FilledIconButton(onClick = { onAsk(input); input = "" }, enabled = !thinking) { Icon(Icons.AutoMirrored.Rounded.Send, "Send") }
        }
    }
}

@Composable
private fun InsightChip(i: Insight, onClick: () -> Unit) {
    val c = toneColor(i.tone)
    Column(
        Modifier.width(220.dp).clip(RoundedCornerShape(18.dp)).background(MaterialTheme.colorScheme.surfaceContainer)
            .clickable(onClick = onClick).padding(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.width(3.dp).height(14.dp).background(c))
            Spacer(Modifier.width(8.dp))
            Text(i.title, fontWeight = FontWeight.SemiBold, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Text(i.body, fontSize = 12.sp, color = Dim, maxLines = 2, overflow = TextOverflow.Ellipsis, lineHeight = 16.sp, modifier = Modifier.padding(top = 4.dp))
    }
}
