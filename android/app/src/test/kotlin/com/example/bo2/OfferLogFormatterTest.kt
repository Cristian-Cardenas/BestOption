package com.example.bo2

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class OfferLogFormatterTest {
    private fun sample() = OfferLogEntry(
        ts = 1700000000000L,
        price = 12500.0,
        kmSum = 8.4,
        tripKm = 5.2,
        minSum = 18.0,
        firstKm = 3.2,
        prox = "Cerca",
        rate = 1488.0,
        verdict = "REGULAR",
        stops = 1,
        stopsNoun = "parada",
        pickupRaw = "Calle 49 Norte #8-75",
        pickupBarrio = "La Flora",
        pickupComuna = "02",
        destRaw = "Carrera 4a Nte #64-102",
        destBarrio = null,
        destComuna = null,
        displayedRate = 1500.0
    )

    @Test
    fun roundTrip() {
        val e = sample()
        val line = OfferLogFormatter.toJson(e)
        val parsed = OfferLogFormatter.fromJson(line)
        assertEquals(e, parsed)
    }

    @Test
    fun nullFieldsPreserved() {
        val e = sample().copy(pickupBarrio = null, pickupComuna = null, destBarrio = "Calima")
        val parsed = OfferLogFormatter.fromJson(OfferLogFormatter.toJson(e))
        assertNull(parsed?.pickupBarrio)
        assertEquals("Calima", parsed?.destBarrio)
    }

    @Test
    fun escaping() {
        val e = sample().copy(pickupRaw = "a\"b\\c\nd")
        val parsed = OfferLogFormatter.fromJson(OfferLogFormatter.toJson(e))
        assertEquals("a\"b\\c\nd", parsed?.pickupRaw)
    }

    @Test
    fun invalidLineReturnsNull() {
        assertNull(OfferLogFormatter.fromJson(""))
        assertNull(OfferLogFormatter.fromJson("{garbage"))
    }
}