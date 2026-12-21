package com.victorious.comms

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneOffset

/** Synthetic fixtures only: invented names, invented words, no real conversations. */
class ArchiveSearchTest {
    private val t0 = 1_700_000_000_000L
    private val day = 86_400_000L

    private class World(val a: Archive, val db: JdbcSqlDb) {
        val search = ArchiveSearch(a)
        fun conv(provider: String, title: String, key: String = title.lowercase()) = a.createConversation(provider, "", key, title, false)
        fun peer(c: Long, body: String, ts: Long, pid: String? = null) = a.recordLive(c, Direction.IN, "peer", "Peer", body, ts, pid)
        fun mine(c: Long, body: String, ts: Long, author: Author = Author.OWNER) = a.recordLive(c, Direction.OUT, "me", "Me", body, ts, null, author)
    }

    private fun world(): World { val (a, db) = newArchive(); return World(a, db) }

    private fun bodies(w: World, page: SearchPage) = page.hits.map { w.a.message(it.messageId)!!.body }

    // ---- migration and backfill ----

    @Test fun v6RebuildsTheIndexFromEveryStoredMessageAndKeepsTheRows() {
        val w = world()
        val c = w.conv("sms", "Alex")
        w.peer(c, "Pickles for dinner tonight", t0)
        w.mine(c, "Lovely, bring the waffles", t0 + 1000)
        // Put the database back the way a v5 install looks: old index without a prefix list, no timestamp index, version 5.
        w.db.exec("DROP TABLE message_fts")
        w.db.exec("CREATE VIRTUAL TABLE message_fts USING fts4(body, tokenize=unicode61)")
        w.db.exec("DROP INDEX messages_ts")
        // ...and without the v7 reminder columns, which a real v5 install does not have.
        w.db.exec("ALTER TABLE followups DROP COLUMN kind")
        w.db.exec("ALTER TABLE followups DROP COLUMN message_ref")
        w.db.exec("PRAGMA user_version = 5")
        assertEquals("the old index is empty, as if never filled", 0L, w.db.count("SELECT COUNT(*) AS n FROM message_fts"))

        val reopened = Archive(w.db)
        assertEquals(7, Schema.VERSION)
        assertEquals("7", w.db.rows("PRAGMA user_version")[0]["user_version"])
        assertEquals(2L, w.db.count("SELECT COUNT(*) AS n FROM message_fts"))
        assertEquals(2L, w.db.count("SELECT COUNT(*) AS n FROM messages"))
        assertEquals(listOf("Lovely, bring the waffles"), ArchiveSearch(reopened).search("waffles").hits.map { reopened.message(it.messageId)!!.body })
        assertEquals("prefix index works after the migration", 1, ArchiveSearch(reopened).search("pickl").hits.size)
        assertEquals(1L, w.db.count("SELECT COUNT(*) AS n FROM sqlite_master WHERE name='messages_ts'"))
    }

    @Test fun aFailedBackfillRollsBackToTheOldIndexAndVersion() {
        val w = world()
        val c = w.conv("sms", "Alex")
        w.peer(c, "Pickles for dinner tonight", t0)
        w.db.exec("ALTER TABLE followups DROP COLUMN kind")
        w.db.exec("ALTER TABLE followups DROP COLUMN message_ref")
        w.db.exec("PRAGMA user_version = 5")
        val crashing = object : SqlDb by w.db {
            override fun exec(sql: String) {
                if (sql.startsWith("INSERT INTO message_fts(rowid, body) SELECT")) throw IllegalStateException("killed")
                w.db.exec(sql)
            }
        }
        assertTrue(runCatching { Schema.migrate(crashing) }.isFailure)
        assertEquals("5", w.db.rows("PRAGMA user_version")[0]["user_version"])
        assertEquals("old index untouched", 1L, w.db.count("SELECT COUNT(*) AS n FROM message_fts WHERE message_fts MATCH 'pickles'"))
        Schema.migrate(w.db)
        assertEquals("7", w.db.rows("PRAGMA user_version")[0]["user_version"])
        assertEquals(1L, w.db.count("SELECT COUNT(*) AS n FROM message_fts WHERE message_fts MATCH 'pickles'"))
    }

