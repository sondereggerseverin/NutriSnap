package ch.nutrisnap.app.data.supabase

import ch.nutrisnap.app.data.model.DiaryEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DiaryPullPlanTest {

    private fun remote(id: Long, localId: Long?) = DiaryEntryDto(
        id = id, foodName = "Kaffee", amountGrams = 200f, mealType = "SNACK",
        dateStr = "2026-12-01", calories = 4f, protein = 0.2f, carbs = 0f, fat = 0f,
        localId = localId, foodItemId = 7
    )

    private fun local(id: Long): DiaryEntry = remote(0, null).toEntry(id)

    private fun plan(
        local: List<DiaryEntry> = emptyList(),
        remote: List<DiaryEntryDto>,
        blocked: Set<Long> = emptySet()
    ) = DiaryPullPlan.build(local, remote, blocked)

    @Test
    fun `restore keeps two identical entries`() {
        val p = plan(remote = listOf(remote(1, 10), remote(2, 11)))
        assertEquals(listOf(10L, 11L), p.insert.map { it.id })
    }

    @Test
    fun `locally deleted entry is not resurrected`() {
        val p = plan(remote = listOf(remote(1, 10)), blocked = setOf(10))
        assertTrue(p.insert.isEmpty() && p.insertAndLink.isEmpty() && p.linkOnly.isEmpty())
    }

    @Test
    fun `known entry is left alone`() {
        val p = plan(local = listOf(local(10)), remote = listOf(remote(1, 10)))
        assertTrue(p.insert.isEmpty() && p.insertAndLink.isEmpty() && p.linkOnly.isEmpty())
    }

    @Test
    fun `web row equal to an already linked entry is still a new entry`() {
        val p = plan(local = listOf(local(10)), remote = listOf(remote(1, 10), remote(2, null)))
        assertEquals(listOf(2L), p.insertAndLink.map { it.id })
    }

    @Test
    fun `unlinked local twin is linked once, further rows are inserted`() {
        val p = plan(local = listOf(local(10)), remote = listOf(remote(1, null), remote(2, null)))
        assertEquals(listOf(1L to 10L), p.linkOnly)
        assertEquals(listOf(2L), p.insertAndLink.map { it.id })
    }

    @Test
    fun `small pull sees only the day but knows which entries are linked`() {
        val p = DiaryPullPlan.build(
            local = listOf(local(10), local(11)),
            remote = listOf(remote(1, null), remote(2, null)),
            blockedLocalIds = emptySet(),
            linkedIds = setOf(10)
        )
        assertEquals(listOf(1L to 11L), p.linkOnly)
        assertEquals(listOf(2L), p.insertAndLink.map { it.id })
    }

    @Test
    fun `entry added during the download is not inserted again`() {
        val p = DiaryPullPlan.build(
            local = emptyList(),
            remote = listOf(remote(1, 10), remote(2, 11)),
            blockedLocalIds = emptySet(),
            knownLocalIds = setOf(10)
        )
        assertEquals(listOf(11L), p.insert.map { it.id })
    }
}
