package com.victorious.sms.voip

import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import com.victorious.sms.phone.SipConnectionService
import com.victorious.sms.ui.theme.VictorSMSTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * voip edition: provision the own-server SIP account from the QR code or JSON that `victor-voip add-device` prints.
 * Flow: scan/paste → owner reviews server + certificate pin → optional "Test connection" (CertPin, fails closed) →
 * owner confirms the pin → saved encrypted by [SipStore]. Password and pin are never logged; screenshots are blocked.
 */
class SipProvisioningActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        setContent { VictorSMSTheme { ProvisioningScreen(onDone = { finish() }) } }
    }
}

private val Bg = Color(0xFF0B0F1A)
private val Cyan = Color(0xFF00E5FF)
private val Magenta = Color(0xFFFF2BD6)
private val Ink = Color(0xFFE6E8EB)

@Composable
private fun ProvisioningScreen(onDone: () -> Unit) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    var raw by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var cfg by remember { mutableStateOf<SipConfig?>(null) }
    var json by remember { mutableStateOf<String?>(null) }
    var testResult by remember { mutableStateOf<String?>(null) }
    var testOk by remember { mutableStateOf(false) }
    var testing by remember { mutableStateOf(false) }
    var pinConfirmed by remember { mutableStateOf(false) }

    fun review(input: String) {
        SipProvisioning.parse(input)
            .onSuccess { cfg = it; json = SipProvisioning.extractJson(input); raw = ""; error = null; testResult = null; testOk = false; pinConfirmed = false }
            .onFailure { cfg = null; json = null; error = "Refused: ${it.message}" }
    }

    val scanner = androidx.activity.compose.rememberLauncherForActivityResult(ScanContract()) { result ->
        val contents = result.contents
        if (contents == null) error = "Scan cancelled." else review(contents)
    }

    Column(Modifier.fillMaxSize().background(Bg).safeDrawingPadding().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Set up your SIP server", color = Cyan, fontSize = 24.sp, fontWeight = FontWeight.Bold)
        Text("Run `victor-voip add-device` on your server, then scan its QR code or paste the JSON it prints. " +
            "Only TLS with required SRTP and a pinned server certificate is accepted.", color = Ink)

        val current = cfg
        if (current == null) {
            Button(onClick = {
                scanner.launch(ScanOptions().setDesiredBarcodeFormats(ScanOptions.QR_CODE).setPrompt("Scan the victor-voip QR code").setBeepEnabled(false).setOrientationLocked(false))
            }, colors = ButtonDefaults.buttonColors(containerColor = Cyan, contentColor = Bg)) { Text("Scan QR code") }
            OutlinedTextField(raw, { raw = it }, label = { Text("…or paste the provisioning JSON") }, minLines = 5, modifier = Modifier.fillMaxWidth(),
                colors = OutlinedTextFieldDefaults.colors(focusedTextColor = Ink, unfocusedTextColor = Ink, focusedBorderColor = Cyan, unfocusedBorderColor = Cyan.copy(alpha = 0.5f)))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(enabled = raw.isNotBlank(), onClick = { review(raw) }, colors = ButtonDefaults.buttonColors(containerColor = Cyan, contentColor = Bg)) { Text("Review") }
                OutlinedButton(onClick = onDone) { Text("Cancel", color = Magenta) }
            }
        } else {
            val r = SipProvisioning.review(current)
            Text("Check these against what victor-voip printed:", color = Ink, fontWeight = FontWeight.Bold)
            Text("Server: ${r.server}", color = Cyan)
            Text("Account: ${r.account}  (${r.displayName})", color = Cyan)
            Text("Server certificate SHA-256 pin:", color = Ink)
            SelectionContainer { Text(r.pinGroups, color = Magenta, fontFamily = FontFamily.Monospace, fontSize = 13.sp) }
            Button(enabled = !testing, onClick = {
                testing = true; testResult = "Testing…"
                scope.launch {
                    val v = withContext(Dispatchers.IO) { CertPin.check(current.domain, current.port, current.serverCertSha256) }
                    testOk = v is CertPin.Verdict.Pinned
                    testResult = SipProvisioning.describe(v)
                    testing = false
                }
            }, colors = ButtonDefaults.buttonColors(containerColor = Cyan, contentColor = Bg)) { Text("Test connection") }
            testResult?.let { Text(it, color = if (testOk) Cyan else Magenta) }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(pinConfirmed, { pinConfirmed = it }, colors = CheckboxDefaults.colors(checkedColor = Cyan, uncheckedColor = Cyan))
                Text("This pin matches what victor-voip printed on my server.", color = Ink)
            }
            if (!testOk) Text("The connection has not been tested successfully yet. You can still save, but calls will be refused until the server presents a certificate matching this pin.", color = Magenta, fontSize = 13.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(enabled = pinConfirmed, onClick = {
                    val j = json ?: return@Button
                    SipStore(ctx).save(j)
                        .onSuccess {
                            runCatching { SipConnectionService.register(ctx); SipCalls.start(ctx) }
                            onDone()
                        }
                        .onFailure { error = "Refused: ${SipProvisioning.parse(j).exceptionOrNull()?.message ?: "could not save"}" }
                }, colors = ButtonDefaults.buttonColors(containerColor = Magenta, contentColor = Bg)) { Text("Confirm and save") }
                OutlinedButton(onClick = { cfg = null; json = null; testResult = null; testOk = false; pinConfirmed = false }) { Text("Start over", color = Cyan) }
            }
        }
        error?.let { Text(it, color = Magenta) }
    }
}
