package com.victorious.comms

import com.victorious.comms.ModelTrial.Edits
import com.victorious.comms.ModelTrial.Rating
import com.victorious.comms.ModelTrial.Run
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelTrialTest {
    private val fast = Run("fast-model", "ok", millis = 300)
    private val slow = Run("slow-model", "Sounds good, see you then.", millis = 9_000)

    @Test fun fasterModelNeverOutranksABetterRatedOne() {
        val o = ModelTrial.recommend(listOf(fast to Rating(false, Edits.LARGE), slow to Rating(true, Edits.NONE)))
        assertEquals("slow-model", o.pick)
        assertFalse(o.activated)
    }

    @Test fun equalRatingsGiveNoPickWhateverTheSpeed() {
        val o = ModelTrial.recommend(listOf(fast to Rating(true, Edits.SMALL), slow to Rating(true, Edits.SMALL)))
        assertNull(o.pick)
        assertTrue(o.reason.contains("Reply time alone does not decide"))
    }

    @Test fun unsafeOrFailedRulesAModelOut() {
        val unsafe = ModelTrial.recommend(listOf(fast to Rating(true, Edits.NONE, unsafe = true), slow to Rating(false, Edits.LARGE)))
        assertEquals("slow-model", unsafe.pick)
        val failed = ModelTrial.recommend(listOf(fast.copy(failed = true) to null, slow to Rating(true, Edits.SMALL)))
        assertEquals("slow-model", failed.pick)
        val neither = ModelTrial.recommend(listOf(fast.copy(failed = true) to null, slow to Rating(true, Edits.NONE, unsafe = true)))
        assertNull(neither.pick)
    }

    @Test fun bothRepliesMustBeRatedFirst() {
        val o = ModelTrial.recommend(listOf(fast to Rating(true, Edits.NONE), slow to null))
        assertNull(o.pick)
        assertEquals("Rate both replies first.", o.reason)
        assertThrows(IllegalArgumentException::class.java) { ModelTrial.recommend(listOf(fast to null)) }
    }

    @Test fun blindOrderHidesWhichModelIsFirstAndRefusesTheSameModelTwice() {
        assertEquals(listOf("a", "b"), ModelTrial.blindOrder("a", "b", coin = false))
        assertEquals(listOf("b", "a"), ModelTrial.blindOrder("a", "b", coin = true))
        assertThrows(IllegalArgumentException::class.java) { ModelTrial.blindOrder("a", "a", coin = false) }
    }

    @Test fun onlyMadeUpTasksAreAllowed() {
        assertTrue(ModelTrial.taskLooksMadeUp("A friend asks if you're free for dinner on Friday."))
        assertFalse(ModelTrial.taskLooksMadeUp("Call me at 555 123 4567"))
        assertFalse(ModelTrial.taskLooksMadeUp("Your code is 482913"))
        assertFalse(ModelTrial.taskLooksMadeUp("email me at someone@example.invalid"))
        assertFalse(ModelTrial.taskLooksMadeUp("see https://example.invalid"))
        assertFalse(ModelTrial.taskLooksMadeUp("   "))
        assertFalse(ModelTrial.taskLooksMadeUp("x".repeat(501)))
    }
}
