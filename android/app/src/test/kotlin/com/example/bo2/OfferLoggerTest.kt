package com.example.bo2

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class OfferLoggerTest {
    @Test
    fun appendReadCountClear() {
        val f = File.createTempFile("offerlog", ".jsonl")
        f.delete()
        val logger = OfferLogger(f)
        assertEquals(0, logger.count())
        assertEquals("", logger.readAll())
        val e = OfferLogEntry(
            ts = 1L, price = 1000.0, kmSum = 2.0, tripKm = 1.0, minSum = 5.0,
            firstKm = 1.0, prox = "Cerca", rate = 500.0, verdict = "MALO",
            stops = null, stopsNoun = null, pickupRaw = null, pickupBarrio = null,
            pickupComuna = null, destRaw = null, destBarrio = null, destComuna = null,
            displayedRate = null
        )
        logger.append(e)
        assertEquals(1, logger.count())
        assertTrue(logger.readAll().contains("\"price\":1000.0"))
        logger.clear()
        assertEquals(0, logger.count())
        f.delete()
    }
}