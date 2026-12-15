package com.victorious.sms.ui.screens

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.victorious.comms.ArchiveSearch
import com.victorious.comms.Author
import com.victorious.comms.Direction
import com.victorious.comms.MatchMode
import com.victorious.comms.NoSemanticIndex
import com.victorious.comms.SearchDates
import com.victorious.comms.SearchFilter
import com.victorious.comms.SearchHit
import com.victorious.comms.SearchPage
import com.victorious.comms.Snippet
import com.victorious.comms.SynonymIndex
import com.victorious.sms.archive.ArchiveRuntime
import com.victorious.sms.ui.theme.Charcoal
import com.victorious.sms.ui.theme.CharcoalSurface
import com.victorious.sms.ui.theme.Cyan
import com.victorious.sms.ui.theme.Magenta
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.time.ZoneId
import java.util.Date

// Victorious Framework: archive search. A thin screen over ArchiveSearch (comms-core, unit-tested). Not run on a device.
// Nothing typed here is saved: the query and filters live only in this screen's memory.

internal enum class SearchWho(val label: String) { ANYONE("Anyone"), ME("Sent by me"), THEM("From them"), BOTS("Bot drafts") }
internal enum class SearchRange(val label: String, val days: Int?) {
    ANY("Any time", null), WEEK("7 days", 7), MONTH("30 days", 30), YEAR("1 year", 365), CUSTOM("Custom", null),
}

/** What the screen asks the search for. Kept out of the composable so it can be unit-tested. */
internal fun searchFilterFor(
    source: String?, who: SearchWho, range: SearchRange, fromText: String, toText: String, contact: String, now: Long, zone: ZoneId,
): SearchFilter {
    val from = when (range) { SearchRange.ANY -> null; SearchRange.CUSTOM -> SearchDates.startOfDay(fromText, zone); else -> SearchDates.lastDays(range.days!!, now, zone) }
    val to = if (range == SearchRange.CUSTOM) SearchDates.endExclusive(toText, zone) else null
    return SearchFilter(
        providers = setOfNotNull(source),
        authors = if (who == SearchWho.BOTS) setOf(Author.BOT_AUTO, Author.BOT_APPROVED) else emptySet(),
        direction = when (who) { SearchWho.ME -> Direction.OUT; SearchWho.THEM -> Direction.IN; else -> null },
        contact = contact.takeIf { it.isNotBlank() },
        fromTs = from, toTs = to,
    )
}

/** The snippet as styled text: matched words in cyan on a faint cyan wash. Plain text in, so message markup stays literal. */
internal fun highlightedSnippet(s: Snippet): AnnotatedString = buildAnnotatedString {
    append(s.text)
    s.highlights.forEach {
        val a = it.start.coerceIn(0, s.text.length); val b = it.end.coerceIn(0, s.text.length)
        if (b > a) addStyle(SpanStyle(color = Cyan, fontWeight = FontWeight.Bold, background = Cyan.copy(alpha = 0.14f)), a, b)
    }
}

@Composable
private fun Pill(label: String, selected: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(50)
    Text(
        label, fontSize = 13.sp,
        color = if (selected) Charcoal else MaterialTheme.colorScheme.onBackground,
        modifier = Modifier.clip(shape).background(if (selected) Cyan else CharcoalSurface)
            .border(1.dp, if (selected) Cyan else Magenta.copy(alpha = 0.5f), shape)
            .clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 6.dp),
    )
}

@Composable
private fun Note(text: String, color: androidx.compose.ui.graphics.Color = MaterialTheme.colorScheme.onBackground) {
    Text(text, color = color, fontSize = 13.sp, modifier = Modifier.padding(vertical = 2.dp))
}

