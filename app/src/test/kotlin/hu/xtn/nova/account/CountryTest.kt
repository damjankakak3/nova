package hu.xtn.nova.account

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class CountryTest {
    private val hungary = Country("HU", "36")

    @Test
    fun `reads every way to write a number at home`() {
        for (input in listOf("+36 20 123 4567", "0036201234567", "36201234567", "06 20/123-4567", "201234567", "+36 (06) 20 1234567")) {
            assertEquals("+36201234567", hungary.parse(input)?.international, input)
        }
        assertEquals("+3612345678", hungary.parse("3612345678")?.international)
        assertEquals("+3636123456", hungary.parse("36123456")?.international) // the area code of Eger
        assertEquals("+36201234567", hungary.parse("020 123 4567")?.international)
        assertEquals("+36301234567", hungary.parse("+36 36 30 123 4567")?.international)
        assertEquals("+3636123456", hungary.parse("+36 36 123 456")?.international)
    }

    @Test
    fun `reads numbers from abroad`() {
        assertEquals("+447700900123", hungary.parse("+44 (0)7700 900123")?.international)
        assertEquals("+12025550123", hungary.parse("001 202 555 0123")?.international)
        assertEquals("GB", hungary.parse("+447700900123")?.country)
        assertEquals("+390612345678", hungary.parse("+39 06 1234 5678")?.international)
        assertEquals("+4366412345678", Country("DE", "49").parse("+43 664 12345678")?.international)
    }

    @Test
    fun `does not mistake an area code for the calling code`() {
        assertEquals("+5555912345678", Country("BR", "55").parse("55912345678")?.international)
        assertEquals("+919123456789", Country("IN", "91").parse("9123456789")?.international)
    }

    @Test
    fun `refuses what cannot be a number`() {
        for (input in listOf("", "abc", "12", "+", "+999123456789", "1".repeat(20))) assertNull(hungary.parse(input), input)
    }
}
