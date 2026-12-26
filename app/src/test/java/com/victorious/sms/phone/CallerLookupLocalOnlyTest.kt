package com.victorious.sms.phone

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.sun.net.httpserver.HttpServer
import com.victorious.sms.assist.LocalOnlyMode
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.net.InetSocketAddress

/** Local-only mode also keeps caller lookup from contacting the PC. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CallerLookupLocalOnlyTest {
    private val ctx: Context get() = ApplicationProvider.getApplicationContext()
    private var server: HttpServer? = null
    private val hits = java.util.Collections.synchronizedList(ArrayList<String>())

    @Before fun setup() { LocalOnlyMode.setEnabled(ctx, false) }

    @After fun stop() { server?.stop(0); LocalOnlyMode.setEnabled(ctx, false) }

    private fun startPc() {
        val s = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        s.createContext("/") { ex ->
            hits.add(ex.requestURI.toString())
            val out = "{\"name\":\"Test Caller\"}".toByteArray()
            ex.sendResponseHeaders(200, out.size.toLong()); ex.responseBody.use { it.write(out) }
        }
        s.start(); server = s
        LookupSettings(ctx).pcUrl = "http://127.0.0.1:" + s.address.port + "/lookup"
    }

    @Test fun whenLocalOnlyIsOnCallerLookupDoesNotContactThePc() {
        startPc()
        LocalOnlyMode.setEnabled(ctx, true)
        assertNull(CallerLookup(ctx).lookup("+15552018899"))
        assertEquals(emptyList<String>(), hits.toList())
    }

    @Test fun whenLocalOnlyIsOffCallerLookupReachesThePc() {
        startPc()
        val info = CallerLookup(ctx).lookup("+15552018899")
        assertEquals("Test Caller", info?.name)
        assertEquals("PC", info?.source)
        assertTrue(hits.toString(), hits.size == 1)
    }
}
