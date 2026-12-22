package ch.nutrisnap.app.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SharedContentTest {
    @Test
    fun `widget link opens quick add instead of recipe import`() {
        val s = SharedContent.fromViewLink("nutrisnap://quickadd")
        assertTrue(s.openQuickAdd)
        assertFalse(s.isRecipeShare)
    }

    @Test
    fun `web links are recipe shares, other schemes are ignored`() {
        assertEquals("https://example.com/r", SharedContent.fromViewLink("https://example.com/r").url)
        assertEquals(SharedContent.EMPTY, SharedContent.fromViewLink("content://foo"))
        assertEquals(SharedContent.EMPTY, SharedContent.fromViewLink(null))
    }

    @Test
    fun `one url is a single import, several are a batch`() {
        assertEquals("a", SharedContent.fromUrls(listOf("a")).url)
        assertEquals(listOf("a", "b"), SharedContent.fromUrls(listOf("a", "b")).batchUrls)
        assertFalse(SharedContent.fromUrls(emptyList()).isRecipeShare)
    }
}
