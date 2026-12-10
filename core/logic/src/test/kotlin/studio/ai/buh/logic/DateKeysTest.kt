package studio.ai.buh.logic

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate

class DateKeysTest {
    @Test fun toKeyIsZeroPaddedIso() {
        assertEquals("2026-01-05", DateKeys.toKey(LocalDate.of(2026, 1, 5)))
        assertEquals("0999-12-31", DateKeys.toKey(LocalDate.of(999, 12, 31)))
        assertEquals("9999-12-31", DateKeys.toKey(LocalDate.of(9999, 12, 31)))
    }
}