@Composable
fun ArchiveSearchScreen(onOpen: (conversation: Long, message: Long) -> Unit, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val h = remember { ArchiveRuntime.get(ctx) }
    val prefs = remember { ctx.getSharedPreferences("archive_search", Context.MODE_PRIVATE) }
    var query by remember { mutableStateOf("") }
    var source by remember { mutableStateOf<String?>(null) }
    var who by remember { mutableStateOf(SearchWho.ANYONE) }
    var range by remember { mutableStateOf(SearchRange.ANY) }
    var fromText by remember { mutableStateOf("") }
    var toText by remember { mutableStateOf("") }
    var contact by remember { mutableStateOf("") }
    var anyWord by remember { mutableStateOf(false) }
    var related by remember { mutableStateOf(prefs.getBoolean("related_words", false)) }
    var sources by remember { mutableStateOf<List<String>>(emptyList()) }
    var page by remember { mutableStateOf<SearchPage?>(null) }
    var failed by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) { sources = withContext(Dispatchers.IO) { ArchiveSearch(h.archive).sources() } }
    LaunchedEffect(query, source, who, range, fromText, toText, contact, anyWord, related) {
        if (query.isBlank()) { page = null; failed = false; return@LaunchedEffect }
        delay(250) // search as you type, without a query per key press; a newer key press cancels this one
        val filter = searchFilterFor(source, who, range, fromText, toText, contact, System.currentTimeMillis(), ZoneId.systemDefault())
        val r = withContext(Dispatchers.IO) {
            runCatching {
                ArchiveSearch(h.archive, if (related) SynonymIndex() else NoSemanticIndex)
                    .search(query, filter, 50, if (anyWord) MatchMode.ANY else MatchMode.ALL)
            }
        }
        page = r.getOrNull(); failed = r.isFailure
    }

    val badDate = range == SearchRange.CUSTOM &&
        ((fromText.isNotBlank() && SearchDates.startOfDay(fromText, ZoneId.systemDefault()) == null) ||
            (toText.isNotBlank() && SearchDates.endExclusive(toText, ZoneId.systemDefault()) == null))

    LazyColumn(Modifier.fillMaxSize().background(Charcoal).safeDrawingPadding().padding(16.dp)) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onBack) { Text("‹ Back", color = Cyan) }
                Text("Search saved messages", color = Cyan, fontSize = 20.sp, fontWeight = FontWeight.Bold)
            }
            Note("Searches every saved conversation on this phone, imported or saved live. Nothing you type here is stored or sent anywhere.")
            OutlinedTextField(
                query, { query = it }, label = { Text("Search words") }, singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
            )
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Pill("All sources", source == null) { source = null }
                sources.forEach { s -> Pill(s, source.equals(s, ignoreCase = true)) { source = s } }
            }
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                SearchWho.entries.forEach { w -> Pill(w.label, who == w) { who = w } }
            }
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                SearchRange.entries.forEach { r -> Pill(r.label, range == r) { range = r } }
            }
            if (range == SearchRange.CUSTOM) {
                Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(fromText, { fromText = it }, label = { Text("From YYYY-MM-DD") }, singleLine = true, modifier = Modifier.weight(1f))
                    OutlinedTextField(toText, { toText = it }, label = { Text("To YYYY-MM-DD") }, singleLine = true, modifier = Modifier.weight(1f))
                }
                if (badDate) Note("Type dates like 2026-03-07. A date that is not recognised is ignored.", Magenta)
            }
            OutlinedTextField(
                contact, { contact = it }, label = { Text("Contact (name or number, optional)") }, singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
            )
            Row(Modifier.fillMaxWidth().clickable { anyWord = !anyWord }, verticalAlignment = Alignment.CenterVertically) {
                Switch(anyWord, null)
                Text("Match any word, not every word", color = MaterialTheme.colorScheme.onBackground, modifier = Modifier.padding(start = 12.dp, top = 6.dp, bottom = 6.dp))
            }
            Row(
                Modifier.fillMaxWidth().clickable { related = !related; prefs.edit().putBoolean("related_words", related).apply() },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Switch(related, null)
                Text("Also match related words (cancel finds postponed)", color = MaterialTheme.colorScheme.onBackground, modifier = Modifier.padding(start = 12.dp, top = 6.dp, bottom = 6.dp))
            }
            Note("Related words use a small built-in English list on this phone. Smarter search on your PC is not available yet.", Magenta)
            val p = page
            when {
                query.isBlank() -> Note("Type at least two letters. The last word also matches as you type.", Cyan)
                failed -> Note("Search could not run. Try different words.", MaterialTheme.colorScheme.error)
                p == null -> Note("Searching…", Cyan)
                p.hits.isEmpty() -> Note("No matches. Try fewer words or a wider date range.", Cyan)
                else -> {
                    Note("${p.hits.size} result${if (p.hits.size == 1) "" else "s"}, best match first${if (p.candidatesCapped) " (very many matches; the newest were ranked)" else ""}", Cyan)
                    if (p.relatedTerms.isNotEmpty()) Note("Also matched: ${p.relatedTerms.joinToString(", ")}", Magenta)
                }
            }
        }
        items(page?.hits.orEmpty(), key = { it.messageId }) { hit -> ResultCard(hit) { onOpen(hit.conversation, hit.messageId) } }
    }
}

@Composable
private fun ResultCard(hit: SearchHit, onClick: () -> Unit) {
    val shape = RoundedCornerShape(10.dp)
    Column(
        Modifier.fillMaxWidth().padding(top = 8.dp).clip(shape).background(CharcoalSurface)
            .border(1.dp, Cyan.copy(alpha = 0.25f), shape).clickable(onClick = onClick).padding(10.dp),
    ) {
        Text(hit.conversationTitle.ifBlank { "Conversation" }, color = MaterialTheme.colorScheme.onBackground, fontWeight = FontWeight.Bold)
        val who = if (hit.direction == Direction.OUT) "You" else hit.sender.ifBlank { "Them" }
        val stamp = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(hit.ts))
        Note("${hit.provider} · $who · $stamp${if (hit.origin == "live") "" else " · imported"}", Magenta)
        Text(highlightedSnippet(hit.snippet), color = MaterialTheme.colorScheme.onBackground, fontSize = 14.sp)
    }
}