    // ---- ranking ----

    @Test fun aRarerWordOutranksACommonOneAndANewerMessageWinsATie() {
        val w = world()
        val c = w.conv("sms", "Alex")
        repeat(6) { w.peer(c, "the weather is nice today number $it", t0 + it) }
        val rare = w.peer(c, "the zeppelin is nice", t0 + 100)
        val page = w.search.search("zeppelin weather", mode = MatchMode.ANY)
        assertEquals("rare term beats common term", rare, page.hits.first().messageId)
        val tie = w.search.search("weather").hits
        assertTrue(tie.zipWithNext().all { (x, y) -> x.score > y.score || (x.score == y.score && x.ts >= y.ts) })
    }

    @Test fun aShortMessageBeatsALongOneWithTheSameWordAndAPhraseBeatsScatteredWords() {
        val w = world()
        val c = w.conv("sms", "Alex")
        val long = w.peer(c, "garden " + "filler ".repeat(40) + "tomato", t0)
        val scattered = w.peer(c, "tomato soup and then a garden walk", t0 + 1)
        val phrase = w.peer(c, "garden tomato", t0 + 2)
        val page = w.search.search("garden tomato")
        assertEquals(phrase, page.hits[0].messageId)
        assertEquals(long, page.hits.last().messageId)
        assertTrue(page.hits.map { it.messageId }.containsAll(listOf(scattered, phrase, long)))
    }

    @Test fun lastWordMatchesAsAPrefixWhileTypingButNotWhenSubmittedAsWholeWord() {
        val w = world()
        val c = w.conv("sms", "Alex")
        w.peer(c, "dinner at eight", t0)
        assertEquals(1, w.search.search("dinn").hits.size)
        assertEquals(1, w.search.search("dinn", prefixLast = true).hits.size)
        assertEquals(0, w.search.search("dinn", prefixLast = false).hits.size)
        assertEquals("only the last word is a prefix", 0, w.search.search("dinn eight").hits.size)
        assertEquals(1, w.search.search("dinner eig").hits.size)
    }

    @Test fun caseAndAccentsAreFoldedBothWays() {
        val w = world()
        val c = w.conv("sms", "Alex")
        w.peer(c, "Meet me at the CAFÉ", t0)
        assertEquals(1, w.search.search("cafe").hits.size)
        assertEquals(1, w.search.search("café").hits.size)
        assertEquals(1, w.search.search("CAFÉ").hits.size)
    }

    @Test fun queryTextCanNeverBecomeAnIndexOperatorAndHostileQueriesDoNotThrow() {
        val w = world()
        val c = w.conv("sms", "Alex")
        w.peer(c, "dinner or lunch", t0)
        w.peer(c, "only dinner", t0 + 1)
        for (q in listOf("", "   ", "a", "\"", "dinner OR", "dinner AND NOT", "dinner NEAR/2 lunch", "(dinner", "dinner)*", "col:dinner", "*", "-dinner", "'; DROP TABLE messages;--", "dinner\u0000lunch")) {
            w.search.search(q) // must not throw
        }
        assertEquals("OR is a word here, not an operator", listOf("dinner or lunch"), bodies(w, w.search.search("dinner or")))
        assertEquals(0, w.search.search("body:dinner").hits.size)
        assertEquals(2L, w.db.count("SELECT COUNT(*) AS n FROM messages"))
    }

    @Test fun anyModeFindsEitherWordAndAllModeNeedsBoth() {
        val w = world()
        val c = w.conv("sms", "Alex")
        w.peer(c, "apples", t0); w.peer(c, "bananas", t0 + 1); w.peer(c, "apples and bananas", t0 + 2)
        assertEquals(1, w.search.search("apples bananas").hits.size)
        assertEquals(3, w.search.search("apples bananas", mode = MatchMode.ANY).hits.size)
    }

