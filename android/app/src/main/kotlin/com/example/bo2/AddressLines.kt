package com.example.bo2

/**
 * Utilidad pura para unir la comuna cuando el OCR la parte en una línea aparte.
 * Se mantiene sin dependencias de Android para poder probarla con JUnit.
 */
internal object AddressLines {
    private val COMUNA_LINE = Regex("""(?i)^\s*comuna\s*\d{1,2}\s*$""")
    private val COMUNA_ANY = Regex("""(?i)\bcomuna\s*\d{1,2}""")
    private val COMUNA_NUM = Regex("""(?i)\bcomuna\s*(\d{1,2})""")
    private val HAS_COMUNA = Regex("""(?i)\bcomuna\b""")
    private val BARE_NUMBER = Regex("""^\s*(\d{1,2})\s*$""")

    /**
     * Devuelve "Comuna N" a partir de una línea, tolerando que el OCR haya dejado
     * el número solo en la línea siguiente (ej. "... Comuna" + "19").
     * Devuelve null si la línea no menciona una comuna.
     */
    fun comunaText(line: String, nextLine: String?): String? {
        COMUNA_NUM.find(line)?.let { return "Comuna ${it.groupValues[1]}" }
        if (!HAS_COMUNA.containsMatchIn(line)) return null
        BARE_NUMBER.find(nextLine?.trim().orEmpty())?.let { return "Comuna ${it.groupValues[1]}" }
        return null
    }

    /**
     * Si la dirección ya trae comuna, se devuelve tal cual. Si no y el vecino contiene
     * una comuna (aunque sea "Comuna 5, Cali, Valle del Cauca"), se extrae "Comuna N"
     * y se concatena. Si no, se devuelve la dirección.
     */
    fun joinComuna(address: String, neighbor: String?): String {
        val a = address.trim()
        if (a.isEmpty()) return a
        if (COMUNA_ANY.containsMatchIn(a)) return a
        val n = neighbor?.trim().orEmpty()
        if (n.isNotEmpty() && COMUNA_ANY.containsMatchIn(n)) {
            val comunaText = COMUNA_ANY.find(n)?.value?.trim() ?: n
            val sep = if (a.endsWith(",") || a.endsWith(";")) " " else ", "
            return "$a$sep$comunaText"
        }
        return a
    }
}
