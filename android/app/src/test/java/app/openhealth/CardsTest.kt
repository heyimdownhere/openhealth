package app.openhealth

import app.openhealth.data.Card
import app.openhealth.data.parseHidden
import org.junit.Assert.assertEquals
import org.junit.Test

class CardsTest {
    @Test fun `hidden cards parse back, unknown names are ignored`() {
        assertEquals(emptySet<Card>(), parseHidden(null))
        assertEquals(setOf(Card.SLEEP, Card.INTAKE), parseHidden(setOf("SLEEP", "INTAKE", "GONE_IN_A_LATER_VERSION")))
    }

    @Test fun `settings show every card unless hidden`() {
        val s = Settings(8000, true, app.openhealth.data.ThemeChoice.AUTO, hidden = setOf(Card.WEIGHT))
        assertEquals(Card.entries - Card.WEIGHT, Card.entries.filter { s.shows(it) })
    }
}
