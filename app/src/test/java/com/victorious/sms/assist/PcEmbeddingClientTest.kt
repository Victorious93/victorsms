
package com.victorious.sms.assist

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.victorious.comms.EmbeddingException
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The PC embedding client refuses before any network call when no PC is set up. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PcEmbeddingClientTest {
    @Test fun withNoPcUrlItSaysSoAndDoesNotTryAnythingElse() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        PcSettings(ctx).llmUrl = ""
        val client = PcEmbeddingClient(ctx)
        val a = assertThrows(EmbeddingException::class.java) { client.embed(listOf("dinner")) }
        assertTrue(a.message!!.contains("No PC is set up"))
        val b = assertThrows(EmbeddingException::class.java) { client.status() }
        assertTrue(b.message!!.contains("No PC is set up"))
    }
}
