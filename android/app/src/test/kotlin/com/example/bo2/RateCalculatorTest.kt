package com.example.bo2

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RateCalculatorTest {
    private val min = 1300.0
    private val max = 1500.0

    @Test
    fun usesPickupPlusTripDistance() {
        // Valor de imagen: 11.030 / (1,1 + 6,6) km.
        assertEquals(1432.47, RateCalculator.perKm(11030.0, 7.7)!!, 0.01)

        // Recogida en metros: 661 m + 6,6 km = 7,261 km.
        assertEquals(1519.08, RateCalculator.perKm(11030.0, 7.261)!!, 0.01)

        // Capturas anteriores con la distancia total.
        assertEquals(937.0, RateCalculator.perKm(7215.0, 7.7)!!, 0.5)
        assertEquals(1375.0, RateCalculator.perKm(12375.0, 9.0)!!, 0.5)
        assertEquals(1386.5, RateCalculator.perKm(11924.0, 8.6)!!, 0.5)
    }

    @Test
    fun classifiesAtTheStandardThresholds() {
        assertEquals("MALO", RateCalculator.classify(1299.0, min, max))
        assertEquals("REGULAR", RateCalculator.classify(1300.0, min, max))
        assertEquals("REGULAR", RateCalculator.classify(1400.0, min, max))
        assertEquals("REGULAR", RateCalculator.classify(1500.0, min, max))
        assertEquals("BUENO", RateCalculator.classify(1501.0, min, max))
    }

    @Test
    fun screenshotVerdictsWithNewThresholds() {
        assertEquals("MALO", RateCalculator.classify(937.0, min, max))
        assertEquals("REGULAR", RateCalculator.classify(1375.0, min, max))
        assertEquals("REGULAR", RateCalculator.classify(1386.5, min, max))
        assertEquals("REGULAR", RateCalculator.classify(1432.47, min, max))
    }

    @Test
    fun rejectsMissingOrZeroDistance() {
        assertNull(RateCalculator.perKm(10000.0, null))
        assertNull(RateCalculator.perKm(10000.0, 0.0))
        assertNull(RateCalculator.perKm(0.0, 5.0))
    }

    @Test
    fun detectsPickupDistanceMismatch() {
        // Caso real del log: 21 km de recogida con un viaje de 2,2 km (OCR leyó mal).
        assert(RateCalculator.unreasonablePickup(21.0, 2.2))
        assert(RateCalculator.unreasonablePickup(10.0, 3.0))
        assert(!RateCalculator.unreasonablePickup(5.0, 3.0))
        assert(!RateCalculator.unreasonablePickup(3.0, 2.0))
        assert(!RateCalculator.unreasonablePickup(null, 3.0))
        assert(!RateCalculator.unreasonablePickup(21.0, null))
    }

    @Test
    fun repairsDistanceWhenOcrDroppedADigit() {
        // error precio.jpg: "11,5 km" leído como "1,5 km" en 24 min.
        assertEquals(11.5, RateCalculator.repairDistance(1.5, 24.0), 0.001)
        assertEquals(10.8, RateCalculator.repairDistance(0.8, 20.0), 0.001)
    }

    @Test
    fun keepsPlausibleDistancesUntouched() {
        assertEquals(2.2, RateCalculator.repairDistance(2.2, 6.0), 0.001)
        assertEquals(11.5, RateCalculator.repairDistance(11.5, 24.0), 0.001)
        // 0,5 km en 5 min: aunque lento, reponer un dígito no da una velocidad creíble.
        assertEquals(0.5, RateCalculator.repairDistance(0.5, 5.0), 0.001)
    }
}
