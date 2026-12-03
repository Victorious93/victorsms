package com.victorious.sms.sms

import android.Manifest
import android.app.Application
import android.content.ContentValues
import android.content.pm.ProviderInfo
import android.provider.Telephony
import androidx.test.core.app.ApplicationProvider
import com.victorious.sms.ui.screens.mergeThread
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowTelephony.ShadowSms
import java.io.ByteArrayOutputStream

/** Thread view of MMS: reading, ordering, status, blocking and bounded media. In-memory provider; no device. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class MmsThreadTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private lateinit var mms: MmsProviderRecordTest.InMemoryMmsProvider

    @Before fun setup() {
        ShadowSms.setDefaultSmsPackage(app.packageName)
        shadowOf(app).grantPermissions(Manifest.permission.READ_SMS)
        mms = Robolectric.buildContentProvider(MmsProviderRecordTest.InMemoryMmsProvider::class.java)
            .create(ProviderInfo().apply { authority = "mms" }).get()
    }

    @After fun close() { mms.db.close() }

    private fun reader(blocked: Set<String> = emptySet()) =
        MmsThreadReader(app, isBlocked = { it in blocked }, simLabel = { if (it == 2) "SIM 2 · Work" else null })

    private fun message(thread: Long, box: Int, dateSec: Long, from: String? = "+15550100000", sub: Int = -1): Long {
        val id = mms.db.insertOrThrow("pdu", null, ContentValues().apply {
            put("thread_id", thread); put("msg_box", box); put("date", dateSec); put("sub_id", sub)
        })
        if (from != null) mms.db.insertOrThrow("addr", null, ContentValues().apply { put("msg_id", id); put("address", from); put("type", 137) })
        return id
    }

    private fun part(msg: Long, seq: Int, type: String, name: String = "", text: String? = null, data: ByteArray? = null): Long {
        val id = mms.db.insertOrThrow("part", null, ContentValues().apply {
            put("mid", msg); put("seq", seq); put("ct", type); put("name", name); if (text != null) put("text", text)
        })
        if (data != null) mms.partFile(id).writeBytes(data)
        return id
    }

    // A real PNG from the JDK: Robolectric's Bitmap.compress does not write a decodable file.
    private fun png(w: Int, h: Int): ByteArray = ByteArrayOutputStream().also {
        javax.imageio.ImageIO.write(java.awt.image.BufferedImage(w, h, java.awt.image.BufferedImage.TYPE_INT_RGB), "png", it)
    }.toByteArray()

    @Test fun readsTextImageAudioAndPlaceholderPartsInOrderAndSkipsSmil() {
        val m = message(5, 1, 100)
        part(m, 0, "application/smil", text = "<smil/>")
        part(m, 1, "text/plain", text = "hello")
        part(m, 2, "image/png", "a.png", data = png(4, 4))
        part(m, 3, "audio/amr", "v.amr", data = "#!AMR\n".toByteArray() + byteArrayOf(1, 2))
        part(m, 4, "application/zip", "../../evil\n.zip")
        val item = reader().read(5).single()
        assertEquals(MmsBox.INBOX, item.box)
        assertEquals(100_000L, item.dateMs)
        assertEquals(listOf(MmsPartKind.TEXT, MmsPartKind.IMAGE, MmsPartKind.AUDIO, MmsPartKind.UNSUPPORTED), item.parts.map { it.kind })
        assertEquals("hello", item.parts[0].text)
        assertEquals("....evil.zip", item.parts[3].name)
    }

    @Test fun otherThreadsAndUnknownBoxesAreNotShown() {
        message(5, 1, 100); message(6, 1, 101); message(5, 3, 102)
        assertEquals(1, reader().read(5).size)
        assertTrue(reader().read(-1).isEmpty())
    }

    @Test fun blockedSendersAreHiddenButOutgoingStays() {
        message(5, 1, 100, from = "+15550001111"); message(5, 1, 101, from = "+15550002222"); message(5, 2, 102, from = null)
        val shown = reader(blocked = setOf("+15550001111")).read(5)
        assertEquals(listOf(101_000L, 102_000L), shown.map { it.dateMs })
    }

    @Test fun outgoingShowsStatusAndSimLabel() {
        message(5, 4, 100, from = null, sub = 2); message(5, 2, 101, from = null, sub = 2); message(5, 5, 102, from = null, sub = 9)
        val items = reader().read(5)
        assertEquals(listOf("MMS sending", "MMS sent · Delivery unconfirmed", "MMS failed"), items.map { it.statusLabel() })
        assertEquals(listOf("SIM 2 · Work", "SIM 2 · Work", null), items.map { it.simLabel })
    }

    @Test fun textIsBoundedAndMessageCountIsBounded() {
        val m = message(5, 1, 1)
        part(m, 0, "text/plain", text = "x".repeat(MmsThreadReader.MAX_TEXT_CHARS * 3))
        assertEquals(MmsThreadReader.MAX_TEXT_CHARS, reader().read(5).single().parts.single().text!!.length)
        repeat(10) { message(7, 1, 10L + it) }
        val items = reader().read(7, limit = 4)
        assertEquals(4, items.size)
        assertEquals(listOf(16_000L, 17_000L, 18_000L, 19_000L), items.map { it.dateMs })
    }

    @Test fun mediaReadsRefuseOversizeAndThumbnailsAreDownsampledAndSignatureChecked() {
        val m = message(5, 1, 1)
        val big = part(m, 0, "image/png", data = png(2000, 1000))
        val fake = part(m, 1, "image/png", data = ByteArray(500) { 7 })
        val huge = part(m, 2, "audio/amr", data = ByteArray(2000))
        val r = reader()
        val thumb = r.thumbnail(big, 480)
        assertNotNull(thumb)
        assertTrue(maxOf(thumb!!.width, thumb.height) <= 480)
        assertNull("not an image", r.thumbnail(fake, 480))
        assertNull(r.bytes(huge, 1000))
        assertEquals(2000, r.bytes(huge, 4000)?.size)
        assertNull(r.bytes(9999, 100))
    }

    @Test fun kindsAreRecognised() {
        assertEquals(MmsPartKind.UNSUPPORTED, MmsThreadReader.kindOf("video/mp4"))
        assertEquals(MmsPartKind.UNSUPPORTED, MmsThreadReader.kindOf("text/html"))
        assertEquals(MmsPartKind.IMAGE, MmsThreadReader.kindOf("image/gif"))
        assertEquals(MmsPartKind.AUDIO, MmsThreadReader.kindOf("audio/mpeg"))
    }

    @Test fun textsAndMmsMergeInDateOrderWithUniqueKeys() {
        val sms = listOf(SmsMessage(1, "a", "t1", 1_000, false), SmsMessage(2, "a", "t2", 3_000, true))
        val mm = listOf(MmsThreadItem(1, 2_000, MmsBox.INBOX, null, emptyList()), MmsThreadItem(2, 3_000, MmsBox.SENT, null, emptyList()))
        val merged = mergeThread(sms, mm)
        assertEquals(listOf("s1", "m1", "s2", "m2"), merged.map { it.key })
        assertEquals(4, merged.map { it.key }.toSet().size)
    }
}
