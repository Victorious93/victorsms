package com.victorious.sms.sms

import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** A "reply with text" that does not go out is never silent (provider audit gap 6). JVM/Robolectric only. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class QuickReplyTest {
    private val ctx = ApplicationProvider.getApplicationContext<Context>()
    private fun notices() = shadowOf(ctx.getSystemService(NotificationManager::class.java)).allNotifications

    private fun Notification.title() = extras.getCharSequence(Notification.EXTRA_TITLE).toString()
    private fun Notification.text() = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()

    @Test fun aRefusedReplyRaisesANoticeWithoutTheNumberOrTheText() {
        val intent = Intent("android.intent.action.RESPOND_VIA_MESSAGE", Uri.parse("smsto:not-a-number"))
            .putExtra(Intent.EXTRA_TEXT, "running late")
        Robolectric.buildService(HeadlessSmsSendService::class.java, intent).create().startCommand(0, 1)
        val deadline = System.currentTimeMillis() + 10_000
        while (notices().isEmpty() && System.currentTimeMillis() < deadline) Thread.sleep(20)

        val notice = notices().single()
        assertEquals("Your quick reply was not sent", notice.title())
        assertEquals("Enter a valid SMS number.", notice.text())
        for (shown in listOf(notice.title(), notice.text(), notice.publicVersion.title(), notice.publicVersion.text())) {
            assertFalse(shown.contains("not-a-number") || shown.contains("running late"))
        }
    }

    @Test fun anExceptionIsReportedAsUnknownNeverAsNotSent() {
        assertEquals(QuickReplyProblem.Unknown, QuickReplyProblem.of(Result.failure(IllegalStateException("x"))))
        IncomingSmsNotifications.postQuickReplyProblem(ctx, QuickReplyProblem.Unknown)
        val notice = notices().single()
        assertEquals("Your quick reply may not have been sent", notice.title())
        assertEquals("Check SMS activity before sending it again.", notice.text())
    }

    @Test fun aSecondProblemReplacesTheFirstInsteadOfStacking() {
        IncomingSmsNotifications.postQuickReplyProblem(ctx, QuickReplyProblem.NotSent("first"))
        IncomingSmsNotifications.postQuickReplyProblem(ctx, QuickReplyProblem.NotSent("second"))
        assertEquals("second", notices().single().text())
    }
}
