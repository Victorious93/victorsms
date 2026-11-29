package com.victorious.sms.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import com.victorious.mail.AttachmentData
import com.victorious.sms.mail.AttachmentInput
import com.victorious.sms.sms.CarrierMms
import com.victorious.sms.sms.MmsSendPdu
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

/** Separate carrier MMS composer. Never silently falls back to SMS, email, or a different SIM. */
@Composable
internal fun MmsComposeDialog(address: String, requestedSim: Int?, onDismiss: () -> Unit, onStatus: (String) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var caption by remember { mutableStateOf("") }
    var attachments by remember { mutableStateOf(emptyList<AttachmentData>()) }
    var prepared by remember { mutableStateOf<CarrierMms.Prepared?>(null) }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isEmpty() || busy || prepared != null) return@rememberLauncherForActivityResult
        busy = true
        scope.launch {
            try {
                val existing = attachments
                val added = withContext(Dispatchers.IO) { AttachmentInput.load(ctx, uris, existing) }
                require(added.all { it.mime in MmsSendPdu.supportedTypes }) { "Select JPEG, PNG, GIF, AMR, MP3 or M4A files." }
                attachments = existing + added
                status = null
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                status = e.message ?: "Could not read the selected media."
            } finally {
                busy = false
            }
        }
    }

    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text(if (prepared == null) "Compose carrier MMS" else "Confirm carrier MMS") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                val p = prepared
                Text("To: " + (p?.address ?: address))
                if (p == null) {
                    Text("Select local photographs or voice-note audio files. Your carrier's MMS limits and charges apply.")
                    OutlinedTextField(caption, { caption = it }, enabled = !busy, label = { Text("Caption (optional)") }, modifier = Modifier.fillMaxWidth())
                    TextButton(enabled = !busy && attachments.size < MmsSendPdu.MAX_ATTACHMENTS, onClick = {
                        pick.launch(MmsSendPdu.supportedTypes.sorted().toTypedArray())
                    }) { Text("Select media / File-Manager") }
                } else {
                    Text("SIM: ${p.sim.label} · ${p.packet.size} encoded bytes")
                    Text("Caption: " + caption.ifBlank { "(none)" })
                    Text("Confirm the recipient, SIM and selected files. Submission does not prove delivery.")
                }
                attachments.forEachIndexed { index, item ->
                    Row {
                        Text("${item.filename} · ${item.bytes.size} bytes", modifier = Modifier.weight(1f))
                        if (p == null) TextButton(enabled = !busy, onClick = { attachments = attachments.filterIndexed { i, _ -> i != index } }) {
                            Text("Remove")
                        }
                    }
                }
                status?.let { Text(it) }
                if (busy) Text("Working…")
            }
        },
        confirmButton = {
            TextButton(enabled = !busy && attachments.isNotEmpty(), onClick = {
                if (busy) return@TextButton
                busy = true
                status = null
                val p = prepared
                scope.launch {
                    try {
                        if (p == null) {
                            val media = attachments.map { MmsSendPdu.Media(it.mime, it.bytes) }
                            prepared = withContext(Dispatchers.IO) {
                                CarrierMms.prepare(ctx, UUID.randomUUID().toString().replace("-", ""), address, requestedSim, caption, media)
                            }
                        } else {
                            val receipt = withContext(Dispatchers.IO) { CarrierMms.submit(ctx, p) }
                            onStatus(receipt.status())
                            onDismiss()
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        status = if (p == null) e.message ?: "Could not prepare MMS."
                        else "MMS submission did not return a receipt. Check activity before retrying."
                    } finally {
                        busy = false
                    }
                }
            }) { Text(if (prepared == null) "Review" else "Send MMS") }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = onDismiss) { Text("Cancel") } },
    )
}
