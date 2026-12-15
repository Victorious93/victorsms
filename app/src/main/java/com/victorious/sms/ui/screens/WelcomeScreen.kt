package com.victorious.sms.ui.screens

import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.victorious.sms.sms.SmsRepository
import com.victorious.sms.ui.theme.Cyan

/** Whether the first-run welcome was finished. Stored locally; the app is not backed up. */
object Onboarding {
    private const val PREFS = "onboarding"
    private const val DONE = "welcome_done"
    fun done(context: Context): Boolean = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(DONE, false)
    fun markDone(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(DONE, true).apply()
}

/**
 * First-run screen. It leads with what VictorSMS does that a plain inbox does not (a second number you own, spam and
 * call screening, email beside texts) and makes chat networks optional. Every step only opens the screen or the
 * Android prompt for it; nothing is turned on, bought or sent from here.
 */
@Composable
fun WelcomeScreen(
    onSpamBlocking: () -> Unit,
    onSecondNumber: () -> Unit,
    onEmail: () -> Unit,
    onMatrix: () -> Unit,
    onHelp: () -> Unit,
    onDone: () -> Unit,
) {
    val ctx = LocalContext.current
    val sms = remember { SmsRepository(ctx) }
    var isDefault by remember { mutableStateOf(runCatching { sms.isDefaultSmsApp() }.getOrDefault(false)) }
    val roleLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        isDefault = runCatching { sms.isDefaultSmsApp() }.getOrDefault(false)
    }
    ScreenColumn {
        Text("Welcome to VictorSMS", color = Cyan, fontSize = 26.sp, fontWeight = FontWeight.Bold)
        Text("Texts, calls, email and chats in one inbox, on your terms. Everything optional stays off until you turn it on.", fontSize = 14.sp)

        Step("Make it your texting app",
            if (isDefault) "Done: VictorSMS is your default SMS app." else "Android asks once. You can switch back any time in Android settings.",
            if (isDefault) null else "Make default") {
            sms.requestDefaultRoleIntent()?.let { roleLauncher.launch(it) }
        }
        Step("Block spam calls and texts",
            "Call screening, a blocklist with number patterns, and a Spam folder. Blocked texts never reach your inbox.",
            "Set up blocking", onSpamBlocking)
        Step("A second number you own",
            "Text and call from a real number in your own Twilio account, per chat. The price shows before anything is charged, and nothing is bought or sent until you confirm.",
            "Set up a second number", onSecondNumber)
        Step("Email in the same inbox", "IMAP and SMTP accounts beside your texts.", "Add email", onEmail)
        Step("Chat networks (optional)",
            "WhatsApp, Telegram, Signal and more through a Matrix homeserver you run, with mautrix bridges.",
            "Sign in to Matrix", onMatrix)

        Button(onClick = { Onboarding.markDone(ctx); onDone() }, modifier = Modifier.fillMaxWidth()) { Text("Go to my inbox") }
        TextButton(onClick = onHelp) { Text("Help and manual", color = Cyan) }
    }
}

@Composable
private fun Step(title: String, text: String, action: String?, onClick: () -> Unit) {
    OutlinedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(title, color = Cyan, fontWeight = FontWeight.SemiBold)
            Text(text, fontSize = 13.sp)
            action?.let { TextButton(onClick = onClick) { Text(it) } }
        }
    }
}
