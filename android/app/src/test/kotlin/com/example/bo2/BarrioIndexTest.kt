package com.example.bo2

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

class BarrioIndexTest {
    private fun syntheticIndex() = BarrioIndex(
        sequenceOf(
            "B|La Flora|02",
            "B|Altos de Menga|02",
            "B|Calima|04",
            "B|La Fortaleza|11",
            "P|CARRERA 4A NORTE|64|Calima|04",
            "P|CARRERA 29B|32|La Fortaleza|11",
            "P|CALLE 49 NORTE|8|La Flora|02",
            "V|CALLE 49 NORTE|Altos de Menga|02|2",
            "V|CALLE 49 NORTE|La Flora|02|2"
        )
    )

    @Test
    fun resolvesTheThreeScreenshotAddresses() {
        val index = syntheticIndex()
        assertEquals(
            BarrioIndex.Entry("Calima", "04"),
            index.resolve("Carrera 4a Nte. #64 - 102, Comuna 4")
        )
        assertEquals(
            BarrioIndex.Entry("La Fortaleza", "11"),
            index.resolve("Carrera 29 B #32-82, Comuna 11")
        )
        assertEquals(
            BarrioIndex.Entry("La Flora", "02"),
            index.resolve("Calle 49 Norte #8 Norte-75, Comuna 2")
        )
    }

    @Test
    fun resolvesZonaFromCompanionIndex() {
        val index = BarrioIndex(
            lines = sequenceOf(
                "B|Menga|02",
                "P|CARRERA 4A NORTE|64|Calima|04",
                "B|Calima|04",
            ),
            zones = sequenceOf(
                "Z|Menga|Norte",
                "Z|Calima|Norte",
                "C|02|Norte",
                "C|06|Norte",
                "# comentario",
            )
        )
        assertEquals("Norte", index.zonaOf("Menga"))
        assertEquals("Norte", index.zonaOf("calima")) // tolera mayúsculas/acentos
        assertNull(index.zonaOf("Barrioo Desconocido"))
        assertEquals("Norte", index.zonaOfComuna("2"))
        assertEquals("Norte", index.zonaOfComuna("02"))
        assertNull(index.zonaOfComuna("99"))

        // Sin archivo de zonas, no se inventa nada.
        val soloCali = BarrioIndex(sequenceOf("B|La Flora|02"))
        assertNull(soloCali.zonaOf("La Flora"))
    }
    @Test
    fun doesNotInventABarrioWhenViaFallbackTies() {
        val index = syntheticIndex()
        assertNull(index.resolve("Calle 49 Norte #30-10, Comuna 2"))
    }

    @Test
    fun ignoresTheGenericUrbanizacionName() {
        val index = BarrioIndex(
            sequenceOf(
                "B|Urbanización|08",
                "B|Urbanización Boyacá|11",
                "V|DIAGONAL 23|Urbanización|19|5",
                "V|CARRERA 35|Urbanización Boyacá|11|3"
            )
        )
        // Un barrio llamado literalmente "Urbanización" no es información útil.
        assertNull(index.resolve("Calle 12a #24-40, Comuna 19"))
        assertNull(index.resolve("Diagonal 23 12-25, Comuna 19"))
        assertEquals("Urbanización Boyacá", index.resolve("Carrera 35 #26-16, Comuna 11")?.barrio)
    }

    @Test
    fun resolvesAgainstTheRealBundledAsset() {
        val file = File("src/main/assets/cali_barrios_index.txt")
        assumeTrue(file.exists())
        val index = BarrioIndex(file.readLines().asSequence())

        assertEquals("Calima", index.resolve("Carrera 4a Nte. #64 - 102, Comuna 4")?.barrio)
        assertEquals("La Fortaleza", index.resolve("Carrera 29 B #32-82, Comuna 11")?.barrio)
        assertEquals("La Flora", index.resolve("Calle 49 Norte #8 Norte-75, Comuna 2")?.barrio)

        // Los nombres de negocio no son direcciones: se muestran como texto, sin barrio.
        assertNull(index.resolve("Mantra Rooftop, Comuna 2"))
        assertNull(index.resolve("Panadería El Paisa, Comuna 11"))
    }

    @Test
    fun resolvesZonaAgainstTheRealBundledAsset() {
        val barrioFile = File("src/main/assets/cali_barrios_index.txt")
        val zonasFile = File("src/main/assets/cali_zonas_index.txt")
        assumeTrue(barrioFile.exists() && zonasFile.exists())
        val index = BarrioIndex(
            barrioFile.readLines().asSequence(),
            zonasFile.readLines().asSequence()
        )

        assertEquals("Norte", index.zonaOf("Menga"))
        assertEquals("Norte", index.zonaOf("Calima"))
        assertEquals("Centro geográfico", index.zonaOf("Eucarístico"))
        assertEquals("Centro geográfico", index.zonaOfComuna("19"))
        assertEquals("Sur", index.zonaOfComuna("22"))
        // Alias: "Petecuy" (sin número) resuelve por prefijo a uno de los Petecuy (Comuna 06).
        org.junit.Assert.assertTrue(index.resolve("Cra. la 12, Petecuy - Cali Norte")?.barrio?.startsWith("Petecuy") == true)
        assertEquals("Norte", index.zonaOf("Petecuy"))
        // Alias: "Alfonso López" (sin número) resuelve por prefijo a uno de los Alfonso López (Comuna 07).
        org.junit.Assert.assertTrue(index.resolve("Calle 76 Cr. 7. S Esquina Barrio Alfonso López")?.barrio?.startsWith("Alfonso López") == true)
        assertEquals("Oriente", index.zonaOf("Alfonso López"))
    }

    @Test
    fun resolvesOcrMisreadAddressesFromCollectedLog() {
        val file = File("src/main/assets/cali_barrios_index.txt")
        assumeTrue(file.exists())
        val index = BarrioIndex(file.readLines().asSequence())

        // Direcciones reales del log offline con errores comunes de OCR.
        assertEquals(
            "Ciudadela Floralia",
            index.resolve("Calle 72f Nte #8 N- 42, Comnuna G")?.barrio
        )
        assertEquals(
            "El Prado",
            index.resolve("Travessa 25c # 25-68, Comuna 11")?.barrio
        )
        assertEquals(
            "Jorge Eliécer Gaitán",
            index.resolve("Carrera la 3 #73-70, Comuna 6")?.barrio
        )
    }
}
