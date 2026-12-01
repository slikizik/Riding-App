package bw.ridingapp.rider

import bw.ridingapp.rider.util.Format
import org.junit.Assert.assertEquals
import org.junit.Test

class FormatTest {
    @Test fun money() {
        assertEquals("P35.00", Format.money(3500))
        assertEquals("P1,234.50", Format.money(123450))
        assertEquals("ZAR 12.00", Format.money(1200, "ZAR"))
    }

    @Test fun distance() {
        assertEquals("850 m", Format.distance(847))
        assertEquals("3.8 km", Format.distance(3750))
    }

    @Test fun duration() {
        assertEquals("1 min", Format.duration(20))
        assertEquals("7 min", Format.duration(420))
        assertEquals("1 h 7 min", Format.duration(4020))
    }

    @Test fun phone() {
        assertEquals("+267 71 234 567", Format.phone("+26771234567"))
        assertEquals("+27825550001", Format.phone("+27825550001"))
    }

    @Test fun rating() {
        assertEquals("4.8", Format.rating(4.83))
        assertEquals("New", Format.rating(null))
    }
}
