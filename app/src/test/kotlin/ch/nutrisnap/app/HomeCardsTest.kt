package ch.nutrisnap.app

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import ch.nutrisnap.app.ui.theme.HomeCard
import ch.nutrisnap.app.ui.theme.parseHomeCards
import ch.nutrisnap.app.ui.theme.readableOnWhite
import ch.nutrisnap.app.ui.theme.serializeHomeCards
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeCardsTest {
    @Test
    fun `default shows every card in order`() {
        assertEquals(HomeCard.entries.map { it to true }, parseHomeCards(null))
    }

    @Test
    fun `order and hidden cards survive a round trip`() {
        val cards = HomeCard.entries.reversed().map { it to (it != HomeCard.SCAN) }
        assertEquals(cards, parseHomeCards(serializeHomeCards(cards)))
    }

    @Test
    fun `unknown names are ignored and new cards appended`() {
        val cards = parseHomeCards("WATER,-SCAN,ALT")
        assertEquals(HomeCard.WATER to true, cards[0])
        assertEquals(HomeCard.SCAN to false, cards[1])
        assertEquals(HomeCard.entries.size, cards.size)
    }

    @Test
    fun `yellow becomes readable on white`() {
        val c = readableOnWhite(Color(0xFFEAB308))
        assertTrue(1.05f / (c.luminance() + 0.05f) >= 4.5f)
    }
}
