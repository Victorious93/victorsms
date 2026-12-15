package com.victorious.sms.ui.screens

import android.Manifest
import android.content.pm.PackageManager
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
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.victorious.mail.AttachmentData
import com.victorious.sms.mail.AttachmentInput
import com.victorious.sms.sms.CarrierMms
import com.victorious.sms.sms.MmsSendPdu
import com.victorious.sms.sms.VoiceNoteRecorder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

/** Separate carrier MMS composer. Never silently falls back to SMS, email, or a different SIM. */
@Composable
internal fun MmsComposeDialog(
    address: String, requestedSim: Int?, onDismiss: () -> Unit, onStatus: (String) -> Unit, initial: List<AttachmentData> = emptyList(),
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var caption by remember { mutableStateOf("") }
    var attachments by remember { mutableStateOf(initial) }
    var prepared by remember { mutableStateOf<CarrierMms.Prepared?>(null) }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(if (initial.isNotEmpty()) "Voice note attached. Review it before sending." else null) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val recorder = remember(ctx) { VoiceNoteRecorder(ctx) }
    var recording by remember { mutableStateOf(false) }
    var seconds by remember { mutableIntStateOf(0) }
    fun cancelRecording(message: String) {
        recorder.cancel()
        recording = false
        status = message
    }
    fun finishRecording() {
        try {
            val item = recorder.finish()
            attachments = attachments + item
            status = "Voice note attached. Review it before sending."
        } catch (_: Exception) {
            status = "Recording was too short or could not be completed."
        } finally {
            recording = false
        }
    }
    fun beginRecording() {
        if (busy || recording || prepared != null || attachments.size >= MmsSendPdu.MAX_ATTACHMENTS) return
        if (!lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) return
        try {
            val remaining = AttachmentInput.MAX_TOTAL_BYTES - attachments.sumOf { it.bytes.size }
            recorder.start(minOf(remaining, VoiceNoteRecorder.MAX_BYTES)) {
                cancelRecording("Recording reached a device limit or failed; no file was attached.")
            }
            seconds = 0
            status = null
            recording = true
        } catch (e: Exception) {
            status = e.message ?: "Microphone recording is unavailable."
        }
    }
    val microphonePermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
        // Granting permission is not a recording action. The owner must tap Record again.
        status = if (allowed) "Microphone allowed. Tap Record voice note to start." else "Microphone permission denied."
    }
    DisposableEffect(recorder, lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE && recording) cancelRecording("Recording canceled when leaving the composer.")
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            recorder.cancel()
        }
    }
    LaunchedEffect(recording) {
        if (recording) {
            repeat(VoiceNoteRecorder.MAX_DURATION_MS / 1_000) {
                delay(1_000)
                seconds++
            }
            if (recording) finishRecording()
        }
    }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isEmpty() || busy || recording || prepared != null) return@rememberLauncherForActivityResult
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
        onDismissRequest = { if (!busy) { recorder.cancel(); onDismiss() } },
        title = { Text(if (prepared == null) "Compose carrier MMS" else "Confirm carrier MMS") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                val p = prepared
                Text("To: " + (p?.address ?: address))
                if (p == null) {
                    Text("Select local photographs or voice-note audio files. Your carrier's MMS limits and charges apply.")
                    OutlinedTextField(caption, { caption = it }, enabled = !busy && !recording, label = { Text("Caption (optional)") }, modifier = Modifier.fillMaxWidth())
                    TextButton(enabled = !busy && !recording && attachments.size < MmsSendPdu.MAX_ATTACHMENTS, onClick = {
                        pick.launch(MmsSendPdu.supportedTypes.sorted().toTypedArray())
                    }) { Text("Select media / File-Manager") }
                    if (recording) {
                        Text("Recording · $seconds s / 60 s")
                        Row {
                            TextButton(onClick = { finishRecording() }) { Text("Stop and attach") }
                            TextButton(onClick = { cancelRecording("Recording discarded.") }) { Text("Discard") }
                        }
                    } else {
                        TextButton(enabled = !busy && attachments.size < MmsSendPdu.MAX_ATTACHMENTS, onClick = {
                            if (ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) beginRecording()
                            else microphonePermission.launch(Manifest.permission.RECORD_AUDIO)
                        }) { Text("Record voice note") }
                    }
                } else {
                    Text("SIM: ${p.sim.label} · ${p.packet.size} encoded bytes")
                    Text("Caption: " + caption.ifBlank { "(none)" })
                    Text("Confirm the recipient, SIM and selected files. Submission does not prove delivery.")
                }
                attachments.forEachIndexed { index, item ->
                    Row {
                        Text("${item.filename} · ${item.bytes.size} bytes", modifier = Modifier.weight(1f))
                        if (p == null) TextButton(enabled = !busy && !recording, onClick = { attachments = attachments.filterIndexed { i, _ -> i != index } }) {
                            Text("Remove")
                        }
                    }
                }
                status?.let { Text(it) }
                if (busy) Text("Working…")
            }
        },
        confirmButton = {
            TextButton(enabled = !busy && !recording && attachments.isNotEmpty(), onClick = {
                if (busy || recording) return@TextButton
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
        dismissButton = { TextButton(enabled = !busy, onClick = { recorder.cancel(); onDismiss() }) { Text("Cancel") } },
    )
}
