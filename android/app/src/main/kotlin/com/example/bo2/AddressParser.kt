package com.example.bo2

import java.text.Normalizer
import java.util.Locale

/**
 * Normalización y separación de direcciones de Cali.
 *
 * Se mantiene independiente de Android para poder probarla con JUnit.
 */
internal object AddressParser {
    data class Parsed(val via: String, val cross: String?, val plate: String?)

    private val VIAS = setOf("CALLE", "CARRERA", "AVENIDA", "DIAGONAL", "TRANSVERSAL", "AUTOPISTA")
    private val DIRS = setOf("NORTE", "SUR", "ESTE", "OESTE", "NORESTE", "NOROESTE", "SURESTE", "SUROESTE")

    private val ABBR = listOf(
        Regex("""\b(CLL|CLLE|CL|CI|C1)\b""") to "CALLE",
        Regex("""\b(CRA|CR|CARR|KRA|KR)\b""") to "CARRERA",
        Regex("""\b(AV|AVDA)\b""") to "AVENIDA",
        Regex("""\b(DG|DIAG)\b""") to "DIAGONAL",
        Regex("""\b(TV|TR|TRANS|TRAVESSA|TRAVESA|TRAVESIA)\b""") to "TRANSVERSAL",
        Regex("""\b(AUTOP)\b""") to "AUTOPISTA",
        Regex("""\b(EI|E1)\b""") to "EL",
        // Direcciones que el OCR suele abreviar.
        Regex("""\b(NTE|NORT)\b""") to "NORTE",
        Regex("""\b(N)\b""") to "NORTE",
        Regex("""\b(S)\b""") to "SUR",
        Regex("""\b(E)\b""") to "ESTE",
        Regex("""\b(O)\b""") to "OESTE"
    )

    private val COMUNA_HINT = Regex("""(?i)\bcom\w{1,4}a\s*([0-9lIOoG]{1,2})\b""")
    private val PUNCT = Regex("""[#.,;:_()\-/]+""")
    private val SPACES = Regex("""\s+""")
    private val DIACRITICS = Regex("""[\u0300-\u036f]""")
    private val NUM_PREFIX = Regex("""^(\d+(?:\.\d+)?)""")
    private val LEADING_ZEROS = Regex("""^0+(?=\d)""")
    private val ARTICLES = setOf("LA", "EL", "LOS", "LAS", "DE", "DEL", "UN", "UNO")

    fun normalize(s: String): String {
        var t = Normalizer.normalize(s, Normalizer.Form.NFD)
            .replace(DIACRITICS, "")
            .uppercase(Locale.ROOT)
        for ((re, replacement) in ABBR) t = t.replace(re, replacement)
        t = t.replace(PUNCT, " ")
        return t.replace(SPACES, " ").trim()
    }

    /**
     * Acepta formatos como:
     *   Carrera 4a Nte. #64-102
     *   Carrera 29 B #32-82
     *   Calle 49 Norte #8 Norte-75
     */
    fun parse(raw: String): Parsed? {
        val tokens = normalize(raw).split(' ').filter { it.isNotEmpty() }
        var i = 0
        // Saltar cualquier prefijo de lugar (vereda, barrio, título...) hasta la vía.
        while (i < tokens.size && tokens[i] !in VIAS) i++
        if (i >= tokens.size) return null
        val t = tokens.subList(i, tokens.size)
        i = 0
        var via = t[i++]
        // El OCR a veces mete un artículo entre la vía y el número ("Carrera la 3").
        while (i < t.size && t[i] in ARTICLES) i++
        if (i >= t.size || !t[i][0].isDigit()) return null
        via += " " + t[i++]

        // Une el sufijo cuando el OCR lo separa: "29 B" -> "29B".
        if (i < t.size && isLetterSuffix(t[i])) {
            val next = t.getOrNull(i + 1)
            if (next != null && (next[0].isDigit() || next in DIRS)) {
                via += t[i++]
            }
        }
        while (i < t.size && t[i] in DIRS) via += " " + t[i++]
        while (i < t.size && t[i] == "BIS") {
            via += " BIS"
            i++
        }

        var cross: String? = null
        var plate: String? = null
        if (i < t.size && t[i][0].isDigit()) cross = t[i++]
        if (cross != null && i < t.size && isLetterSuffix(t[i])) {
            val next = t.getOrNull(i + 1)
            if (next != null && (next[0].isDigit() || next in DIRS)) {
                cross += t[i++]
            }
        }
        while (i < t.size && cross != null && t[i] == "BIS") {
            cross += " BIS"
            i++
        }
        if (i < t.size && t[i][0].isDigit()) plate = canonicalPlate(t[i++])
        return Parsed(via, cross, plate)
    }

    fun numericPrefix(s: String): Double? =
        NUM_PREFIX.find(s)?.groupValues?.get(1)?.toDoubleOrNull()

    /** Comuna normalizada a dos dígitos ("2" -> "02"), tolerando errores OCR comunes. */
    fun comunaHint(raw: String): String? =
        COMUNA_HINT.find(raw)?.groupValues?.get(1)?.let { ocrComuna(it) }
            ?.toIntOrNull()?.toString()?.padStart(2, '0')

    /** "CALLE 72F NORTE" -> "CALLE 72F"; null si no termina en dirección. */
    fun viaWithoutTrailingDirection(via: String): String? {
        val original = via.split(' ')
        val t = original.toMutableList()
        while (t.size > 2 && t.last() in DIRS) t.removeAt(t.lastIndex)
        return if (t.size == original.size) null else t.joinToString(" ")
    }

    /** "CARRERA 37A" -> "CARRERA 37" (o "CARRERA 37A NORTE" -> "CARRERA 37 NORTE"). */
    fun viaWithoutLetterSuffix(via: String): String? {
        val t = via.split(' ').toMutableList()
        for (i in t.indices) {
            val m = Regex("""^(\d+)[A-Z]$""").find(t[i]) ?: continue
            t[i] = m.groupValues[1]
            return t.joinToString(" ")
        }
        return null
    }

    private fun ocrComuna(s: String): String =
        s.uppercase(Locale.ROOT)
            .replace('l', '1').replace('I', '1').replace('i', '1')
            .replace('O', '0').replace('o', '0')
            .replace('G', '6').replace('g', '6')

    private fun isLetterSuffix(s: String): Boolean =
        s.length == 1 && s[0].isLetter()

    private fun canonicalPlate(s: String): String = s.replace(LEADING_ZEROS, "")
}
