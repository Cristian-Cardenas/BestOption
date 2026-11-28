package com.example.bo2

import org.junit.Assert.assertEquals
import org.junit.Test

class AddressLinesTest {
    @Test
    fun joinsComunaWhenItIsOnItsOwnLine() {
        assertEquals(
            "Parada de Autobús Cl 62A entre Kr 1B4 y 1B5, Comuna 5",
            AddressLines.joinComuna("Parada de Autobús Cl 62A entre Kr 1B4 y 1B5,", "Comuna 5")
        )
        assertEquals(
            "Conjunto Residencial Balcones de Valdepeñas, Comuna 2",
            AddressLines.joinComuna("Conjunto Residencial Balcones de Valdepeñas,", "Comuna 2")
        )
    }

    @Test
    fun keepsAddressWhenComunaAlreadyPresent() {
        assertEquals(
            "Calle 27 #11b-30, Comuna 8",
            AddressLines.joinComuna("Calle 27 #11b-30, Comuna 8", "Comuna 8")
        )
    }

    @Test
    fun ignoresNonComunaNeighbor() {
        assertEquals(
            "Calle 27 #11b-30",
            AddressLines.joinComuna("Calle 27 #11b-30", "PANADERIA EL REY")
        )
        assertEquals(
            "Calle 27 #11b-30",
            AddressLines.joinComuna("Calle 27 #11b-30", null)
        )
    }

    @Test
    fun readsComunaNumberSplitOnNextLine() {
        // "Unidad residencial Benevento Casa, Comuna" + "17" (número en otra línea).
        assertEquals(
            "Comuna 17",
            AddressLines.comunaText("Unidad residencial Benevento Casa, Comuna", "17")
        )
        assertEquals(
            "Comuna 19",
            AddressLines.comunaText("Urgencias  Centro Medico Imbanaco, Comuna", "19")
        )
    }

    @Test
    fun readsComunaOnSameLine() {
        assertEquals(
            "Comuna 8",
            AddressLines.comunaText("Calle 51 #13-23, Comuna 8", null)
        )
    }

    @Test
    fun ignoresLineWithoutComuna() {
        assertEquals(null, AddressLines.comunaText("Calle 27 #11b-30", "19"))
        assertEquals(null, AddressLines.comunaText("Comuna", "abc"))
    }
}
