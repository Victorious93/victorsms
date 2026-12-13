package com.victorious.sms.sms

import android.app.Service
import android.content.BroadcastReceiver
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.IBinder
import android.provider.Telephony
import com.victorious.sms.MainActivity
import com.victorious.sms.block.BlockAction

/** SMS_DELIVER: as default SMS app we must store incoming SMS ourselves. */
class SmsDeliverReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.SMS_DELIVER_ACTION) return
        val parts = Telephony.Sms.Intents.getMessagesFromIntent(intent) ?: return
        if (parts.isEmpty()) return
        val address = parts[0].displayOriginatingAddress.orEmpty()
        val body = parts.joinToString("") { it.displayMessageBody.orEmpty() }
        val decision = com.victorious.sms.block.Blocklist(context).decideSms(address, body)
        if (decision == BlockAction.BLOCK) {
            // Spam folder (app-private); not written to the system inbox, not mirrored.
            com.victorious.sms.block.SpamFolder(context).add(
                com.victorious.sms.block.SpamMessage(address, body, System.currentTimeMillis()))
            return
        }
        val read = if (decision == BlockAction.SILENCE) 1 else 0
        val receivedAt = System.currentTimeMillis()
        val stored = context.contentResolver.insert(Telephony.Sms.Inbox.CONTENT_URI, ContentValues().apply {
            put(Telephony.Sms.ADDRESS, address); put(Telephony.Sms.BODY, body)
            put(Telephony.Sms.DATE, receivedAt)
            put(Telephony.Sms.READ, read)
            put(Telephony.Sms.SEEN, read)
            receivingSubscription(intent)?.let { put(Telephony.Sms.SUBSCRIPTION_ID, it) }
        })
        if (stored != null && decision == BlockAction.ALLOW) {
            runCatching { IncomingSmsNotifications.postForStoredMessage(context, stored) }
        }
        // Opt-in archive copy (off by default). Runs after delivery, off this thread; a failure here never affects delivery.
        val hold = if (com.victorious.sms.archive.LiveArchive.isEnabled(context)) goAsync() else null
        com.victorious.sms.archive.LiveArchive.recordIncoming(context, address, body, receivedAt) { hold?.finish() }
        // Fleet SMS trigger (whitelist AND code word). Never logs secrets. Off by default.
        Thread { runCatching { com.victorious.sms.fleet.SmsRemoteTrigger.maybeForward(context, address, body) } }.start()
        com.victorious.sms.relay.RelayNode.get(context).mirrorIncoming(address, body) // opt-in per peer only
    }
}

/** RESPOND_VIA_MESSAGE ("reply with text" on incoming calls). Sends only text the user typed. */
class HeadlessSmsSendService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val to = intent?.data?.schemeSpecificPart?.substringBefore("?")?.let(Uri::decode)
        val body = intent?.getStringExtra(Intent.EXTRA_TEXT)
        if (to.isNullOrBlank() || body.isNullOrBlank()) {
            stopSelf(startId)
        } else {
            Thread {
                try {
                    SmsRepository(this).send(to, body, com.victorious.comms.Author.OWNER)
                } catch (_: Exception) {
                    // The carrier journal keeps any dispatch that was already recorded.
                } finally {
                    stopSelf(startId)
                }
            }.start()
        }
        return START_NOT_STICKY
    }
}

/** SENDTO sms:/smsto:/mms:/mmsto: → opens the composer in the main UI. */
class ComposeSmsActivity : android.app.Activity() {
    override fun onCreate(savedInstanceState: android.os.Bundle?) {
        super.onCreate(savedInstanceState)
        val to = intent?.data?.schemeSpecificPart?.substringBefore("?")?.let(Uri::decode).orEmpty()
        val body = intent?.getStringExtra("sms_body") ?: intent?.getStringExtra(Intent.EXTRA_TEXT).orEmpty()
        startActivity(Intent(this, MainActivity::class.java)
            .putExtra(MainActivity.EXTRA_COMPOSE_TO, to)
            .putExtra(MainActivity.EXTRA_COMPOSE_BODY, body))
        finish()
    }
}
