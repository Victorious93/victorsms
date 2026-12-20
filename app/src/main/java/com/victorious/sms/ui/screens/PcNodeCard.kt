package com.victorious.sms.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.victorious.sms.assist.CapabilityState
import com.victorious.sms.assist.DraftQueueSummary
import com.victorious.sms.assist.PcNodeInfo
import com.victorious.sms.assist.PcNodeProbe
import com.victorious.sms.assist.PcNodeStatus
import com.victorious.sms.assist.PcProbeResult
import com.victorious.sms.assist.PcProbeRow
import com.victorious.sms.assist.PcSettings
import com.victorious.sms.bridge.DraftReview
import com.victorious.sms.ui.theme.Cyan
import com.victorious.sms.ui.theme.Magenta
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private fun badge(label: String, state: CapabilityState, extra: String = ""): String {
    val word = when (state) {
        CapabilityState.READY -> "Ready"
        CapabilityState.NOT_READY -> "Not ready"
        CapabilityState.OFF -> "Off"
        CapabilityState.UNKNOWN -> "Unknown"
    }
    return label + ": " + word + (if (extra.isNotEmpty()) " (" + extra + ")" else "")
}

@Composable
private fun Badge(label: String, state: CapabilityState, extra: String = "") {
    Text(badge(label, state, extra), color = if (state == CapabilityState.READY) Cyan else Magenta, fontSize = 13.sp)
}

/** PC node status and discovery. Contacts the PC only when the owner taps "Check PC node". Read-only. */
@Composable
internal fun PcNodeCard(s: PcSettings) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val onBg = MaterialTheme.colorScheme.onBackground
    var candidates by remember { mutableStateOf(s.nodeCandidates) }
    var checking by remember { mutableStateOf(false) }
    var rows by remember { mutableStateOf<List<PcProbeRow>>(emptyList()) }
    var queue by remember { mutableStateOf<DraftQueueSummary?>(null) }

    suspend fun refreshQueue() {
        queue = withContext(Dispatchers.IO) {
            runCatching { DraftReview.ensureLoaded(ctx); DraftQueueSummary.current() }.getOrNull()
        }
    }
    LaunchedEffect(Unit) { refreshQueue() }

    Text("PC node status", color = Cyan, fontWeight = FontWeight.SemiBold)
    Text(
        "Checks only the addresses below, and only when you tap Check PC node. Nothing is scanned in the background, nothing is sent, and drafts are never approved from here.",
        color = onBg, fontSize = 12.sp,
    )
    OutlinedTextField(
        candidates,
        { candidates = it; s.nodeCandidates = it },
        label = { Text("Other PC addresses to check (optional, one per line)") },
        modifier = Modifier.fillMaxWidth(),
    )
    Button(enabled = !checking && (s.llmUrl.isNotBlank() || candidates.isNotBlank()), onClick = {
        checking = true
        rows = emptyList()
        val configured = PcNodeStatus.normalizeUrl(s.llmUrl)
        val list = PcNodeStatus.targets(s.llmUrl, candidates)
        scope.launch {
            try {
                val probe = PcNodeProbe(s)
                val out = ArrayList<PcProbeRow>()
                for ((i, url) in list.withIndex()) {
                    val r = withContext(Dispatchers.IO) { probe.probe(url, url == configured) }
                    out += PcProbeRow((i + 1).toString() + ". " + PcNodeStatus.hostLabel(url) + (if (url == configured) " (configured PC)" else ""), r)
                }
                rows = out
                if (list.isEmpty()) rows = listOf(PcProbeRow("", PcProbeResult.Failed("Enter a valid http or https PC address.")))
                refreshQueue()
            } finally { checking = false }
        }
    }) { Text(if (checking) "Checking PC node…" else "Check PC node") }

    val q = queue
    Badge(
        "Draft queue",
        if (q == null) CapabilityState.UNKNOWN else if (q.pending > 0) CapabilityState.NOT_READY else CapabilityState.READY,
        q?.text(System.currentTimeMillis()) ?: "could not read",
    )

    rows.forEach { row ->
        if (row.label.isNotEmpty()) Text(row.label, color = onBg, fontWeight = FontWeight.SemiBold)
        when (val r = row.result) {
            is PcProbeResult.Failed -> Text(r.reason, color = Magenta, fontSize = 13.sp)
            is PcProbeResult.Ok -> NodeBadges(r.info, s)
        }
    }
}

@Composable
private fun NodeBadges(n: PcNodeInfo, s: PcSettings) {
    val onBg = MaterialTheme.colorScheme.onBackground
    Text(
        (n.nodeName?.let { "Node " + it } ?: "PC node") + (if (n.legacy) " (older PC service, limited status)" else ""),
        color = onBg, fontSize = 12.sp,
    )
    Badge("LLM drafting", if (n.llmReady) CapabilityState.READY else CapabilityState.NOT_READY)
    val ttsExtra = n.consentedVoices?.let { it.toString() + (if (it == 1) " consented voice" else " consented voices") } ?: ""
    Badge(
        "TTS voice notes",
        when (n.ttsReady) { true -> CapabilityState.READY; false -> CapabilityState.NOT_READY; null -> CapabilityState.UNKNOWN },
        ttsExtra,
    )
    Badge(
        "Embeddings (search by meaning)",
        when { n.embeddingsReady -> CapabilityState.READY; !n.embeddingsEnabled -> CapabilityState.OFF; else -> CapabilityState.NOT_READY },
        n.embeddingsModel ?: "",
    )
    val pinned = s.pinnedModel
    Badge(
        "Model center / approved model",
        when {
            n.approvedModels.isNotEmpty() -> CapabilityState.READY
            n.legacy && pinned != null -> CapabilityState.UNKNOWN
            else -> CapabilityState.NOT_READY
        },
        if (pinned != null) "selected " + pinned + (if (n.approvedModels.isNotEmpty()) "; " + n.approvedModels.size + " approved on PC" else "")
        else if (n.approvedModels.isNotEmpty()) n.approvedModels.size.toString() + " approved on PC" else "none selected",
    )
    val gpu = n.gpuBackend
    if (gpu != null) Text("GPU: " + gpu.uppercase() + (if (n.gpuAvailable == false) " (no GPU available)" else ""), color = onBg, fontSize = 12.sp)
}
