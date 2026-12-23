package com.victorious.sms

import android.app.Application
import com.victorious.sms.twilio.VoiceCalling

class VictorApp : Application() {
    override fun onCreate() {
        super.onCreate()
        // Screen security (roadmap 9b): marks every VictorSMS window secure while the setting is on.
        registerActivityLifecycleCallbacks(com.victorious.sms.lock.ScreenSecurity.callbacks)
        // Firebase is only used for incoming alias-call pushes, and only if Victorious configured his own project.
        VoiceCalling.initFirebaseIfConfigured(this)
        // Own SIP server: register the Telecom account and (re)connect if provisioned. Never throws at startup.
        // Background mail sync only exists while at least one mail account is configured.
        runCatching { if (com.victorious.sms.mail.MailRepository.get(this).storedAccounts().isNotEmpty()) com.victorious.sms.mail.MailSyncJob.schedule(this) }
        // Alarms for owner-scheduled texts are lost on reboot/update; set the next one again (off the main thread: opens the archive).
        Thread { runCatching { com.victorious.sms.sms.ScheduledSms.arm(this) } }.start()
        Thread { runCatching { com.victorious.sms.sms.FollowUpReminders.arm(this) } }.start()
        Thread { runCatching { com.victorious.sms.sms.SnoozeAlarms.arm(this) } }.start()
        // Encrypt persona files, the voice list and import originals that older versions saved in plaintext (once; idempotent).
        if (!com.victorious.sms.atrest.AtRest.isRobolectric) Thread { runCatching { com.victorious.sms.atrest.AtRest.protectLegacyFiles(this) } }.start()
        // Encrypt draft and outbox mail attachment files that older versions saved in plaintext (idempotent).
        if (!com.victorious.sms.atrest.AtRest.isRobolectric) Thread { runCatching { com.victorious.sms.mail.MailAttachmentFiles(this).protectLegacy() } }.start()
        // Open (and, once, migrate) the encrypted SMS/MMS send journals now rather than at the first send; remove leftover decrypted voice-note copies.
        if (!com.victorious.sms.atrest.AtRest.isRobolectric) Thread {
            runCatching { com.victorious.sms.atrest.ProtectedJournals.open(this, com.victorious.sms.atrest.ProtectedJournals.Kind.SMS) }
            runCatching { com.victorious.sms.atrest.ProtectedJournals.open(this, com.victorious.sms.atrest.ProtectedJournals.Kind.MMS) }
            runCatching { com.victorious.sms.assist.VoiceNotes.clearTemporary(this) }
            runCatching { com.victorious.sms.assist.AudioBridge.clearSendTemp(cacheDir) }
            runCatching { java.io.File(cacheDir, com.victorious.sms.matrix.MediaSend.TEMP_DIR).deleteRecursively() }
            runCatching { com.victorious.sms.matrix.ReceivedFileOpener.clearStaged(cacheDir) }
        }.start()
        runCatching { com.victorious.sms.phone.SipConnectionService.register(this); com.victorious.sms.voip.SipCalls.start(this) }
    }
}
