package com.victorious.comms

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** [SynonymIndex] and its stemmer on their own, with custom groups so the rules are visible and the table can change freely. */
class SynonymIndexTest {
    @Test fun stemmerDropsEndingsOnlyFromLongWordsAndOnlyWhileFourLettersRemain() {
        assertEquals("meet", SynonymIndex.stem("meetings"))
        assertEquals("cancel", SynonymIndex.stem("canceled"))
        assertEquals("cancell", SynonymIndex.stem("cancelling"))
        // Under five letters nothing is dropped, and a drop never leaves fewer than four letters.
        assertEquals("cars", SynonymIndex.stem("cars"))
        assertEquals("paid", SynonymIndex.stem("paid"))
        assertEquals("sized", SynonymIndex.stem("sized"))
        assertEquals("", SynonymIndex.stem(""))
    }

    @Test fun relatedIsCaseInsensitiveAndReturnsLowerCaseWords() {
        val idx = SynonymIndex(listOf(listOf("Cash", "MONEY", "Funds")))
        assertEquals(listOf("money", "funds"), idx.related("CASH"))
        assertEquals(listOf("cash", "funds"), idx.related("Money"))
    }

    @Test fun duplicateWordsInAGroupAreListedOnce() {
        val idx = SynonymIndex(listOf(listOf("cash", "money", "Money", "cash")))
        assertEquals(listOf("money"), idx.related("cash"))
    }

    @Test fun aWordInTwoGroupsBelongsToTheFirstOne() {
        val idx = SynonymIndex(listOf(listOf("party", "birthday"), listOf("party", "celebration")))
        assertEquals(listOf("birthday"), idx.related("party"))
        assertTrue("celebration" !in idx.related("party"))
        // The second group's other word still resolves to its own group, where the shared word is listed.
        assertEquals(listOf("party"), idx.related("celebration"))
    }

    @Test fun anEmptyTableOrGroupGivesNothing() {
        assertTrue(SynonymIndex(emptyList()).related("cash").isEmpty())
        assertTrue(SynonymIndex(listOf(emptyList())).related("cash").isEmpty())
        assertTrue(SynonymIndex(listOf(listOf("cash"))).related("cash").isEmpty())
    }

    @Test fun inflectedFormsFindTheGroupAndOnlyTheExactTypedWordIsLeftOut() {
        val idx = SynonymIndex(listOf(listOf("meeting", "appointment", "session")))
        assertEquals(listOf("meeting", "appointment", "session"), idx.related("meetings"))
        assertFalse("meetings" in idx.related("meetings"))
        // "appointments" is not itself a group member, so the base form "appointment" is offered.
        assertEquals(listOf("meeting", "appointment", "session"), idx.related("appointments"))
    }

    @Test fun defaultGroupsHaveNoEmptyOrSingleWordGroups() {
        assertTrue(SynonymIndex.DEFAULT_GROUPS.all { g -> g.map { it.lowercase() }.distinct().size >= 2 })
    }

    @Test fun indexesAdvertiseWhatTheyAre() {
        assertTrue(SynonymIndex().available)
        assertEquals("synonyms", SynonymIndex().name)
        assertFalse(NoSemanticIndex.available)
        assertTrue(NoSemanticIndex.related("cash").isEmpty())
        assertNull(NoSemanticIndex.nearest("cash", 5))
        assertNull(SynonymIndex().nearest("cash", 5))
    }
}
