package com.victorious.sms.ui.screens

import com.victorious.sms.assist.Lesson
import org.junit.Assert.*
import org.junit.Test

class LessonProgressTest {
    private fun row(n: Long, split: String, name: String = "One", group: String = "g$n") =
        Lesson("$n", name, n, group, split, "Question $n", "Reply $n")

    @Test fun bothSetsWithinOneProfile() {
        val result = lessonProgress(listOf(row(1, "train"), row(2, "exam"), row(3, "train")))
        assertTrue(result.complete)
        assertEquals(2, result.train)
        assertEquals(1, result.exam)
    }

    @Test fun missingSetAndInvalidSplit() {
        assertFalse(lessonProgress(emptyList()).complete)
        assertFalse(lessonProgress(listOf(row(1, "exam"))).complete)
        assertFalse(lessonProgress(listOf(row(1, "train"))).complete)
        assertFalse(lessonProgress(listOf(row(1, "train"), row(2, "exam"), row(3, "other"))).complete)
    }

    @Test fun noCrossProfileOrSharedConversation() {
        val train = row(1, "train")
        assertFalse(lessonProgress(listOf(train, row(2, "exam", "Other"))).complete)
        assertFalse(lessonProgress(listOf(train, row(1, "exam", group = "different"))).complete)
        assertFalse(lessonProgress(listOf(train, row(2, "exam", group = "g1"))).complete)
    }
}
