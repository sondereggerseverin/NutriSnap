package ch.nutrisnap.app.data.supabase

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class BlockPushTest {
    private val stored = mutableListOf<Int>()
    private var requests = 0

    /** Wie die Cloud: Eine kaputte Zeile weist den ganzen Block ab. */
    private fun push(rows: List<Int>, broken: Set<Int>) {
        requests++
        require(rows.none { it in broken }) { "abgelehnt" }
        stored += rows
    }

    private fun run(rows: List<Int>, broken: Set<Int>) = runBlocking {
        pushBlock(rows, { it is IllegalArgumentException }) { push(it, broken) }
    }

    @Test
    fun `good block takes one request`() {
        assertTrue(run((1..500).toList(), emptySet()).isEmpty())
        assertEquals(1, requests)
        assertEquals((1..500).toList(), stored)
    }

    @Test
    fun `broken rows do not hold back the others`() {
        val rejected = run((1..500).toList(), setOf(7, 400))
        assertEquals(listOf(7, 400), rejected.map { it.first })
        assertEquals((1..500).toList() - setOf(7, 400), stored)
        assertTrue("$requests Anfragen", requests < 50)
    }

    @Test
    fun `network failure stops at once`() {
        val error = runCatching {
            runBlocking {
                pushBlock(listOf(1, 2, 3), { it is IllegalArgumentException }) {
                    requests++
                    throw IOException("kein Netz")
                }
            }
        }.exceptionOrNull()
        assertTrue(error is IOException)
        assertEquals(1, requests)
    }
}
