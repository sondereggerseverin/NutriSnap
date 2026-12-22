package ch.nutrisnap.app

import ch.nutrisnap.app.utils.toDecimalOrNull
import ch.nutrisnap.app.utils.toInputText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DecimalInputTest {
    @Test
    fun `comma and dot are both accepted`() {
        assertEquals(78.5f, "78,5".toDecimalOrNull()!!, 0.001f)
        assertEquals(78.5f, " 78.5 ".toDecimalOrNull()!!, 0.001f)
    }

    @Test
    fun `invalid input is null instead of zero`() {
        assertNull("".toDecimalOrNull())
        assertNull("abc".toDecimalOrNull())
        assertNull("1,2,3".toDecimalOrNull())
        assertNull("NaN".toDecimalOrNull())
    }

    @Test
    fun `input text keeps decimals and survives a round trip`() {
        assertEquals("78", 78f.toInputText())
        assertEquals("78,6", 78.6f.toInputText())
        assertEquals("0,25", 0.25f.toInputText())
        assertEquals(78.6f, 78.6f.toInputText().toDecimalOrNull()!!, 0.001f)
    }
}
