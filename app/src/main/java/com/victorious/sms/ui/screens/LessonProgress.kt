package com.victorious.sms.ui.screens

import com.victorious.sms.assist.Lesson

internal data class LessonProgress(val train: Int, val exam: Int, val valid: Boolean) {
    val complete get() = valid && train > 0 && exam > 0
    val hint get() = when {
        !valid -> "Check these examples in Teach Mode before export."
        train == 0 -> "Approve a training reply in another SIM conversation under this profile."
        exam == 0 -> "In another SIM conversation, choose this profile and turn on Reserve thread for exam before approving."
        else -> "Both sets present. The PC still needs to validate the examples."
    }
}

internal fun lessonProgress(rows: List<Lesson>): LessonProgress {
    val train = rows.count { it.split == "train" }
    val exam = rows.count { it.split == "exam" }
    val valid = rows.isNotEmpty() && train + exam == rows.size &&
        rows.all { it.profile == rows.first().profile && it.thread > 0 && it.group.isNotBlank() } &&
        rows.groupBy { it.thread }.values.all { group -> group.all { it.split == group.first().split } } &&
        rows.groupBy { it.group }.values.all { group -> group.all { it.split == group.first().split } }
    return LessonProgress(train, exam, valid)
}
