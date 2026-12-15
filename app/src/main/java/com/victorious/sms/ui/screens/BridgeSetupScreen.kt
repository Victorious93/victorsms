package com.victorious.sms.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.victorious.sms.matrix.BridgeKind
import com.victorious.sms.matrix.BridgeSetup
import com.victorious.sms.matrix.MatrixManager
import com.victorious.sms.ui.theme.Cyan
import com.victorious.sms.ui.theme.Magenta
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Guided setup for mautrix bridges running on the owner's own homeserver. For each network: check that the bridge bot
 * exists, open (or reuse) the direct chat with it, and send one of the listed commands on a tap. The bridge itself is
 * installed on the server (docs/BRIDGES.md); nothing here installs anything or sends without a tap.
 */
@Composable
fun BridgeSetupScreen(onOpenRoom: (accountId: String, roomId: String) -> Unit, onHelp: () -> Unit, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val matrix = remember { MatrixManager.get(ctx) }
    val account by matrix.current.collectAsState()
    val scope = rememberCoroutineScope()
    val botIds = remember { mutableStateMapOf<BridgeKind, String>() }
    val status = remember { mutableStateMapOf<BridgeKind, String>() }
    var busy by remember { mutableStateOf<BridgeKind?>(null) }

    ScreenColumn {
        Header("Connect chat networks", onBack)
        val acc = account
        if (acc == null) {
            Text("Sign in to a Matrix account first. Bridges run on your own homeserver.", color = Magenta)
        } else {
        Text("Signed in as $acc. Each network needs its mautrix bridge installed on this account's homeserver first " +
            "(server steps in Help → Connect chat networks). Then check the bridge here, open its chat and send a command. The bot answers " +
            "in that chat; your chats appear in the inbox once you are signed in.", fontSize = 13.sp)
        TextButton(onClick = onHelp) { Text("Server steps (Help)", color = Cyan) }

        BridgeKind.entries.forEach { kind ->
            val botId = botIds[kind] ?: BridgeSetup.defaultBotId(kind, acc).orEmpty()
            OutlinedCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(kind.source.label, color = Cyan, fontWeight = FontWeight.SemiBold)
                    OutlinedTextField(botId, { botIds[kind] = it.trim() }, label = { Text("Bridge bot") }, singleLine = true,
                        isError = botId.isNotEmpty() && !BridgeSetup.validBotId(botId), modifier = Modifier.fillMaxWidth())
                    Text(kind.signIn, fontSize = 12.sp)
                    status[kind]?.let { Text(it, fontSize = 12.sp, color = Magenta) }
                    val ready = busy == null && BridgeSetup.validBotId(botId)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(enabled = ready, onClick = {
                            busy = kind
                            scope.launch {
                                status[kind] = withContext(Dispatchers.IO) {
                                    val api = matrix.bridgeSetupApi(acc) ?: return@withContext "This account is not connected right now."
                                    when (api.botExists(botId)) {
                                        true -> "Bridge bot found on your homeserver."
                                        false -> "No bot with this id. Is the bridge registered on your homeserver, and is the bot name right?"
                                        null -> "Could not check (network or homeserver error)."
                                    }
                                }
                                busy = null
                            }
                        }) { Text("Check bridge") }
                        TextButton(enabled = ready, onClick = {
                            busy = kind
                            scope.launch {
                                val room = withContext(Dispatchers.IO) {
                                    runCatching { matrix.bridgeSetupApi(acc)?.openDm(botId)?.also { matrix.awaitRoom(acc, it) } }
                                }
                                busy = null
                                room.onSuccess { id ->
                                    if (id == null) status[kind] = "This account is not connected right now." else onOpenRoom(acc, id)
                                }.onFailure { status[kind] = it.message ?: "Could not open the chat." }
                            }
                        }) { Text("Open chat") }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        kind.commands.forEach { command ->
                            Button(enabled = ready, onClick = {
                                busy = kind
                                scope.launch {
                                    val result = withContext(Dispatchers.IO) {
                                        runCatching {
                                            check(BridgeSetup.commandAllowed(kind, command))
                                            val api = matrix.bridgeSetupApi(acc) ?: error("This account is not connected right now.")
                                            api.openDm(botId).also { api.sendCommand(it, command); matrix.awaitRoom(acc, it) }
                                        }
                                    }
                                    busy = null
                                    result.onSuccess { id -> status[kind] = "Sent \"$command\"."; onOpenRoom(acc, id) }
                                        .onFailure { status[kind] = it.message ?: "Could not send." }
                                }
                            }) { Text(command, fontSize = 12.sp) }
                        }
                    }
                }
            }
        }
        Text("The chat with each bot is a normal Matrix room on your server. Codes and sign-in steps appear there, so " +
            "keep the room private. A QR code shows as a picture there: tap it to enlarge it. It has to be scanned by the app on a different phone, because a phone cannot scan its own screen.",
            fontSize = 12.sp)
        }
    }
}
