package tools.senko.materialdrain.filesystem

import org.junit.Assert.assertEquals
import org.junit.Test

/** The names files go up with when one of them, or the folder, already has theirs (see uploadNames). */
class UploadNamesTest {
    @Test
    fun freeNamesStay() {
        assertEquals(listOf("a.jpg", "b.jpg"), uploadNames(listOf("a.jpg", "b.jpg"), listOf("c.jpg"), keepBoth = true))
    }

    @Test
    fun theSameNameTwiceGetsANumber() {
        assertEquals(listOf("a.jpg", "a (1).jpg", "a (2).jpg"), uploadNames(listOf("a.jpg", "a.jpg", "a.jpg"), emptyList(), keepBoth = false))
    }

    @Test
    fun aNumberedNameIsNeverOneThatsTaken() {
        // In the folder, and another of the files picked
        assertEquals(listOf("a.jpg", "a (2).jpg"), uploadNames(listOf("a.jpg", "a.jpg"), listOf("a (1).jpg"), keepBoth = false))
        assertEquals(listOf("a.jpg", "a (2).jpg", "a (1).jpg"), uploadNames(listOf("a.jpg", "a.jpg", "a (1).jpg"), emptyList(), keepBoth = false))
    }

    @Test
    fun overwritingKeepsTheNameAndKeepingBothDoesnt() {
        assertEquals(listOf("a.jpg", "b.jpg"), uploadNames(listOf("a.jpg", "b.jpg"), listOf("a.jpg"), keepBoth = false))
        assertEquals(listOf("a (1).jpg", "b.jpg"), uploadNames(listOf("a.jpg", "b.jpg"), listOf("a.jpg"), keepBoth = true))
    }

    @Test
    fun caseOnlyMattersWhereItDoes() {
        assertEquals(listOf("A.jpg"), uploadNames(listOf("A.jpg"), listOf("a.jpg"), keepBoth = true))
        assertEquals(listOf("A (1).jpg"), uploadNames(listOf("A.jpg"), listOf("a.jpg"), keepBoth = true, ignoreCase = true))
        assertEquals(emptyList<String>(), takenNames(listOf("A.jpg"), listOf("a.jpg")))
        assertEquals(listOf("A.jpg"), takenNames(listOf("A.jpg", "a.jpg"), listOf("a.jpg"), ignoreCase = true))
    }
}
