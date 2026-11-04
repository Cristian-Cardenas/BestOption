package com.example.bo2

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AddressParserTest {
    @Test
    fun expandsDirectionalAbbreviationAndPlate() {
        val p = AddressParser.parse("Carrera 4a Nte. #64 - 102, Comuna 4")!!
        assertEquals("CARRERA 4A NORTE", p.via)
        assertEquals("64", p.cross)
        assertEquals("102", p.plate)
    }

    @Test
    fun joinsSeparatedLetterSuffixToVia() {
        val p = AddressParser.parse("Carrera 29 B #32-82, Comuna 11")!!
        assertEquals("CARRERA 29B", p.via)
        assertEquals("32", p.cross)
        assertEquals("82", p.plate)
    }

    @Test
    fun parsesNorthernCrossWithoutBreakingPlate() {
        val p = AddressParser.parse("Calle 49 Norte #8 Norte-75, Comuna 2")!!
        assertEquals("CALLE 49 NORTE", p.via)
        assertEquals("8", p.cross)
    }

    @Test
    fun normalizesComunaHint() {
        assertEquals("02", AddressParser.comunaHint("Calle 49 Norte #8 Norte-75, Comuna 2"))
        assertEquals("11", AddressParser.comunaHint("Carrera 29 B #32-82, comuna 11"))
        assertNull(AddressParser.comunaHint("Mantra Rooftop"))
    }

    @Test
    fun toleratesComunaTyposFromOcr() {
        assertEquals("19", AddressParser.comunaHint("Diagonal 23, 12-25, Comurna 19"))
        assertEquals("06", AddressParser.comunaHint("Calle 72f Nte #8 N- 42, Comnuna G"))
        assertEquals("11", AddressParser.comunaHint("Travessa 25c # 25-68, Comuna 11"))
        assertEquals("08", AddressParser.comunaHint("Calle 26 #11b 55, Comuna 8"))
    }

    @Test
    fun skipsArticleBetweenViaAndNumber() {
        val p = AddressParser.parse("Carrera la 3 #73-70, Comuna 6")!!
        assertEquals("CARRERA 3", p.via)
        assertEquals("73", p.cross)
        assertEquals("70", p.plate)
    }

    @Test
    fun expandsTravessaToTransversal() {
        val p = AddressParser.parse("Travessa 25c # 25-68, Comuna 11")!!
        assertEquals("TRANSVERSAL 25C", p.via)
        assertEquals("25", p.cross)
        assertEquals("68", p.plate)
    }

    @Test
    fun parsesViaAfterVeredaPrefix() {
        val p = AddressParser.parse("Vereda del Palmar, Carrera 34 # 10A-115,")!!
        assertEquals("CARRERA 34", p.via)
        assertEquals("10A", p.cross)
        assertEquals("115", p.plate)
    }

    @Test
    fun viaWithoutDirectionSuffix() {
        assertEquals("CALLE 72F", AddressParser.viaWithoutTrailingDirection("CALLE 72F NORTE"))
        assertEquals("CALLE 49", AddressParser.viaWithoutTrailingDirection("CALLE 49 NORTE"))
        assertNull(AddressParser.viaWithoutTrailingDirection("CALLE 49"))
        assertNull(AddressParser.viaWithoutTrailingDirection("CARRERA 37"))
    }

    @Test
    fun viaWithoutLetterSuffix() {
        assertEquals("CARRERA 37", AddressParser.viaWithoutLetterSuffix("CARRERA 37A"))
        assertEquals("CARRERA 37", AddressParser.viaWithoutLetterSuffix("CARRERA 37B"))
        assertNull(AddressParser.viaWithoutLetterSuffix("CARRERA 37"))
        assertNull(AddressParser.viaWithoutLetterSuffix("CALLE 49 NORTE"))
    }
}
