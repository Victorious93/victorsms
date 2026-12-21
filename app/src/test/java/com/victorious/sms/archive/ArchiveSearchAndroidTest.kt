package com.victorious.sms.archive

import android.database.sqlite.SQLiteDatabase
import com.victorious.comms.Archive
import com.victorious.comms.ArchiveSearch
import com.victorious.comms.Author
import com.victorious.comms.Direction
import com.victorious.comms.ImportEngine
import com.victorious.comms.ImportInput
import com.victorious.comms.ImportRequest
import com.victorious.comms.LiveIngest
import com.victorious.comms.ParseOptions
import com.victorious.comms.MatchMode
import com.victorious.comms.Schema
import com.victorious.comms.SearchFilter
import com.victorious.comms.Snippet
import com.victorious.comms.Span
import com.victorious.sms.ui.screens.SearchRange
import com.victorious.sms.ui.screens.SearchWho
import com.victorious.sms.ui.screens.highlightedSnippet
import com.victorious.sms.ui.screens.searchFilterFor
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.ZoneOffset

/**
 * Archive search on Android's SQLite (Robolectric native mode, API 34), plus the pure helpers behind the search screen.
 * Synthetic data only. This is NOT a device run: the screen itself (Compose, scrolling to a message) is untested here.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ArchiveSearchAndroidTest {
    private lateinit var sqlite: SQLiteDatabase
    private lateinit var db: AndroidSqlDb
    private val t0 = 1_800_000_000_000L

    @Before fun open() { sqlite = SQLiteDatabase.create(null); db = AndroidSqlDb(sqlite) }
    @After fun close() { sqlite.close() }

    private fun seed(a: Archive): Long {
        val live = LiveIngest(a)
        val first = live.record("+15550142", "Dinner at the CAFÉ tonight?", t0, Direction.IN)!!
        live.record("+15550142", "Yes, café works. Bring the umbrella", t0 + 1000, Direction.OUT)
        live.record("+15550142", "draft: sounds great", t0 + 2000, Direction.OUT, Author.BOT_APPROVED)
        return a.message(first)!!.conversation
    }

    @Test fun anAndroidV5ArchiveGainsTheRebuiltIndexAndStaysSearchable() {
        val first = Archive(db) { t0 }
        seed(first)
        db.exec("DROP TABLE message_fts")
        db.exec("CREATE VIRTUAL TABLE message_fts USING fts4(body, tokenize=unicode61)")
        db.exec("DROP INDEX messages_ts")
        // The v7 reminder columns stay: Android's SQLite here cannot DROP COLUMN, and the v7 step skips columns that exist.
        db.exec("PRAGMA user_version = 5")
        val a = Archive(db) { t0 }
        assertEquals(Schema.VERSION.toString(), db.rows("PRAGMA user_version")[0]["user_version"])
        assertEquals(3L, db.rows("SELECT COUNT(*) AS n FROM message_fts")[0]["n"]!!.toLong())
        val s = ArchiveSearch(a)
        assertEquals(2, s.search("cafe").hits.size)
        assertEquals("prefix search on Android's FTS4", 1, s.search("umbr").hits.size)
        assertEquals(1, s.search("din").hits.size)
    }

    @Test fun filtersAndHostileQueriesBehaveOnAndroidSqlite() {
        val a = Archive(db) { t0 }
        val c = seed(a)
        val s = ArchiveSearch(a)
        assertEquals(1, s.search("great", SearchFilter(authors = setOf(Author.BOT_APPROVED))).hits.size)
        assertEquals(2, s.search("cafe", SearchFilter(contact = "5550142")).hits.size)
        assertEquals(1, s.search("cafe", SearchFilter(direction = Direction.OUT)).hits.size)
        assertEquals(1, s.search("cafe", SearchFilter(fromTs = t0 + 500)).hits.size)
        assertEquals(0, s.search("cafe", SearchFilter(toTs = t0)).hits.size)
        assertEquals(2, s.search("the", SearchFilter(conversation = c)).hits.size)
        assertEquals(3, s.search("dinner umbrella great", SearchFilter(conversation = c), mode = MatchMode.ANY).hits.size)
        assertEquals(1, s.search("cafe", SearchFilter(contact = "5550142", direction = Direction.IN)).hits.size)
        val csv = "Date,Direction,Body,Phone\n2026-01-05 12:00:00,received,\"Cafe plans with Sam\",+1 555 010 0101\n"
        ImportEngine(a).commit(ImportRequest(ImportInput("c.csv", csv.toByteArray()), providerLabel = "Telegram", account = "", options = ParseOptions(zone = ZoneOffset.UTC)))
        assertEquals(3, s.search("cafe").hits.size)
        assertEquals(1, s.search("cafe", SearchFilter(providers = setOf("telegram"))).hits.size)
        assertEquals(2, s.search("cafe", SearchFilter(providers = setOf("SMS"))).hits.size)
        assertEquals(1, s.search("cafe", SearchFilter(origin = "import")).hits.size)
        for (q in listOf("\"", "cafe OR", "(cafe", "cafe*", "NEAR/2 cafe", "body:cafe", "'; DROP TABLE messages;--")) s.search(q) // no throw
        assertEquals(4L, db.rows("SELECT COUNT(*) AS n FROM messages")[0]["n"]!!.toLong())
    }

    @Test fun theScreensFilterMapsEachChipToTheRightSearchFilter() {
        val zone = ZoneOffset.UTC
        val now = 1_800_000_000_000L
        val f = searchFilterFor("telegram", SearchWho.ME, SearchRange.WEEK, "", "", "  ", now, zone)
        assertEquals(setOf("telegram"), f.providers)
        assertEquals(Direction.OUT, f.direction)
        assertNull(f.contact)
        assertTrue(f.fromTs!! < now && now - f.fromTs!! <= 8 * 86_400_000L)
        assertNull(f.toTs)
        val bots = searchFilterFor(null, SearchWho.BOTS, SearchRange.ANY, "", "", "Casey", now, zone)
        assertEquals(setOf(Author.BOT_AUTO, Author.BOT_APPROVED), bots.authors)
        assertEquals("Casey", bots.contact)
        assertNull(bots.fromTs)
        val custom = searchFilterFor(null, SearchWho.THEM, SearchRange.CUSTOM, "2026-03-01", "2026-03-31", "", now, zone)
        assertEquals(Direction.IN, custom.direction)
        assertEquals(31 * 86_400_000L, custom.toTs!! - custom.fromTs!!)
        val bad = searchFilterFor(null, SearchWho.ANYONE, SearchRange.CUSTOM, "soon", "later", "", now, zone)
        assertNull(bad.fromTs); assertNull(bad.toTs)
    }

    @Test fun highlightedSnippetStylesOnlyTheMatchedRangesAndKeepsTheTextLiteral() {
        val text = "see <b>invoice</b> now"
        val styled = highlightedSnippet(Snippet(text, listOf(Span(7, 14), Span(40, 50), Span(5, 5))))
        assertEquals(text, styled.text)
        assertEquals(1, styled.spanStyles.size)
        assertEquals("invoice", text.substring(styled.spanStyles[0].start, styled.spanStyles[0].end))
    }
}