    @Test fun importedChatsAndLiveMessagesAreSearchedTogether() {
        val (a, _) = newArchive()
        val opts = ParseOptions(zone = ZoneOffset.UTC)
        ImportEngine(a).commit(ImportRequest(Fx.csv(Fx.conversation(30)), providerLabel = "TextNow", account = "5550100100", options = opts))
        val live = a.createConversation("sms", "", "zed", "Zed", false)
        a.recordLive(live, Direction.IN, "p", "Zed", "hahaha that was a good one", t0)
        val page = ArchiveSearch(a).search("hahaha", limit = 100)
        assertTrue(page.hits.any { it.origin == "import" })
        assertTrue(page.hits.any { it.origin == "live" })
    }

    // ---- filters ----

    @Test fun filtersNarrowBySourceAuthorDirectionOriginDateContactAndConversation() {
        val w = world()
        val sms = w.conv("sms", "Alex Rivera")
        val tg = w.conv("telegram", "Blake Stone")
        run {
            w.a.recordLive(sms, Direction.IN, "alex", "Alex Rivera", "kayak trip on friday", t0)
            w.a.recordLive(tg, Direction.IN, "blake", "Blake Stone", "kayak rental prices", t0 + 10 * day)
            w.mine(sms, "kayak booked", t0 + 20 * day)
            w.mine(tg, "kayak draft from the bot", t0 + 30 * day, Author.BOT_APPROVED)
        }
        fun n(f: SearchFilter) = w.search.search("kayak", f).hits.size
        assertEquals(4, n(SearchFilter()))
        assertEquals(2, n(SearchFilter(providers = setOf("SMS"))))
        assertEquals(2, n(SearchFilter(providers = setOf("telegram"))))
        assertEquals(1, n(SearchFilter(authors = setOf(Author.BOT_APPROVED))))
        assertEquals(1, n(SearchFilter(authors = setOf(Author.OWNER))))
        assertEquals(2, n(SearchFilter(direction = Direction.OUT)))
        assertEquals(4, n(SearchFilter(origin = "live")))
        assertEquals(0, n(SearchFilter(origin = "import")))
        assertEquals("from is inclusive", 3, n(SearchFilter(fromTs = t0 + 10 * day)))
        assertEquals("to is exclusive", 2, n(SearchFilter(toTs = t0 + 20 * day)))
        assertEquals(1, n(SearchFilter(fromTs = t0 + 5 * day, toTs = t0 + 15 * day)))
        assertEquals("contact by name part, whole conversation", 2, n(SearchFilter(contact = "rivera")))
        assertEquals(2, n(SearchFilter(conversation = tg)))
        assertEquals(1, n(SearchFilter(providers = setOf("telegram"), direction = Direction.OUT)))
        assertEquals(listOf("sms", "telegram"), w.search.sources())
    }

    @Test fun contactFilterMatchesNumbersAndTreatsWildcardsAsPlainText() {
        val w = world()
        val c = w.conv("sms", "Pat")
        w.a.upsertParticipant(c, "peer", "Peer", "+15550142", false)
        w.peer(c, "lantern", t0)
        val d = w.conv("sms", "100% Sure Bakery")
        w.peer(d, "lantern", t0 + 1)
        assertEquals("a literal percent, not a wildcard", 1, w.search.search("lantern", SearchFilter(contact = "100%")).hits.size)
        assertEquals("a lone percent matches only the title that really has one", 1, w.search.search("lantern", SearchFilter(contact = "%")).hits.size)
        assertEquals(0, w.search.search("lantern", SearchFilter(contact = "_____")).hits.size)
        assertEquals(1, w.search.search("lantern", SearchFilter(contact = "5550142")).hits.size)
    }

    // ---- snippets ----

    @Test fun snippetsAreLiteralTextWithSpansAndNeverMarkup() {
        val body = "Look <b>at</b> this <script>alert(1)</script> invoice & more"
        val s = Snippets.build(body, { it == "invoice" })
        assertTrue(s.text.contains("<script>"))
        assertEquals(1, s.highlights.size)
        assertEquals("invoice", s.text.substring(s.highlights[0].start, s.highlights[0].end))
    }

