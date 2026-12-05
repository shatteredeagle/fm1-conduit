package fm1.core.learn

import kotlin.test.*

class ShippedLessonsTest {
    @Test fun allSeventeenLessonsLoadAndValidate() {
        val errors = ArrayList<String>()
        val lessons = LessonRepository.loadAll(onError = { errors += it })
        assertTrue(errors.isEmpty(), "load errors: $errors")
        assertEquals(listOf("F1", "F2", "F3", "F4", "F5", "F6", "F7") + (1..10).map { "S$it" }, lessons.map { it.id })
        assertEquals(emptyList(), LessonValidator.checkAll(lessons))
        assertTrue(lessons.all { it.minutes <= 10 && it.sources.isNotEmpty() && it.check != null })
        assertTrue(lessons.sumOf { it.demos.size } > 10)
    }
}
