package studio.ai.buh.logic

import org.junit.Assert.assertEquals
import org.junit.Test

class RebaseTest {
    private data class Item(val id: String, val v: Int)
    private fun List<Item>.rb(before: List<Item>, after: List<Item>) = rebase(before, after) { it.id }

    @Test fun keepsChangesMadeElsewhere() {
        val before = listOf(Item("a", 1), Item("b", 1))
        val after = listOf(Item("a", 2), Item("b", 1), Item("c", 1)) // sync changed a, added c
        val current = listOf(Item("a", 1), Item("b", 9), Item("d", 1)) // b marked done, d added meanwhile
        assertEquals(listOf(Item("a", 2), Item("b", 9), Item("d", 1), Item("c", 1)), current.rb(before, after))
    }

    @Test fun removalsAndRenamedIds() {
        val before = listOf(Item("offline-1", 1), Item("x", 1))
        val after = listOf(Item("real-1", 1)) // id normalised, x deleted remotely
        assertEquals(listOf(Item("real-1", 1)), listOf(Item("offline-1", 1), Item("x", 1)).rb(before, after))
    }

    @Test fun noChangeReturnsCurrent() {
        val current = listOf(Item("z", 1))
        assertEquals(current, current.rb(listOf(Item("a", 1)), listOf(Item("a", 1))))
    }

    @Test fun addedItemAlreadyPresentIsNotDuplicated() {
        assertEquals(listOf(Item("c", 1)), listOf(Item("c", 1)).rb(emptyList(), listOf(Item("c", 1))))
    }
}