    @Test fun longMessagesAreWindowedAroundTheFirstMatchWithEllipses() {
        val body = "alpha ".repeat(60) + "needle " + "omega ".repeat(60)
        val s = Snippets.build(body, { it == "needle" }, maxChars = 100)
        assertTrue(s.text.startsWith("…") && s.text.endsWith("…"))
        assertTrue(s.text.length <= 110)
        assertEquals("needle", s.text.substring(s.highlights[0].start, s.highlights[0].end))
        assertFalse("no word cut in half at the edges", s.text.removePrefix("…").startsWith("lpha"))
    }

    @Test fun whitespaceCollapsesAndSpansStayAlignedAfterwards() {
        val s = Snippets.build("first line\n\n\tsecond   line with Mango and mango", { it == "mango" })
        assertEquals("first line second line with Mango and mango", s.text)
        assertEquals(listOf("Mango", "mango"), s.highlights.map { s.text.substring(it.start, it.end) })
    }

    @Test fun emojiAreNotSplitAndFoldedMatchesHighlightTheOriginalLetters() {
        val body = "😀".repeat(80) + " CAFÉ au lait"
        val s = Snippets.build(body, { it == "cafe" }, maxChars = 40)
        assertEquals("CAFÉ", s.text.substring(s.highlights[0].start, s.highlights[0].end))
        assertTrue("no lone surrogate", s.text.indices.none { i ->
            val ch = s.text[i]
            (Character.isHighSurrogate(ch) && (i + 1 >= s.text.length || !Character.isLowSurrogate(s.text[i + 1]))) ||
                (Character.isLowSurrogate(ch) && (i == 0 || !Character.isHighSurrogate(s.text[i - 1])))
        })
    }

    @Test fun aMessageWithNoMatchStillGetsAShortStartOfText() {
        val s = Snippets.build("short note", { false })
        assertEquals("short note", s.text)
        assertTrue(s.highlights.isEmpty())
    }

    @Test fun hitsCarrySnippetsNotBodiesAndHighlightTheMatchedWordIncludingPrefixes() {
        val w = world()
        val c = w.conv("sms", "Alex")
        w.peer(c, "Please send the Invoices soon", t0)
        val hit = w.search.search("invoi").hits.single()
        assertEquals("Invoices", hit.snippet.text.substring(hit.snippet.highlights[0].start, hit.snippet.highlights[0].end))
        assertEquals("Alex", hit.conversationTitle)
    }

    // ---- housekeeping ----

    @Test fun deletedConversationsLeaveNoSearchResults() {
        val w = world()
        val c = w.conv("sms", "Alex")
        w.peer(c, "quartz", t0)
        assertEquals(1, w.search.search("quartz").hits.size)
        w.a.deleteConversation(c)
        assertEquals(0, w.search.search("quartz").hits.size)
    }

    @Test fun limitAndTermCapsAreEnforced() {
        val w = world()
        val c = w.conv("sms", "Alex")
        repeat(10) { w.peer(c, "marble $it", t0 + it) }
        assertEquals(3, w.search.search("marble", limit = 3).hits.size)
        w.search.search((1..40).joinToString(" ") { "word$it" }) // 8 terms at most; must not throw
        w.search.search("x".repeat(5000))
    }

    @Test fun messagesAroundReturnsTheNeighboursInOrderAndNothingForAWrongConversation() {
        val w = world()
        val c = w.conv("sms", "Alex")
        val other = w.conv("sms", "Blake")
        val ids = (0 until 9).map { w.peer(c, "m$it", t0 + it * 1000L) }
        val around = w.a.messagesAround(c, ids[4], before = 2, after = 3)
        assertEquals(listOf("m2", "m3", "m4", "m5", "m6", "m7"), around.map { it.body })
        assertTrue(w.a.messagesAround(other, ids[4]).isEmpty())
        assertEquals(listOf("m0", "m1"), w.a.messagesAround(c, ids[1], before = 5, after = 0).map { it.body })
    }

    // ---- semantic ----

