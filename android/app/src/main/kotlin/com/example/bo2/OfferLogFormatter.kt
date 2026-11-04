package com.example.bo2

/**
 * Serialización/deserialización de [OfferLogEntry] a una línea JSON.
 * Se mantiene sin dependencias de Android para poder probarla con JUnit.
 */
object OfferLogFormatter {
    fun toJson(e: OfferLogEntry): String = buildString {
        append('{')
        append("\"ts\":").append(e.ts)
        append(",\"price\":").append(e.price)
        append(",\"kmSum\":").append(e.kmSum)
        append(",\"tripKm\":").append(numOrNull(e.tripKm))
        append(",\"minSum\":").append(e.minSum)
        append(",\"firstKm\":").append(numOrNull(e.firstKm))
        append(",\"prox\":").append(strOrNull(e.prox))
        append(",\"rate\":").append(numOrNull(e.rate))
        append(",\"verdict\":").append(strOrNull(e.verdict))
        append(",\"stops\":").append(intOrNull(e.stops))
        append(",\"stopsNoun\":").append(strOrNull(e.stopsNoun))
        append(",\"pickupRaw\":").append(strOrNull(e.pickupRaw))
        append(",\"pickupBarrio\":").append(strOrNull(e.pickupBarrio))
        append(",\"pickupComuna\":").append(strOrNull(e.pickupComuna))
        append(",\"destRaw\":").append(strOrNull(e.destRaw))
        append(",\"destBarrio\":").append(strOrNull(e.destBarrio))
        append(",\"destComuna\":").append(strOrNull(e.destComuna))
        append(",\"displayedRate\":").append(numOrNull(e.displayedRate))
        append('}')
    }

    fun fromJson(line: String): OfferLogEntry? {
        val s = line.trim()
        if (s.isEmpty()) return null
        fun str(key: String): String? {
            val re = Regex("\"$key\"\\s*:\\s*(\"(?:\\\\.|[^\"\\\\])*\"|null)")
            val m = re.find(s) ?: return null
            val v = m.groupValues[1]
            if (v == "null") return null
            return unescape(v.substring(1, v.length - 1))
        }
        fun num(key: String): Double? {
            val re = Regex("\"$key\"\\s*:\\s*(-?[0-9]+(?:\\.[0-9]+)?(?:[eE][+-]?[0-9]+)?|null)")
            val m = re.find(s) ?: return null
            val v = m.groupValues[1]
            if (v == "null") return null
            return v.toDoubleOrNull()
        }
        fun lng(key: String): Long? {
            val re = Regex("\"$key\"\\s*:\\s*(-?[0-9]+|null)")
            val m = re.find(s) ?: return null
            val v = m.groupValues[1]
            if (v == "null") return null
            return v.toLongOrNull()
        }
        fun int(key: String): Int? {
            val re = Regex("\"$key\"\\s*:\\s*(-?[0-9]+|null)")
            val m = re.find(s) ?: return null
            val v = m.groupValues[1]
            if (v == "null") return null
            return v.toIntOrNull()
        }
        val ts = lng("ts") ?: return null
        val price = num("price") ?: return null
        val kmSum = num("kmSum") ?: return null
        val minSum = num("minSum") ?: return null
        return OfferLogEntry(
            ts = ts,
            price = price,
            kmSum = kmSum,
            tripKm = num("tripKm"),
            minSum = minSum,
            firstKm = num("firstKm"),
            prox = str("prox"),
            rate = num("rate"),
            verdict = str("verdict"),
            stops = int("stops"),
            stopsNoun = str("stopsNoun"),
            pickupRaw = str("pickupRaw"),
            pickupBarrio = str("pickupBarrio"),
            pickupComuna = str("pickupComuna"),
            destRaw = str("destRaw"),
            destBarrio = str("destBarrio"),
            destComuna = str("destComuna"),
            displayedRate = num("displayedRate")
        )
    }

    private fun numOrNull(v: Double?): String = v?.toString() ?: "null"

    private fun intOrNull(v: Int?): String = v?.toString() ?: "null"

    private fun strOrNull(v: String?): String =
        if (v == null) "null" else "\"" + escape(v) + "\""

    private fun escape(s: String): String = buildString {
        for (c in s) {
            when (c) {
                '\\' -> append("\\\\")
                '"' -> append("\\\"")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> if (c.code < 0x20) append("\\u%04x".format(c.code)) else append(c)
            }
        }
    }

    private fun unescape(s: String): String = buildString {
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '\\' && i + 1 < s.length) {
                when (s[i + 1]) {
                    '\\' -> { append('\\'); i += 2; continue }
                    '"' -> { append('"'); i += 2; continue }
                    'n' -> { append('\n'); i += 2; continue }
                    'r' -> { append('\r'); i += 2; continue }
                    't' -> { append('\t'); i += 2; continue }
                    'u' -> {
                        if (i + 5 < s.length) {
                            val hex = s.substring(i + 2, i + 6)
                            hex.toIntOrNull(16)?.let { append(it.toChar()) }
                            i += 6
                            continue
                        }
                    }
                }
            }
            append(c)
            i++
        }
    }
}