    @Test fun withNoSemanticIndexSearchIsPlainFullText() {
        val w = world()
        val c = w.conv("sms", "Alex")
        w.peer(c, "we postponed it", t0)
        val page = w.search.search("cancel")
        assertTrue(page.hits.isEmpty())
        assertTrue(page.relatedTerms.isEmpty())
    }

    @Test fun theSynonymIndexAddsRelatedWordsAndSaysWhichOnes() {
        val (a, _) = newArchive()
        val search = ArchiveSearch(a, SynonymIndex())
        val c = a.createConversation("sms", "", "alex", "Alex", false)
        a.recordLive(c, Direction.IN, "p", "Alex", "we postponed the thing", t0)
        a.recordLive(c, Direction.IN, "p", "Alex", "the weather is dry", t0 + 1)
        val page = search.search("canceling")
        assertEquals(1, page.hits.size)
        assertTrue("postponed" in page.relatedTerms)
        assertEquals("a synonym still has to match every query word", 0, search.search("canceling weather").hits.size)
        assertEquals(2, search.search("canceling weather", mode = MatchMode.ANY).hits.size)
    }

    @Test fun synonymLookupIsDeterministicStemmedAndExcludesTheTermItself() {
        val idx = SynonymIndex()
        assertTrue("postpone" in idx.related("cancelling"))
        assertFalse("cancel" in idx.related("cancel"))
        assertEquals(idx.related("meeting"), idx.related("meeting"))
        assertTrue(idx.related("zzzzzz").isEmpty())
        assertTrue(idx.related("").isEmpty())
    }

    @Test fun pluralsOfIngAndSsWordsReachTheirSynonymGroup() {
        val idx = SynonymIndex()
        assertTrue("appointment" in idx.related("meetings"))
        assertTrue("location" in idx.related("addresses"))
        assertTrue("postpone" in idx.related("cancellations") || "postpone" in idx.related("cancelling"))
        assertFalse("meetings" in idx.related("meetings"))
    }

    @Test fun thePcEmbeddingStubIsNeverAvailableAndNeverTouchesItsTransport() {
        var calls = 0
        val transport = object : EmbeddingTransport { override fun embed(texts: List<String>): List<FloatArray> { calls++; return emptyList() } }
        val stub = PcEmbeddingIndex(PcEmbeddingConfig(enabled = true, endpoint = "http://invalid.example"), transport)
        assertFalse(stub.available)
        assertTrue(stub.related("dinner").isEmpty())
        assertEquals(null, stub.nearest("dinner", 5))
        val w = world()
        val c = w.conv("sms", "Alex"); w.peer(c, "dinner", t0)
        assertEquals(1, ArchiveSearch(w.a, stub).search("dinner").hits.size)
        assertEquals(0, calls)
        assertFalse(PcEmbeddingConfig.DISABLED.enabled)
        assertNotNull(NoSemanticIndex.name)
    }

    // ---- date input ----

    @Test fun typedDatesBecomeAnInclusiveFromAndAnExclusiveToInTheOwnersZone() {
        val ny = java.time.ZoneId.of("America/New_York")
        val from = SearchDates.startOfDay("2026-03-07", ny)!!
        val to = SearchDates.endExclusive("2026/03/07", ny)!!
        assertEquals("a whole day", 86_400_000L, to - from)
        val dst = SearchDates.endExclusive("2026-03-08", ny)!! - SearchDates.startOfDay("2026-03-08", ny)!!
        assertEquals("a spring-forward day is 23 hours", 23 * 3_600_000L, dst)
        assertEquals(null, SearchDates.startOfDay("", ny))
        assertEquals(null, SearchDates.startOfDay("2026-13-40", ny))
        assertEquals(null, SearchDates.endExclusive("yesterday", ny))
        val now = SearchDates.startOfDay("2026-03-20", java.time.ZoneOffset.UTC)!! + 5 * 3_600_000L
        assertEquals(SearchDates.startOfDay("2026-03-13", java.time.ZoneOffset.UTC), SearchDates.lastDays(7, now, java.time.ZoneOffset.UTC))
    }
}
